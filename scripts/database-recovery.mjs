import { spawn } from 'node:child_process'
import { createCipheriv, createDecipheriv, createHash, createHmac, randomBytes, randomUUID, timingSafeEqual } from 'node:crypto'
import { createReadStream } from 'node:fs'
import { lstat, open, readdir, readFile, realpath, rm, unlink } from 'node:fs/promises'
import { isAbsolute, join } from 'node:path'
import { pipeline } from 'node:stream/promises'
import { Writable } from 'node:stream'

const sqlFile = name => readFile(new URL('recovery/' + name, import.meta.url), 'utf8')
const quote = value => "'" + String(value).replaceAll("'", "''") + "'"
const containerName = value => typeof value === 'string' && /^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$/.test(value)
const uuid = value => typeof value === 'string' && /^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/.test(value)
function requireResult(condition, message) {
  if (!condition) throw new Error(message)
}

function docker(container, command, args = []) {
  requireResult(containerName(container), 'Invalid PostgreSQL container name')
  const child = spawn('docker', ['exec', '-i', container, 'sh', '-eu', '-c',
    'if [ "${1:-}" = --version ]; then exec ' + command + ' --version; fi; exec ' + command + ' -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"', 'overload-recovery', ...args],
  { stdio: ['pipe', 'pipe', 'inherit'], windowsHide: true })
  const done = new Promise((resolve, reject) => {
    child.on('error', reject)
    child.on('close', code => code === 0 ? resolve() : reject(new Error(command + ' exited with ' + code)))
  })
  return { child, done }
}

async function sql(container, statements) {
  const { child, done } = docker(container, 'psql', ['-X', '-qAt', '-v', 'ON_ERROR_STOP=1'])
  const output = []
  await Promise.all([
    done,
    pipeline(child.stdout, new Writable({ write(chunk, _encoding, callback) { output.push(chunk); callback() } })),
    pipeline([statements], child.stdin),
  ])
  return Buffer.concat(output).toString('utf8').trim()
}

async function assertIdle(target) {
  await assertPostgres(target)
  const result = await sql(target, "SELECT NOT EXISTS (" +
    "SELECT FROM pg_stat_activity WHERE datname = current_database() AND pid <> pg_backend_pid() AND backend_type = 'client backend');")
  requireResult(result === 't', 'No connected application clients are allowed')
}

async function assertPostgres(target) {
  requireResult(await sql(target, "SELECT current_setting('server_version_num');") === '180007', 'PostgreSQL 18.7 is required')
}

async function assertClient(target, command) {
  const { child, done } = docker(target, command, ['--version'])
  child.stdin.end()
  const parts = []
  for await (const data of child.stdout) parts.push(data)
  await done
  requireResult(Buffer.concat(parts).toString().trim().split(/\s+/)[2] === '18.7', `${command} must match PostgreSQL 18.7`)
}

async function targetIdentity(target) {
  const identity = await sql(target, "SELECT system_identifier || '/' || oid FROM pg_control_system(), pg_database WHERE datname = current_database();")
  requireResult(/^[0-9]+\/[0-9]+$/.test(identity), 'Unrecognized target identity')
  return identity
}

async function loadKey(path) {
  requireResult(path, 'An encryption key file is required')
  const hex = (await readFile(path, 'utf8')).trim()
  requireResult(/^[a-f0-9]{64}$/i.test(hex), 'Expected a 256-bit hexadecimal key')
  return Buffer.from(hex, 'hex')
}

const header = Buffer.from('OVERLOAD-PG18-1\n')
const nonceLength = 12
const tagLength = 16
const sink = () => new Writable({ write(_chunk, _encoding, callback) { callback() } })

async function digest(file) {
  const hash = createHash('sha256')
  for await (const chunk of createReadStream(file)) hash.update(chunk)
  return hash.digest('hex')
}

async function encryptDump(target, output, key) {
  await assertClient(target, 'pg_dump')
  const file = await open(output, 'wx', 0o600)
  try {
    const nonce = randomBytes(nonceLength)
    await file.write(Buffer.concat([header, nonce]))
    const cipher = createCipheriv('aes-256-gcm', key, nonce)
    cipher.setAAD(header)
    const { child, done } = docker(target, 'pg_dump', ['-Fc', '--schema=public', '--no-owner', '--no-acl'])
    child.stdin.end()
    const append = new Writable({
      write(chunk, _encoding, callback) { file.writeFile(chunk).then(() => callback(), callback) },
    })
    await Promise.all([done, pipeline(child.stdout, cipher, append)])
    await file.writeFile(cipher.getAuthTag())
    await file.sync()
  } catch (error) {
    await file.close()
    await rm(output, { force: true })
    throw error
  }
  await file.close()
}

async function decrypt(file, key, writable) {
  const handle = await open(file, 'r')
  try {
    const size = (await handle.stat()).size
    const prefix = Buffer.alloc(header.length + nonceLength)
    const tag = Buffer.alloc(tagLength)
    requireResult(size > prefix.length + tagLength, 'Invalid backup envelope')
    await handle.read(prefix, 0, prefix.length, 0)
    await handle.read(tag, 0, tag.length, size - tag.length)
    requireResult(prefix.subarray(0, header.length).equals(header), 'Unsupported backup envelope')
    const decipher = createDecipheriv('aes-256-gcm', key, prefix.subarray(header.length))
    decipher.setAAD(header)
    decipher.setAuthTag(tag)
    await pipeline(handle.createReadStream({ autoClose: false, start: prefix.length, end: size - tag.length - 1 }), decipher, writable)
  } finally {
    await handle.close()
  }
}

async function initializeControl(guard) {
  await sql(guard, await sqlFile('control.sql') + '\n' + await sqlFile('link-role.sql'))
  await upgradeControl(guard)
}

async function upgradeControl(guard, source) {
  await sql(guard, await sqlFile('erasure.sql') + '\n' + await sqlFile('checkpoint.sql'))
  if (!source) return
  await assertPostgres(source)
  const identity = await targetIdentity(source)
  const token = await sql(source, 'SELECT token FROM recovery_binding WHERE recovery_service_open(true);')
  requireResult(uuid(token), 'An open authoritative source is required to register the active database')
  requireResult(await sql(guard, 'UPDATE recovery_guard.state SET active_source=' + quote(identity) +
    ' WHERE open AND token=' + quote(token) + ' AND (active_source IS NULL OR active_source=' +
    quote(identity) + ') RETURNING active_source;') === identity, 'Active source registration was rejected')
}

async function enroll(guard, target) {
  await assertIdle(target)
  const identity = await targetIdentity(target)
  const token = await sql(guard, 'UPDATE recovery_guard.state SET target = ' + quote(identity) +
    ' WHERE NOT open AND job IS NULL AND target IS NULL AND event_count = 0 RETURNING token;')
  requireResult(uuid(token), 'Expected an unused recovery control database')
  requireResult(await sql(target, 'SELECT token IS NULL FROM recovery_binding;') === 't', 'Application database is already bound')
  await sql(target, await sqlFile('link.sql'))
  const baseline = await sql(target,
    'COPY (SELECT id, recovery_auth_version, data_generation FROM users ORDER BY id) TO STDOUT;')
  await sql(guard, 'BEGIN; LOCK TABLE recovery_guard.state IN EXCLUSIVE MODE;' +
    'CREATE TEMP TABLE initial(owner uuid, revision uuid, generation bigint);\n' +
    'COPY initial FROM STDIN;\n' + (baseline ? baseline + '\n' : '') + '\\.\n' +
    'INSERT INTO recovery_guard.events(number,event_id,token,owner,operation,generation,local_xid,outcome) ' +
    'SELECT row_number() OVER (ORDER BY owner), revision, ' +
    quote(token) + "::uuid, owner, 'AUTH', NULL, NULL, 'COMMITTED' FROM initial;" +
    'UPDATE recovery_guard.state SET event_count = (SELECT count(*) FROM initial),' +
    'generation_floor = coalesce((SELECT max(generation) FROM initial), 0); COMMIT;')
  requireResult(await sql(target, 'UPDATE recovery_binding SET token = ' +
    quote(token) + ' WHERE token IS NULL RETURNING token;') === token, 'Application binding failed')
  requireResult(await sql(guard, 'UPDATE recovery_guard.state SET open = true, active_source = target, target = NULL WHERE token = ' +
    quote(token) + ' AND NOT open AND job IS NULL AND target = ' + quote(identity) + ' RETURNING token;') === token, 'Control binding failed')
  requireResult(await sql(target, 'SELECT recovery_service_open(true);') === 't', 'Control mapping validation failed')
}

async function backup(guard, target, output, keyFile) {
  await assertPostgres(target)
  const token = await sql(target, 'SELECT token FROM recovery_binding WHERE recovery_service_open(true);')
  requireResult(uuid(token), 'Backing up requires an enrolled and open application database')
  requireResult(await sql(target, "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;") === '86',
    'Application schema is outside the supported release')
  const key = await loadKey(keyFile)
  const identity = await targetIdentity(target)
  const [started, floor] = (await sql(guard, "SELECT clock_timestamp() || '|' || event_count FROM recovery_guard.state WHERE open AND active_source = " + quote(identity) + " AND token = " + quote(token))).split('|')
  requireResult(started && /^\d+$/.test(floor ?? ''), 'The source must be open in the authoritative ledger')
  await encryptDump(target, output, key)
  await decrypt(output, key, sink())
  const id = randomUUID()
  const sha = await digest(output)
  // Use the start time so retention never overstates the age of the database snapshot.
  const result = await sql(guard, 'INSERT INTO recovery_guard.backups(id, token, digest, event_count, stored_at) SELECT ' +
    quote(id) + ', token, ' + quote(sha) + ', event_count, ' + quote(started) +
    ' FROM recovery_guard.state WHERE open AND active_source = ' + quote(identity) + ' AND token = ' + quote(token) + ' AND event_count = ' + floor + ' RETURNING id;')
  requireResult(result === id, 'Source changed during backup. The artifact is ineligible for restore')
  console.log('backup=' + id + ' sha256=' + sha)
}

async function close(guard, priorJob) {
  requireResult(priorJob === undefined || uuid(priorJob), 'Invalid previous restore job')
  const next = randomUUID()
  const condition = priorJob === undefined ? 'open AND job IS NULL' : 'NOT open AND job = ' + quote(priorJob)
  const result = await sql(guard, 'UPDATE recovery_guard.state SET open = false, target = NULL, prepared = false, prepared_backup = NULL, job = ' +
    quote(next) + ' WHERE ' + condition + ' RETURNING job;')
  requireResult(result === next, 'Control database was not in the expected state')
  console.log('job=' + next)
}

async function restore(guard, target, job, backupId, archivePath, keyFile, source) {
  requireResult(uuid(job) && uuid(backupId), 'Expected valid restore job and backup IDs')
  requireResult(target !== source, 'Restore requires a new, separate application database')
  if (source && source !== '-') {
    await assertIdle(source)
    const identity = await targetIdentity(source)
    const token = await sql(guard, 'SELECT token FROM recovery_guard.state WHERE active_source=' + quote(identity) +
      ' AND NOT open AND job = ' + quote(job) + ';')
    requireResult(uuid(token) && await sql(source, 'SELECT token FROM recovery_binding;') === token, 'Invalid settlement source')
    // Independently verified unresolved transactions block promotion below.
    await sql(source, 'SELECT recovery_settle() FROM generate_series(1, 24);')
  }
  await assertIdle(target)
  await assertClient(target, 'pg_restore')
  await verifyCheckpoint(guard)
  requireResult(await sql(target,
    "SELECT NOT EXISTS (SELECT FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public');") === 't',
  'Restore target must have an empty public schema')
  const identity = await targetIdentity(target)
  const sha = await digest(archivePath)
  const reservation = await sql(guard, 'BEGIN; LOCK TABLE recovery_guard.state IN EXCLUSIVE MODE; ' +
    'SELECT recovery_guard.verify_history(); ' +
    'UPDATE recovery_guard.state s SET target = ' + quote(identity) + ', generation_floor = generation_floor + 1, prepared_backup = b.id ' +
    'FROM recovery_guard.backups b WHERE NOT s.open AND s.job = ' + quote(job) +
    ' AND s.target IS NULL AND b.id = ' + quote(backupId) + ' AND b.digest = ' + quote(sha) +
    " AND b.stored_at >= clock_timestamp() - interval '30 days' AND b.event_count BETWEEN s.event_floor AND s.event_count" +
    ' RETURNING s.generation_floor, b.token; COMMIT;')
  const [floor, backupToken] = reservation.split('|')
  requireResult(/^[1-9][0-9]*$/.test(floor) && uuid(backupToken), 'Backup or restore reservation was rejected')

  const key = await loadKey(keyFile)
  await decrypt(archivePath, key, sink())
  await sql(target, 'DROP SCHEMA public RESTRICT;')
  const restored = docker(target, 'pg_restore', ['--no-owner', '--no-acl', '--exit-on-error', '--single-transaction'])
  restored.child.stdout.resume()
  await Promise.all([restored.done, decrypt(archivePath, key, restored.child.stdin)])
  requireResult(await digest(archivePath) === sha, 'Backup changed during restore')
  requireResult(await sql(target, 'SELECT token FROM recovery_binding;') === backupToken,
    'Backup lineage does not match the registry')
  const restoredVersion = await sql(target, "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;")
  requireResult(['79', '80', '81', '82', '83', '84', '85', '86'].includes(restoredVersion), 'Backup schema is outside the supported release')

  const facts = await sql(guard,
    'COPY (SELECT owner, bool_or(operation = \'WITHDRAW\'), max(generation) FILTER (WHERE operation = \'RESET\'),' +
    " (array_agg(event_id ORDER BY number DESC) FILTER (WHERE operation = 'AUTH'))[1]" +
    " FROM (SELECT owner, operation, generation, event_id, number FROM recovery_guard.events WHERE outcome = 'COMMITTED'" +
    " UNION ALL SELECT owner, 'AUTH', NULL, auth_version, 0 FROM recovery_guard.checkpoint_auth) r GROUP BY owner ORDER BY owner) TO STDOUT;")
  const erasures = await sql(guard, "COPY (SELECT DISTINCT owner, operation, record_id FROM recovery_guard.events WHERE outcome='COMMITTED' AND record_id IS NOT NULL ORDER BY owner, operation, record_id) TO STDOUT;")
  requireResult(Number(restoredVersion) >= 82 || !erasures, 'This legacy archive predates workout erasure protection; use an eligible V83 baseline')
  await sql(target, 'BEGIN; SET LOCAL overload.recovery_generation = ' + quote(floor) +
    '; SET LOCAL overload.recovery_token = ' + quote(job) +
    '; CREATE TEMP TABLE recovery_facts(owner uuid PRIMARY KEY, withdrawn boolean NOT NULL, reset_generation bigint, auth_version uuid) ON COMMIT DROP;\n' +
    'COPY recovery_facts FROM STDIN;\n' + (facts ? facts + '\n' : '') + '\\.\n' +
    'CREATE TEMP TABLE recovery_erasures(owner uuid, operation text, record_id uuid) ON COMMIT DROP;\n' +
    'COPY recovery_erasures FROM STDIN;\n' + (erasures ? erasures + '\n' : '') + '\\.\n' +
    await sqlFile('reconcile.sql') + '\nCOMMIT;')
  await sql(target, await sqlFile('link.sql'))
  requireResult(await sql(target, 'SELECT NOT recovery_service_open(true);') === 't', 'Prepared target was not fenced')
  requireResult(await sql(guard, 'UPDATE recovery_guard.state SET prepared = true WHERE NOT open AND job = ' +
    quote(job) + ' AND target = ' + quote(identity) + ' RETURNING job;') === job, 'Restore job changed while preparing target')
  console.log('prepared=' + job + ' generation=' + floor)
}

async function resume(guard, target, job) {
  requireResult(uuid(job), 'Invalid restore job')
  await assertIdle(target)
  await verifyCheckpoint(guard)
  requireResult(await sql(target, "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;") === '86',
    'Apply and verify V86 while the target remains fenced before resuming')
  requireResult(await sql(target, 'SELECT token FROM recovery_binding WHERE restored AND NOT recovery_service_open(true);') === job,
    'Restore target is not prepared and fenced')
  const identity = await targetIdentity(target)
  const result = await sql(guard, 'BEGIN; LOCK TABLE recovery_guard.state IN EXCLUSIVE MODE; SELECT recovery_guard.verify_history();' +
    'UPDATE recovery_guard.state SET token = job, job = NULL, open = true, active_source = target, target = NULL, prepared = false, prepared_backup = NULL ' +
    'WHERE NOT open AND prepared AND job = ' + quote(job) + ' AND target = ' + quote(identity) +
    ' RETURNING token; COMMIT;')
  requireResult(result === job, 'Restore job or target changed before service could resume')
  console.log('open=' + job)
}

async function checkpointBackup(guard, source, output, keyFile) {
  await assertIdle(source)
  const identity = await targetIdentity(source)
  const token = await sql(source, 'SELECT token FROM recovery_binding;')
  requireResult(uuid(token) && await sql(source, 'SELECT NOT recovery_service_open(true);') === 't', 'Checkpoint source must be enrolled and fenced')
  requireResult(await sql(source, "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;") === '86', 'Checkpoint source must be V86')
  const state = await sql(guard, 'SELECT recovery_guard.verify_history(); ' +
    "SELECT job || '|' || event_count || '|' || clock_timestamp() FROM recovery_guard.state WHERE NOT open AND target IS NULL AND active_source=" + quote(identity) + " AND token = " + quote(token));
  const [job, count, begun] = state.split('|');
  requireResult(uuid(job) && /^\d+$/.test(count ?? '') && begun, 'The authority must be closed with settled events before taking a checkpoint backup')
  const key = await loadKey(keyFile)
  await encryptDump(source, output, key)
  await decrypt(output, key, sink())
  const backupId = randomUUID()
  const sha = await digest(output)
  const result = await sql(guard, 'INSERT INTO recovery_guard.backups(id,token,digest,event_count,stored_at,checkpoint_candidate) ' +
    'SELECT ' + quote(backupId) + ',token,' + quote(sha) + ',event_count,' + quote(begun) + ',true FROM recovery_guard.state ' +
    'WHERE NOT open AND target IS NULL AND active_source=' + quote(identity) + ' AND job=' + quote(job) + ' AND token=' + quote(token) + ' AND event_count=' + count + ' RETURNING id;')
  requireResult(result === backupId, 'The checkpoint source changed; the archive is ineligible')
  console.log('checkpoint-backup=' + backupId + ' sha256=' + sha)
}

const witnessFile = () => process.env.OVERLOAD_RECOVERY_CHECKPOINT_FILE
const witnessKeyFile = () => process.env.OVERLOAD_RECOVERY_CHECKPOINT_KEY_FILE
function witnessSignature(key, value) {
  return createHmac('sha256', key).update('OVERLOAD-CHECKPOINT-1\n' + value).digest()
}

async function verifyCheckpoint(guard) {
  const registered = await sql(guard, "SELECT backup_id || '|' || floor || '|' || digest || '|' || validation_target FROM recovery_guard.checkpoint;")
  const proof = witnessFile() ? await readFile(witnessFile(), 'utf8').catch(error => {
    if (error.code !== 'ENOENT') throw error
    return ''
  }) : ''
  if (!registered && !proof && process.env.OVERLOAD_RECOVERY_CHECKPOINT_REQUIRED !== 'true') return
  const [expected, signature] = proof.trim().split('\n')
  requireResult(registered && expected === registered && /^[a-f0-9]{64}$/.test(signature ?? ''),
    'The control database does not match the independent checkpoint witness')
  requireResult(timingSafeEqual(witnessSignature(await loadKey(witnessKeyFile()), expected), Buffer.from(signature, 'hex')),
    'Independent checkpoint witness authentication failed')
}

async function checkpoint(guard, target, job) {
  requireResult(uuid(job) && witnessFile() && witnessKeyFile(), 'A restore job, independent witness path and separate key are required')
  await assertIdle(target)
  await verifyCheckpoint(guard)
  const identity = await targetIdentity(target)
  requireResult(await sql(target, 'SELECT token FROM recovery_binding WHERE restored AND NOT recovery_service_open(true);') === job,
    'The checkpoint target must be a fenced, verified restore')
  const match = 's.job=' + quote(job) + ' AND s.target=' + quote(identity) + ' AND NOT s.open AND s.prepared AND b.checkpoint_candidate' +
    " AND b.stored_at >= clock_timestamp() - interval '30 days' AND b.event_count=s.event_count";
  const select = "SELECT b.id || '|' || s.event_count || '|' || b.digest || '|' || s.target FROM recovery_guard.state s " +
    'JOIN recovery_guard.backups b ON s.prepared_backup=b.id WHERE ' + match + ';'
  const value = await sql(guard, 'SELECT recovery_guard.verify_history(); ' + select)
  const [backupId, floor, sha, validatedTarget] = value.split('|')
  requireResult(uuid(backupId) && /^\d+$/.test(floor ?? '') && /^[a-f0-9]{64}$/.test(sha ?? '') && identity === validatedTarget,
    'The restored target is not a verified checkpoint candidate at the latest ledger position')
  const active = await sql(target, 'COPY (SELECT id, recovery_auth_version FROM users WHERE NOT recovery_auth_locked ORDER BY id) TO STDOUT;')
  // Store successive witnesses under an operator-supplied independent path. Never overwrite previous evidence.
  const witness = await open(witnessFile() + '.' + backupId, 'wx', 0o600)
  try {
    await witness.writeFile(value + '\n' + witnessSignature(await loadKey(witnessKeyFile()), value).toString('hex') + '\n')
    await witness.sync()
  } finally { await witness.close() }
  await sql(guard, 'BEGIN; LOCK TABLE recovery_guard.state IN EXCLUSIVE MODE; SELECT recovery_guard.verify_history(); ' +
    'CREATE TEMP TABLE checkpoint_verified AS ' + select +
    "DO $$ BEGIN IF NOT EXISTS (SELECT FROM checkpoint_verified) THEN RAISE EXCEPTION 'Checkpoint verification changed'; END IF; END $$; " +
    'TRUNCATE recovery_guard.checkpoint_auth;\nCOPY recovery_guard.checkpoint_auth FROM STDIN;\n' + (active ? active + '\n' : '') + '\\.\n' +
    'DELETE FROM recovery_guard.backups WHERE id <> ' + quote(backupId) + '; ' +
    'INSERT INTO recovery_guard.checkpoint(singleton,backup_id,floor,digest,validation_target) VALUES(true,' + quote(backupId) + ',' + floor + ',' +
    quote(sha) + ',' + quote(identity) + ') ON CONFLICT(singleton) DO UPDATE SET backup_id=excluded.backup_id, floor=excluded.floor,' +
    ' digest=excluded.digest, validation_target=excluded.validation_target, validated_at=clock_timestamp(); ' +
    'DELETE FROM recovery_guard.events WHERE number <= ' + floor + '; UPDATE recovery_guard.state SET event_floor=' + floor + '; ' +
    'SELECT recovery_guard.verify_history(); COMMIT;')
  console.log('checkpoint=' + backupId + ' floor=' + floor + ' verified-witness=' + witnessFile() + '.' + backupId)
}

// Managed vault files are named by the registered backup UUID.
async function disposeArchives(guard, archiveDirectory, keyDirectory, mode) {
  requireResult(['--check', '--apply'].includes(mode), 'Use --check or --apply for vault disposal')
  await verifyCheckpoint(guard)
  const directories = await Promise.all([archiveDirectory, keyDirectory].map(async path => {
    requireResult(path && isAbsolute(path), 'Use explicit absolute vault directories')
    requireResult((await lstat(path)).isDirectory() && await realpath(path) === path, 'Use a real vault directory')
    return path
  }))
  requireResult(directories[0] !== directories[1], 'Use separate archive and key vault directories')
  const registered = await sql(guard, "SELECT id || '|' || (stored_at >= clock_timestamp() - interval '30 days')::int FROM recovery_guard.backups;")
  const eligibility = new Map(registered.split('\n').filter(Boolean).map(row => row.split('|')))
  const active = await sql(guard, 'SELECT backup_id FROM recovery_guard.checkpoint;')
  requireResult(uuid(active) && eligibility.get(active) === '1', 'A current checkpoint is required before disposing of archives')
  let count = 0
  for (const [index, directory] of directories.entries()) {
    const suffix = index === 0 ? '.ovpg' : '.key'
    for (const name of await readdir(directory)) {
      if (!name.endsWith(suffix)) continue
      const id = name.slice(0, -suffix.length)
      requireResult(uuid(id), 'Unexpected file name in managed vault')
      if (eligibility.get(id) === '1') continue
      const file = join(directory, name)
      const status = await lstat(file)
      requireResult(status.isFile() && status.nlink === 1, 'Expected a regular, single-link vault file')
      // Unregistered recent output could belong to an in-flight backup; serialize the vault jobs too.
      if (!eligibility.has(id) && status.mtimeMs > Date.now() - 60 * 60_000) continue
      if (mode === '--apply') await unlink(file)
      count += 1
    }
  }
  console.log('archive-vault-files=' + count + ' mode=' + mode.slice(2))
}

const [action, guard, target, ...args] = process.argv.slice(2)
const actions = {
  'init-control': () => initializeControl(guard),
  'upgrade-control': () => upgradeControl(guard, target),
  enroll: () => enroll(guard, target),
  backup: () => backup(guard, target, ...args),
  'checkpoint-backup': () => checkpointBackup(guard, target, ...args),
  checkpoint: () => checkpoint(guard, target, args[0]),
  'dispose-archives': () => disposeArchives(guard, target, ...args),
  close: () => close(guard, target),
  restore: () => restore(guard, target, ...args),
  resume: () => resume(guard, target, args[0]),
}
try {
  requireResult(Object.hasOwn(actions, action) && containerName(guard) && (['close', 'init-control', 'upgrade-control', 'dispose-archives'].includes(action) ||
    containerName(target) && guard !== target), 'Invalid recovery command or database targets')
  if (action === 'upgrade-control' && target !== undefined) {
    requireResult(containerName(target) && target !== guard, 'Expected a separate application source')
  }
  await assertPostgres(guard)
  await actions[action]()
} catch (error) {
  console.error(error.message)
  process.exitCode = 1
}

