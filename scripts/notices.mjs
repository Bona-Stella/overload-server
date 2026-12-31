import { spawnSync } from 'node:child_process'
import { readFileSync } from 'node:fs'

const [action, container, database, file] = process.argv.slice(2)
const actions = new Set(['list', 'seed', 'create', 'edit', 'publish'])
const initialNotices = new Map([
  ['public-testbed', ['OVERLOAD 공개 테스트베드 운영 안내', 'GENERAL']],
  ['public-v1', ['OVERLOAD 테스트 버전 공개 안내', 'UPDATE']],
  ['legal-v1', ['이용약관 및 개인정보 처리방침 안내', 'POLICY']],
  ['about-and-guide', ['OVERLOAD 소개 및 사용법 안내', 'GUIDE']],
])
const koreanDate = new Intl.DateTimeFormat('en-CA', { year: 'numeric', month: '2-digit', day: '2-digit', timeZone: 'Asia/Seoul' })
const own = (value, key) => Object.hasOwn(value, key)
const sqlJson = data => "convert_from(decode('" + Buffer.from(JSON.stringify(data)).toString('hex') + "', 'hex'), 'UTF8')::jsonb"
function requireThat(condition, message) {
  if (!condition) throw new Error(message)
}

function validate(input, operation) {
  requireThat(input && typeof input === 'object' && !Array.isArray(input), 'Expected a notice JSON object')
  const allowed = {
    seed: ['key', 'title', 'body', 'type', 'importance', 'publishedAt', 'effectiveOn', 'termsVersion', 'privacyVersion'],
    create: ['key', 'title', 'body', 'type', 'importance', 'effectiveOn', 'termsVersion', 'privacyVersion'],
    edit: ['key', 'expectedUpdatedAt', 'revisionChange', 'title', 'body', 'type', 'importance', 'effectiveOn', 'termsVersion', 'privacyVersion'],
    publish: ['key', 'expectedUpdatedAt', 'publishedAt'],
  }[operation]
  requireThat(Object.keys(input).every(key => allowed.includes(key)), 'Unsupported notice field')
  requireThat(typeof input.key === 'string' && /^[a-z0-9][a-z0-9-]{0,79}$/.test(input.key), 'Invalid notice key')
  const body = operation === 'seed' || operation === 'create'
  if (body || own(input, 'title')) requireThat(typeof input.title === 'string' && input.title.trim() && [...input.title].length <= 200, 'Invalid notice title')
  if (body || own(input, 'body')) requireThat(typeof input.body === 'string' && input.body.trim() && [...input.body].length <= 30000, 'Invalid notice body')
  if (body || own(input, 'type')) requireThat(['GENERAL', 'UPDATE', 'POLICY', 'GUIDE'].includes(input.type), 'Invalid notice type')
  if (own(input, 'importance')) requireThat(['NORMAL', 'IMPORTANT'].includes(input.importance), 'Invalid importance')
  if (own(input, 'effectiveOn')) requireThat(input.effectiveOn === null || (typeof input.effectiveOn === 'string' && /^\d{4}-\d{2}-\d{2}$/.test(input.effectiveOn)), 'Expected YYYY-MM-DD for effectiveOn')
  for (const key of ['termsVersion', 'privacyVersion']) {
    if (own(input, key)) requireThat(input[key] === null || (typeof input[key] === 'string' && /^\d+\.\d+$/.test(input[key]) && input[key].length <= 20), 'Invalid document version')
  }
  const instant = value => typeof value === 'string' && /^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d{1,6})?(?:Z|[+-]\d{2}:\d{2})$/.test(value) && Number.isFinite(Date.parse(value))
  if (operation === 'edit' || operation === 'publish') requireThat(instant(input.expectedUpdatedAt), 'Use updatedAt from list as expectedUpdatedAt')
  if (operation === 'publish' || operation === 'seed') requireThat(instant(input.publishedAt), 'Specify publishedAt with a timezone')
  if (operation === 'seed') {
    const [title, type] = initialNotices.get(input.key)
    requireThat(input.title === title && input.type === type, 'Initial notice title or type does not match ' + input.key)
    requireThat(koreanDate.format(Date.parse(input.publishedAt)) === '2027-01-02', 'Initial publication date must be 2027-01-02 KST')
    if (input.key === 'legal-v1') {
      requireThat(input.termsVersion === '1.0' && input.privacyVersion === '1.0', 'Initial legal notice must link both v1.0 documents')
    }
  }
  if (operation === 'edit') {
    requireThat(['KEEP', 'INCREASE'].includes(input.revisionChange), 'Specify revisionChange KEEP or INCREASE')
    requireThat(Object.keys(input).some(key => !['key', 'expectedUpdatedAt', 'revisionChange'].includes(key)), 'Provide a field to edit')
  }
  return input
}

function run() {
  requireThat(actions.has(action) && typeof container === 'string' && /^[a-zA-Z0-9][a-zA-Z0-9_.-]{0,127}$/.test(container)
    && typeof database === 'string' && /^overload(?:_[a-zA-Z0-9_]+)?$/.test(database),
    'Usage: node scripts/notices.mjs list|seed|create|edit|publish CONTAINER DATABASE [INPUT.json]')
  requireThat((action === 'list') === (file === undefined), 'JSON input file is required for mutations')
  const list = `
    SELECT json_build_object('key', notice_key, 'title', title, 'type', type, 'status', status, 'revision', revision,
        'publishedAt', to_char(published_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'),
        'updatedAt', to_char(updated_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'))
    FROM notices ORDER BY published_at DESC NULLS LAST, notice_key;`
  let operation = ''
  if (action !== 'list') {
    const parsed = JSON.parse(readFileSync(file, 'utf8').replace(/^\uFEFF/, ''))
    if (action === 'seed') {
      requireThat(Array.isArray(parsed) && parsed.length === initialNotices.size && new Set(parsed.map(item => item?.key)).size === initialNotices.size
        && parsed.every(item => initialNotices.has(item?.key)), 'Expected the four approved initial notices with their stable keys')
    }
    const input = (action === 'seed' ? parsed : [parsed]).map(row => validate(row, action))
    if (action === 'seed' || action === 'create') {
      operation = `
        INSERT INTO notices (notice_key, title, body, type, importance, status, published_at, effective_on, terms_version, privacy_version)
        SELECT item->>'key', item->>'title', item->>'body', item->>'type', COALESCE(item->>'importance', 'NORMAL'),
          '${action === 'seed' ? 'PUBLISHED' : 'DRAFT'}', (item->>'publishedAt')::timestamptz, (item->>'effectiveOn')::date,
          item->>'termsVersion', item->>'privacyVersion' FROM jsonb_array_elements(${sqlJson(input)}) AS item
        ${action === 'seed' ? 'ON CONFLICT (notice_key) DO NOTHING' : ''};`
    } else {
      const changes = action === 'publish'
        ? "status = 'PUBLISHED', published_at = (item->>'publishedAt')::timestamptz"
        : `title = COALESCE(item->>'title', title), body = COALESCE(item->>'body', body),
          type = COALESCE(item->>'type', type), importance = COALESCE(item->>'importance', importance),
          effective_on = CASE WHEN item ? 'effectiveOn' THEN (item->>'effectiveOn')::date ELSE effective_on END,
          terms_version = CASE WHEN item ? 'termsVersion' THEN item->>'termsVersion' ELSE terms_version END,
          privacy_version = CASE WHEN item ? 'privacyVersion' THEN item->>'privacyVersion' ELSE privacy_version END,
          revision = CASE WHEN item->>'revisionChange' = 'INCREASE' THEN revision + 1 ELSE revision END`
      operation = `
        DO $notice$
        DECLARE item jsonb := ${sqlJson(input[0])};
        BEGIN
          UPDATE notices SET ${changes}, updated_at = GREATEST(clock_timestamp(), updated_at + interval '1 microsecond')
          WHERE notice_key = item->>'key' AND updated_at = (item->>'expectedUpdatedAt')::timestamptz
          ${action === 'publish' ? "AND status = 'DRAFT'" : ''};
          IF NOT FOUND THEN RAISE EXCEPTION 'Notice missing, already published, or changed; run list before retrying'; END IF;
        END $notice$;`
    }
  }
  const query = `BEGIN ${action === 'list' ? 'READ ONLY' : ''};
    SET LOCAL statement_timeout = '15s';
    SET LOCAL lock_timeout = '3s';
    DO $gate$ BEGIN
      IF (SELECT version FROM flyway_schema_history WHERE success AND version IS NOT NULL ORDER BY installed_rank DESC LIMIT 1)
          IS DISTINCT FROM '91' THEN RAISE EXCEPTION 'Expected Overload Flyway V91'; END IF;
    END $gate$;
    ${operation}
    ${list}
    COMMIT;`
  const result = spawnSync('docker', ['exec', '-i', container, 'sh', '-eu', '-c',
    'exec psql -X -qAt -v ON_ERROR_STOP=1 -U "$POSTGRES_USER" -d "$1"', 'notice-operator', database],
  { input: query, encoding: 'utf8', stdio: ['pipe', 'pipe', 'inherit'], windowsHide: true, timeout: 30000 })
  if (result.error) throw result.error
  requireThat(result.status === 0, 'Notice database command failed')
  process.stdout.write(result.stdout)
}

try { run() } catch (error) {
  console.error(error instanceof SyntaxError ? 'Invalid notice JSON' : error.message)
  process.exitCode = 1
}
