import { spawnSync } from 'node:child_process'
import { createHash, createHmac, randomBytes, randomUUID } from 'node:crypto'
import { readFile, writeFile } from 'node:fs/promises'
import { join } from 'node:path'
import { setTimeout } from 'node:timers/promises'

const database = 'overload_common_review'
const user = 'overload_review'
const image = 'postgres:18.7-alpine'
const label = 'com.overload.common-review'
const mount = '/var/lib/postgresql'
const reviewEmail = 'overload-review@example.invalid'
const otpIdentifier = (scope, value) => createHash('sha256').update(scope + '\0' + value).digest('hex')

function prepareReviewOtp(docker, containerId, cluster, searchKey) {
  const emailDigest = (scope, value) => createHmac('sha256', Buffer.from(searchKey, 'base64')).update(scope + '\0' + value).digest('hex')
  const emailKey = emailDigest('email-identity', reviewEmail)
  const emailBucket = emailDigest('request-email', emailKey)
  const loopbackBucket = otpIdentifier('request-ip', '127.0.0.1')
  docker(['exec', containerId, 'psql', '-Xq', '-v', 'ON_ERROR_STOP=1', '-U', user, '-d', database, '-c', `BEGIN;
DO $$
BEGIN
  IF current_database() <> '${database}' OR current_user <> '${user}'
    OR (SELECT system_identifier::text FROM pg_control_system()) <> '${cluster}'
    OR NOT EXISTS (
      SELECT 1 FROM auth_identities
      WHERE provider = 'email' AND issuer = 'overload:email' AND subject = '${emailKey}'
    )
  THEN RAISE EXCEPTION 'Dedicated common review login required';
  END IF;
END $$;
UPDATE email_otp_rate_limits SET hits = 0, window_started_at = CURRENT_TIMESTAMP
 WHERE purpose = 'LOGIN' AND bucket_key IN ('${emailBucket}', '${loopbackBucket}');
UPDATE email_otp_limits SET last_issued_at = NULL
 WHERE purpose = 'LOGIN' AND email_key = '${emailKey}';
COMMIT;`])
}

function command(args, password) {
  const result = spawnSync('docker', args, {
    encoding: 'utf8', timeout: 180_000, windowsHide: true,
    env: { ...process.env, POSTGRES_PASSWORD: password },
  })
  if (result.error || result.status !== 0) {
    throw new Error(`Docker ${args[0] === '--host' ? args[2] : args[0]} failed. Check the local Docker Desktop Linux engine.`, { cause: result.error })
  }
  return result.stdout.trim()
}

export function localReviewDocker() {
  if (['DOCKER_HOST', 'DOCKER_CONTEXT', 'DOCKER_TLS_VERIFY', 'DOCKER_TLS'].some(name => process.env[name])) {
    throw new Error('Unset Docker host/context overrides and select the local Linux engine with docker context use.')
  }
  const endpoint = command(['context', 'inspect', '--format', '{{.Endpoints.docker.Host}}'])
  if (!/^(npipe:\/\/\/\/\.\/pipe\/(dockerDesktopLinuxEngine|docker_engine)|unix:\/\/\/(var\/run\/docker\.sock|[^\r\n]+\/\.(docker|orbstack)\/run\/docker\.sock))$/.test(endpoint)) {
    throw new Error('The review database requires a local Docker Desktop or local Unix Docker engine.')
  }
  const docker = (args, password) => command(['--host', endpoint, ...args], password)
  if (docker(['info', '--format', '{{.OSType}}']) !== 'linux') throw new Error('Docker Linux containers required.')
  return docker
}

export async function openReviewDatabase(docker, directory) {
  const descriptor = join(directory, 'database.private.json')
  let state
  try {
    state = JSON.parse(await readFile(descriptor, 'utf8'))
  } catch (error) {
    if (error.code !== 'ENOENT') throw error
    state = { id: randomUUID(), password: randomBytes(32).toString('hex'),
      emailAesKey: randomBytes(32).toString('base64'), emailSearchKey: randomBytes(32).toString('base64') }
    await writeFile(descriptor, JSON.stringify(state), { flag: 'wx', mode: 0o600 })
  }
  const { id, password, emailAesKey, emailSearchKey } = state
  if (!/^[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}$/.test(id) || !/^[0-9a-f]{64}$/.test(password)) {
    throw new Error('Invalid local review database descriptor.')
  }
  if (![emailAesKey, emailSearchKey].every(value => typeof value === 'string' && /^[A-Za-z0-9+/]{43}=$/.test(value))) {
    throw new Error('Select a fresh V72 review database. This review descriptor predates protected email storage.')
  }
  const name = 'overload-common-review-' + id
  const identity = label + '=' + id
  const clusterPath = join(directory, 'cluster-id')
  const previousCluster = await readFile(clusterPath, 'utf8').catch(error => {
    if (error.code !== 'ENOENT') throw error
    return null
  })
  const verifyVolume = () => {
    const [volume] = JSON.parse(docker(['volume', 'inspect', name]))
    if (volume.Name !== name || volume.Labels?.[label] !== id || volume.Driver !== 'local' || Object.keys(volume.Options ?? {}).length) {
      throw new Error('Review volume identity mismatch.')
    }
  }
  const inspect = () => {
    verifyVolume()
    const [container] = JSON.parse(docker(['container', 'inspect', name]))
    const [storage] = container.Mounts
    const binding = container.HostConfig.PortBindings?.['5432/tcp']
    if (container.Name !== '/' + name || container.Config.Labels?.[label] !== id || container.Config.Image !== image
      || container.Mounts.length !== 1 || storage.Type !== 'volume' || storage.Name !== name || storage.Destination !== mount
      || container.HostConfig.NetworkMode === 'host' || binding?.length !== 1 || binding[0].HostIp !== '127.0.0.1') {
      throw new Error('Review PostgreSQL container identity mismatch.')
    }
    return container
  }
  const volumes = docker(['volume', 'ls', '--format', '{{.Name}}']).split(/\r?\n/)
  if (!volumes.includes(name)) {
    if (previousCluster) throw new Error('Review Docker volume is missing. Restore the local volume or run an explicit reset.')
    docker(['volume', 'create', '--label', identity, name])
  }
  verifyVolume()
  const containers = docker(['container', 'ls', '-a', '--filter', 'name=^/' + name + '$', '--format', '{{.Names}}'])
  if (!containers) {
    docker(['container', 'create', '--name', name, '--label', identity,
      '--publish', '127.0.0.1::5432', '--mount', `type=volume,source=${name},target=${mount}`,
      '--env', 'POSTGRES_DB=' + database, '--env', 'POSTGRES_USER=' + user, '--env', 'POSTGRES_PASSWORD', image], password)
  }
  const stop = () => {
    const container = inspect()
    if (container.State.Running) docker(['container', 'stop', '--time', '15', container.Id])
  }
  const container = inspect()
  const startedHere = !container.State.Running
  if (startedHere) docker(['container', 'start', container.Id])
  try {
    const bindings = inspect().NetworkSettings.Ports?.['5432/tcp']
    const port = Number(bindings?.[0]?.HostPort)
    if (bindings?.length !== 1 || bindings[0].HostIp !== '127.0.0.1' || port <= 1024 || [5432, 5433].includes(port) || !Number.isInteger(port)) {
      throw new Error('Dedicated loopback PostgreSQL port required.')
    }
    for (let attempt = 0; attempt < 30; attempt++) {
      let cluster
      try {
        docker(['exec', container.Id, 'pg_isready', '-h', '127.0.0.1', '-U', user, '-d', database])
        cluster = docker(['exec', container.Id, 'psql', '-XAtq', '-U', user, '-d', database,
          '-c', 'SELECT system_identifier FROM pg_control_system()'])
      } catch {
        // PostgreSQL may still be initializing its new volume.
      }
      if (/^[0-9]+$/.test(cluster ?? '')) {
        if (previousCluster && cluster !== previousCluster) throw new Error('PostgreSQL cluster identity changed.')
        if (!previousCluster) await writeFile(clusterPath, cluster, { flag: 'wx', mode: 0o600 })
        return { port, password, cluster, stop, startedHere, containerId: container.Id, emailAesKey, emailSearchKey,
          prepareOtpRequest: () => prepareReviewOtp(docker, container.Id, cluster, emailSearchKey) }
      }
      await setTimeout(1000)
    }
    throw new Error('Dedicated PostgreSQL did not become ready.')
  } catch (error) {
    if (startedHere) stop()
    throw error
  }
}
