import { spawn } from 'node:child_process'
import { createCipheriv, createDecipheriv, createHash, randomBytes, randomUUID } from 'node:crypto'
import { createReadStream } from 'node:fs'
import { open, readFile, rm } from 'node:fs/promises'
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
    'exec ' + command + ' -U "$POSTGRES_USER" -d "$POSTGRES_DB" "$@"', 'overload-recovery', ...args],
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
  const result = await sql(target, "SELECT current_setting('server_version_num')::int = 180006 AND NOT EXISTS (" +
    "SELECT FROM pg_stat_activity WHERE datname = current_database() AND pid <> pg_backend_pid() AND backend_type = 'client backend');")
  requireResult(result === 't', 'PostgreSQL 18.6 with no connected application clients is required')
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
    'INSERT INTO recovery_guard.events SELECT row_number() OVER (ORDER BY owner), revision, ' +
    quote(token) + "::uuid, owner, 'AUTH', NULL, NULL, 'COMMITTED' FROM initial;" +
    'UPDATE recovery_guard.state SET event_count = (SELECT count(*) FROM initial),' +
    'generation_floor = coalesce((SELECT max(generation) FROM initial), 0); COMMIT;')
  requireResult(await sql(target, 'UPDATE recovery_binding SET token = ' +
    quote(token) + ' WHERE token IS NULL RETURNING token;') === token, 'Application binding failed')
  requireResult(await sql(guard, 'UPDATE recovery_guard.state SET open = true, target = NULL WHERE token = ' +
    quote(token) + ' AND NOT open AND job IS NULL AND target = ' + quote(identity) + ' RETURNING token;') === token, 'Control binding failed')
  requireResult(await sql(target, 'SELECT recovery_service_open(true);') === 't', 'Control mapping validation failed')
}

async function backup(guard, target, output, keyFile) {
  const token = await sql(target, 'SELECT token FROM recovery_binding WHERE recovery_service_open(true);')
  requireResult(uuid(token), 'Backing up requires an enrolled and open application database')
  requireResult(await sql(target, "SELECT version FROM flyway_schema_history WHERE success ORDER BY installed_rank DESC LIMIT 1;") === '80',
    'Application schema is outside the supported release')
  const key = await loadKey(keyFile)
  const started = await sql(guard, 'SELECT clock_timestamp();')
  await encryptDump(target, output, key)
  await decrypt(output, key, sink())
  const id = randomUUID()
  const sha = await digest(output)
  // Use the start time so retention never overstates the age of the database snapshot.
  const result = await sql(guard, 'INSERT INTO recovery_guard.backups(id, token, digest, event_count, stored_at) SELECT ' +
    quote(id) + ', token, ' + quote(sha) + ', event_count, ' + quote(started) +
    ' FROM recovery_guard.state WHERE open AND token = ' + quote(token) + ' RETURNING id;')
  requireResult(result === id, 'Source changed during backup. The artifact is ineligible for restore')
  console.log('backup=' + id + ' sha256=' + sha)
}

async function close(guard, priorJob) {
  requireResult(priorJob === undefined || uuid(priorJob), 'Invalid previous restore job')
  const next = randomUUID()
  const condition = priorJob === undefined ? 'open AND job IS NULL' : 'NOT open AND job = ' + quote(priorJob)
  const result = await sql(guard, 'UPDATE recovery_guard.state SET open = false, target = NULL, prepared = false, job = ' +
    quote(next) + ' WHERE ' + condition + ' RETURNING job;')
  requireResult(result === next, 'Control database was not in the expected state')
  console.log('job=' + next)
}

async function restore(guard, target, job, backupId, archivePath, keyFile, source) {
  requireResult(uuid(job) && uuid(backupId), 'Expected valid restore job and backup IDs')
  requireResult(target !== source, 'Restore requires a new, separate application database')
  if (source && source !== '-') {
    await assertIdle(source)
    const token = await sql(guard, 'SELECT token FROM recovery_guard.state WHERE NOT open AND job = ' + quote(job) + ';')
    requireResult(uuid(token) && await sql(source, 'SELECT token FROM recovery_binding;') === token, 'Invalid settlement source')
    // Independently verified unresolved transactions block promotion below.
    await sql(source, 'SELECT recovery_settle() FROM generate_series(1, 24);')
  }
  await assertIdle(target)
  requireResult(await sql(target,
    "SELECT NOT EXISTS (SELECT FROM pg_class c JOIN pg_namespace n ON n.oid=c.relnamespace WHERE n.nspname='public');") === 't',
  'Restore target must have an empty public schema')
  const identity = await targetIdentity(target)
  const sha = await digest(archivePath)
  const reservation = await sql(guard, 'BEGIN; LOCK TABLE recovery_guard.state IN EXCLUSIVE MODE; ' +
    'SELECT recovery_guard.verify_history(); ' +
    'UPDATE recovery_guard.state s SET target = ' + quote(identity) + ', generation_floor = generation_floor + 1 ' +
    'FROM recovery_guard.backups b WHERE NOT s.open AND s.job = ' + quote(job) +
    ' AND s.target IS NULL AND b.id = ' + quote(backupId) + ' AND b.digest = ' + quote(sha) +
    " AND b.stored_at >= clock_timestamp() - interval '30 days' AND b.event_count <= s.event_count" +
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
  requireResult(['79', '80'].includes(restoredVersion), 'Backup schema is outside the supported release')

  const facts = await sql(guard,
    'COPY (SELECT owner, bool_or(operation = \'WITHDRAW\'), max(generation) FILTER (WHERE operation = \'RESET\'),' +
    " (array_agg(event_id ORDER BY number DESC) FILTER (WHERE operation = 'AUTH'))[1]" +
    " FROM recovery_guard.events WHERE outcome = 'COMMITTED' GROUP BY owner ORDER BY owner) TO STDOUT;")
  await sql(target, 'BEGIN; SET LOCAL overload.recovery_generation = ' + quote(floor) +
    '; SET LOCAL overload.recovery_token = ' + quote(job) +
    '; CREATE TEMP TABLE recovery_facts(owner uuid PRIMARY KEY, withdrawn boolean NOT NULL, reset_generation bigint, auth_version uuid) ON COMMIT DROP;\n' +
    'COPY recovery_facts FROM STDIN;\n' + (facts ? facts + '\n' : '') + '\\.\n' +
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
  requireResult(await sql(target, 'SELECT token FROM recovery_binding WHERE restored AND NOT recovery_service_open(true);') === job,
    'Restore target is not prepared and fenced')
  const identity = await targetIdentity(target)
  const result = await sql(guard, 'BEGIN; LOCK TABLE recovery_guard.state IN EXCLUSIVE MODE; SELECT recovery_guard.verify_history();' +
    'UPDATE recovery_guard.state SET token = job, job = NULL, open = true, target = NULL, prepared = false ' +
    'WHERE NOT open AND prepared AND job = ' + quote(job) + ' AND target = ' + quote(identity) +
    ' RETURNING token; COMMIT;')
  requireResult(result === job, 'Restore job or target changed before service could resume')
  console.log('open=' + job)
}

const [action, guard, target, ...args] = process.argv.slice(2)
const actions = {
  'init-control': () => initializeControl(guard),
  enroll: () => enroll(guard, target),
  backup: () => backup(guard, target, ...args),
  close: () => close(guard, target),
  restore: () => restore(guard, target, ...args),
  resume: () => resume(guard, target, args[0]),
}
try {
  requireResult(Object.hasOwn(actions, action) && containerName(guard) && (action === 'close' ||
    action === 'init-control' || containerName(target) && guard !== target), 'Invalid recovery command or database targets')
  await actions[action]()
} catch (error) {
  console.error(error.message)
  process.exitCode = 1
}

