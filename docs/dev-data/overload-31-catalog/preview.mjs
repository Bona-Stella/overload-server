import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';

const read = path => readFileSync(path, 'utf8');
const parse = path => JSON.parse(read(path));
const catalog = parse(new URL('./catalog.json', import.meta.url));
const migration = read(new URL('../../../src/main/resources/db/migration/V45__rebuild_standard_muscle_catalog.sql', import.meta.url));
const names = new Set([...migration.matchAll(/'d3200000-[^']+'::uuid,'[A-Z]+','([^']+)'/g)].map(match => match[1]));
const byKey = new Map(catalog.exercises.map(row => [row.key, row]));
const unique = values => new Set(values).size === values.length;

assert.equal(names.size, 32);
assert.equal(byKey.size, 30);
assert.equal(catalog.exercises.length, byKey.size);
assert.ok(unique(catalog.exercises.map(row => row.id)));
assert.ok(unique(catalog.exercises.map(row => row.name.normalize('NFKC').replace(/\s/g,''))), 'Standard names must not be duplicated by equipment');
assert.equal(catalog.exercises.filter(row => row.type === 'WEIGHT' && row.method === 'SETS_REPS').length, 28);
assert.equal(catalog.exercises.filter(row => row.type === 'CARDIO' && row.method === 'CARDIO').length, 2);
assert.equal(catalog.exercises.filter(row => row.jointType === 'COMPOUND').length, 14);
assert.equal(catalog.exercises.filter(row => row.jointType === 'ISOLATION').length, 14);
assert.deepEqual(catalog.exercises.filter(row => row.sourceId).map(row => [row.key, row.sourceId]),
  [['pull_machine_high_row', 'nZZZy9m']]);
assert.equal(catalog.highRowSource.id, 'nZZZy9m');
assert.equal(catalog.highRowSource.position, 729);
for (const row of catalog.exercises) {
  assert.ok(row.steps.length >= 4 && row.steps.length <= 6 && row.steps.every(step => /[가-힣]/u.test(step)), row.key);
  assert.ok(/[가-힣]/u.test(row.name), row.key);
  if (row.type === 'WEIGHT') {
    assert.ok(['COMPOUND', 'ISOLATION'].includes(row.jointType), row.key);
    assert.ok(['PUSH', 'PULL', 'LEGS'].includes(row.ppl), row.key);
    assert.ok(['FRONT', 'BACK'].includes(row.frontBack), row.key);
  } else {
    assert.deepEqual([row.jointType, row.ppl, row.frontBack], [null, null, null], row.key);
  }
  const targets = [...row.primary, ...row.secondary];
  assert.ok(unique(targets) && targets.every(name => names.has(name)), row.key);
}

const args = process.argv.slice(2);
const approve = args[0] === '--approve';
if (approve) args.shift();
const [regionsPath, resolutionsPath, ...extra] = args;
if (extra.length || approve && !regionsPath) {
  throw new Error('사용법: node preview.mjs [--approve] [reviewed-regions.json [resolutions.json]]');
}
const reuse = resolutionsPath ? parse(resolutionsPath) : {};
assert.ok(reuse && typeof reuse === 'object' && !Array.isArray(reuse));
for (const [key, id] of Object.entries(reuse)) {
  assert.ok(byKey.has(key) && (id === null || /^[\da-f]{8}-(?:[\da-f]{4}-){3}[\da-f]{12}$/i.test(id)), key);
}
const regions = regionsPath ? parse(regionsPath) : {};
assert.ok(regions && typeof regions === 'object' && !Array.isArray(regions));
for (const [key, code] of Object.entries(regions)) {
  assert.ok(byKey.get(key)?.type === 'WEIGHT' && ['CHEST','BACK','SHOULDERS','ARMS','LEGS','CORE'].includes(code), key);
}
if (approve) for (const row of catalog.exercises.filter(row => row.type === 'WEIGHT')) {
  assert.ok(Object.hasOwn(regions, row.key), 'Missing explicitly reviewed region: ' + row.key);
}
const sqlJson = value => "'" + JSON.stringify(value).replaceAll("'", "''") + "'::jsonb";
const plan = read(new URL('./catalog-plan.sql', import.meta.url))
  .replace('/* CATALOG_JSON */', () => sqlJson(catalog))
  .replace('/* REUSE_JSON */', () => sqlJson(reuse))
  .replace('/* REGIONS_JSON */', () => sqlJson(regions))
  .replace('/* APPROVE */', approve ? 'true' : 'false');
process.stdout.write('BEGIN;\n' + plan + '\nROLLBACK;\n');
