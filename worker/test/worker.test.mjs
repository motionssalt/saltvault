import test from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import { execFileSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const WORKER_DIR = path.resolve(__dirname, '..');
const OUT_FILE = path.join('/tmp', 'saltvault_worker_bundle_r2.mjs');

const esbuildCandidates = [
  path.join(WORKER_DIR, 'node_modules', '.bin', 'esbuild'),
  '/app/applet/node_modules/.bin/esbuild',
];
const esbuildBin = esbuildCandidates.find((p) => fs.existsSync(p));
if (esbuildBin) {
  execFileSync(esbuildBin, [
    path.join(WORKER_DIR, 'src', 'index.ts'),
    '--bundle',
    '--format=esm',
    '--platform=neutral',
    '--target=es2022',
    `--outfile=${OUT_FILE}`,
  ]);
} else {
  execFileSync('npx', [
    'esbuild',
    path.join(WORKER_DIR, 'src', 'index.ts'),
    '--bundle',
    '--format=esm',
    '--platform=neutral',
    '--target=es2022',
    `--outfile=${OUT_FILE}`,
  ], { cwd: WORKER_DIR });
}

const workerMod = await import(`file://${OUT_FILE}?t=${Date.now()}`);
const handleRequest = workerMod.handleRequest;

class FakeD1Statement {
  constructor(db, sql, params = []) {
    this.db = db;
    this.sql = sql;
    this.params = params;
  }
  bind(...params) {
    return new FakeD1Statement(this.db, this.sql, params);
  }
  async first(col) {
    const stmt = this.db.prepare(this.sql);
    const row = stmt.get(...this.params);
    if (!row) return null;
    if (col) return row[col];
    return { ...row };
  }
  async all() {
    const stmt = this.db.prepare(this.sql);
    const results = stmt.all(...this.params).map((r) => ({ ...r }));
    return { results, success: true, meta: {} };
  }
  async run() {
    const stmt = this.db.prepare(this.sql);
    const info = stmt.run(...this.params);
    return {
      results: [],
      success: true,
      meta: { changes: Number(info.changes ?? 0), last_row_id: Number(info.lastInsertRowid ?? 0) },
    };
  }
}

class FakeD1 {
  constructor(schemaSql) {
    this.db = new DatabaseSync(':memory:');
    this.db.exec(schemaSql);
  }
  exec(sql) {
    this.db.exec(sql);
  }
  prepare(sql) {
    return new FakeD1Statement(this.db, sql);
  }
}

function makeEnv(schemaSql) {
  return {
    DB: new FakeD1(schemaSql),
    ADMIN_PASSWORD: 'test-admin-password-r2',
    SESSION_ENC_KEY: crypto.randomBytes(32).toString('base64'),
    JOB_AUTH_SECRET: 'test-job-auth-secret-1234567890',
    GH_DISPATCH_TOKEN: 'test-gh-token',
    TELEGRAM_API_ID: '1234567',
    TELEGRAM_API_HASH: '0123456789abcdef0123456789abcdef',
    GITHUB_OWNER: 'motionssalt',
    GITHUB_REPO: 'saltvault',
    LOGIN_WORKFLOW_FILE: 'telegram-login.yml',
    MAX_NEW_CHANNELS_PER_DAY: '5',
    DEFAULT_LEASE_TTL_SEC: '300',
    DEFAULT_SAFETY_COOLDOWN_SEC: '60',
    DEFAULT_CLEAN_RELEASE_COOLDOWN_SEC: '5',
    LOGIN_JOB_TIMEOUT_SEC: '300',
  };
}

async function reqJson(env, method, pathStr, { body, headers = {} } = {}) {
  const req = new Request(`https://saltvault.test${pathStr}`, {
    method,
    headers: { 'content-type': 'application/json', ...headers },
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
  const res = await handleRequest(req, env);
  const text = await res.text();
  let json = null;
  try {
    json = JSON.parse(text);
  } catch {
    json = { raw: text };
  }
  return { status: res.status, headers: res.headers, json };
}

test('R2 migration drops file tables without touching connected slot-1 session', async () => {
  const schemaSql = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
  const migSql = fs.readFileSync(path.join(WORKER_DIR, 'migrations', '002_drop_file_tables.sql'), 'utf8');
  const env = makeEnv(schemaSql);

  // Simulate pre-R2 legacy file tables + connected slot-1
  env.DB.exec(`
    CREATE TABLE files (id TEXT PRIMARY KEY, name TEXT);
    CREATE TABLE file_parts (id TEXT PRIMARY KEY, file_id TEXT);
    INSERT INTO files VALUES ('f_legacy', 'old.mp4');
    UPDATE slots SET status='connected', session_enc='v1:abc:def', tg_user_id='5551234567' WHERE id='slot-1';
  `);

  // Apply migration + schema.sql idempotently
  env.DB.exec(migSql);
  env.DB.exec(schemaSql);

  const tables = (await env.DB.prepare("SELECT name FROM sqlite_master WHERE type='table'").all()).results.map((r) => r.name);
  assert.ok(!tables.includes('files'), 'files table should be dropped');
  assert.ok(!tables.includes('file_parts'), 'file_parts table should be dropped');

  const slot1 = await env.DB.prepare("SELECT status, session_enc, tg_user_id FROM slots WHERE id='slot-1'").first();
  assert.equal(slot1.status, 'connected');
  assert.equal(slot1.session_enc, 'v1:abc:def');
  assert.equal(slot1.tg_user_id, '5551234567');
});

test('R2 health, Bearer admin login, telegram-config auth, and overview without files table', async () => {
  const schemaSql = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
  const env = makeEnv(schemaSql);

  const health = await reqJson(env, 'GET', '/api/health');
  assert.equal(health.status, 200);
  assert.equal(health.json.version, '0.3.0');
  assert.equal(health.json.slots_configured, 3);

  // Unauthenticated telegram-config must be 401
  const unauthCfg = await reqJson(env, 'GET', '/api/admin/telegram-config');
  assert.equal(unauthCfg.status, 401);

  // Login returns Bearer token (used by Android app)
  const login = await reqJson(env, 'POST', '/api/admin/login', {
    body: { password: env.ADMIN_PASSWORD },
  });
  assert.equal(login.status, 200);
  assert.ok(login.json.token && login.json.token.length >= 32);

  const authHdr = { Authorization: `Bearer ${login.json.token}` };
  const tgCfg = await reqJson(env, 'GET', '/api/admin/telegram-config', { headers: authHdr });
  assert.equal(tgCfg.status, 200);
  assert.equal(tgCfg.json.configured, true);
  assert.equal(tgCfg.json.telegram_api_id, 1234567);

  const overview = await reqJson(env, 'GET', '/api/admin/overview', { headers: authHdr });
  assert.equal(overview.status, 200);
  assert.equal(overview.json.summary.index_mode, 'telegram_pinned_json_v1');

  // Web home points to Android app; /library returns 410 GONE; /connect stays 200
  const home = await reqJson(env, 'GET', '/');
  assert.equal(home.status, 200);
  assert.ok(home.json.raw.includes('Android'));
  const lib = await reqJson(env, 'GET', '/library');
  assert.equal(lib.status, 410);
  const conn = await reqJson(env, 'GET', '/connect');
  assert.equal(conn.status, 200);
  // Legacy /api/v1/files returns 410 GONE
  const legacy = await reqJson(env, 'GET', '/api/v1/files');
  assert.equal(legacy.status, 410);
  assert.equal(legacy.json.error.code, 'FILE_INDEX_MOVED_TO_TELEGRAM');
});

test('R2 per-tool channel isolation: two keys get separate channels and cannot cross-read', async () => {
  const schemaSql = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
  const env = makeEnv(schemaSql);

  // Connect slot-1 and slot-2 with mock sessions
  await env.DB.prepare("UPDATE slots SET status='connected', session_enc='enc1' WHERE id='slot-1'").run();
  await env.DB.prepare("UPDATE slots SET status='connected', session_enc='enc2' WHERE id='slot-2'").run();

  const login = await reqJson(env, 'POST', '/api/admin/login', {
    body: { password: env.ADMIN_PASSWORD },
  });
  const adminHdr = { Authorization: `Bearer ${login.json.token}` };

  // Create API keys for two separate tools (no explicit allowed_spaces -> auto-scoped to [slugify(label)])
  const k1Res = await reqJson(env, 'POST', '/api/admin/api-keys', {
    headers: adminHdr,
    body: { label: 'Tool Alpha' },
  });
  const k2Res = await reqJson(env, 'POST', '/api/admin/api-keys', {
    headers: adminHdr,
    body: { label: 'Tool Beta' },
  });
  assert.equal(k1Res.status, 201);
  assert.equal(k2Res.status, 201);
  assert.deepEqual(k1Res.json.api_key.allowed_spaces, ['tool-alpha']);
  assert.deepEqual(k2Res.json.api_key.allowed_spaces, ['tool-beta']);

  const h1 = { Authorization: `Bearer ${k1Res.json.api_key.raw_key}` };
  const h2 = { Authorization: `Bearer ${k2Res.json.api_key.raw_key}` };

  // Whoami returns default_space
  const w1 = await reqJson(env, 'GET', '/api/v1/whoami', { headers: h1 });
  assert.equal(w1.json.api_key.default_space, 'tool-alpha');

  // Lease slots & auto-create channels (name omitted -> uses key's tool slug)
  const l1 = await reqJson(env, 'POST', '/api/v1/slots/lease', { headers: h1, body: { skip_session: true } });
  const l2 = await reqJson(env, 'POST', '/api/v1/slots/lease', { headers: h2, body: { skip_session: true } });
  assert.equal(l1.status, 200);
  assert.equal(l2.status, 200);

  const e1 = await reqJson(env, 'POST', '/api/v1/spaces/ensure', { headers: h1, body: { lease_token: l1.json.lease.lease_token } });
  const e2 = await reqJson(env, 'POST', '/api/v1/spaces/ensure', { headers: h2, body: { lease_token: l2.json.lease.lease_token } });
  assert.equal(e1.json.action, 'create');
  assert.equal(e1.json.space.slug, 'tool-alpha');
  assert.equal(e2.json.action, 'create');
  assert.equal(e2.json.space.slug, 'tool-beta');

  await reqJson(env, 'POST', '/api/v1/spaces/register', {
    headers: h1,
    body: { space_id: e1.json.space.id, lease_token: l1.json.lease.lease_token, tg_channel_id: '2000000011' },
  });
  await reqJson(env, 'POST', '/api/v1/spaces/register', {
    headers: h2,
    body: { space_id: e2.json.space.id, lease_token: l2.json.lease.lease_token, tg_channel_id: '2000000022' },
  });

  // Each key sees ONLY its own channel
  const list1 = await reqJson(env, 'GET', '/api/v1/spaces', { headers: h1 });
  const list2 = await reqJson(env, 'GET', '/api/v1/spaces', { headers: h2 });
  assert.deepEqual(list1.json.spaces.map((s) => s.slug), ['tool-alpha']);
  assert.deepEqual(list2.json.spaces.map((s) => s.slug), ['tool-beta']);

  // Admin sees BOTH channels together (for Android top-level folders)
  const listAdmin = await reqJson(env, 'GET', '/api/admin/spaces', { headers: adminHdr });
  assert.equal(listAdmin.json.spaces.length, 2);

  // Cross-tool ensure must return 403 FORBIDDEN_SPACE
  const cross = await reqJson(env, 'POST', '/api/v1/spaces/ensure', {
    headers: h1,
    body: { name: 'tool-beta', lease_token: l1.json.lease.lease_token },
  });
  assert.equal(cross.status, 403);
  assert.equal(cross.json.error.code, 'FORBIDDEN_SPACE');

  // Release leases
  await reqJson(env, 'POST', '/api/v1/slots/release', { headers: h1, body: { lease_token: l1.json.lease.lease_token } });
  await reqJson(env, 'POST', '/api/v1/slots/release', { headers: h2, body: { lease_token: l2.json.lease.lease_token } });
});

test('R2.1 API key reveal, rotate (creates new & revokes old), legacy fallback, revoke, and delete', async () => {
  const schemaSql = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
  const env = makeEnv(schemaSql);

  const login = await reqJson(env, 'POST', '/api/admin/login', { body: { password: env.ADMIN_PASSWORD } });
  const adminHdr = { Authorization: `Bearer ${login.json.token}` };

  // Create key -> has_secret=true & reveal returns exact raw_key
  const created = await reqJson(env, 'POST', '/api/admin/api-keys', {
    headers: adminHdr,
    body: { label: 'SaltyEditor' },
  });
  assert.equal(created.status, 201);
  assert.equal(created.json.api_key.has_secret, true);
  const oldId = created.json.api_key.id;
  const oldRaw = created.json.api_key.raw_key;

  const list1 = await reqJson(env, 'GET', '/api/admin/api-keys', { headers: adminHdr });
  assert.equal(list1.json.api_keys[0].has_secret, true);
  assert.equal(list1.json.api_keys[0].raw_key, undefined);
  assert.equal(list1.json.api_keys[0].key_enc, undefined);

  const rev1 = await reqJson(env, 'POST', `/api/admin/api-keys/${oldId}/reveal`, { headers: adminHdr });
  assert.equal(rev1.status, 200);
  assert.equal(rev1.json.raw_key, oldRaw);

  // Unauthenticated reveal must fail
  const unauthRev = await reqJson(env, 'POST', `/api/admin/api-keys/${oldId}/reveal`);
  assert.equal(unauthRev.status, 401);

  // Rotate creates a brand-new active key with same label & channel and revokes old key
  const rot = await reqJson(env, 'POST', `/api/admin/api-keys/${oldId}/rotate`, { headers: adminHdr });
  assert.equal(rot.status, 201);
  assert.equal(rot.json.rotated_from_id, oldId);
  const newId = rot.json.api_key.id;
  const newRaw = rot.json.api_key.raw_key;
  assert.notEqual(newId, oldId);
  assert.notEqual(newRaw, oldRaw);
  assert.equal(rot.json.api_key.label, 'SaltyEditor');
  assert.deepEqual(rot.json.api_key.allowed_spaces, ['saltyeditor']);

  // Old key no longer authenticates; new key does
  const oldWho = await reqJson(env, 'GET', '/api/v1/whoami', { headers: { Authorization: `Bearer ${oldRaw}` } });
  assert.equal(oldWho.status, 401);
  const newWho = await reqJson(env, 'GET', '/api/v1/whoami', { headers: { Authorization: `Bearer ${newRaw}` } });
  assert.equal(newWho.status, 200);
  assert.equal(newWho.json.api_key.default_space, 'saltyeditor');

  // Legacy key with key_enc = NULL returns 404 KEY_SECRET_UNAVAILABLE on reveal, yet can still be rotated
  await env.DB.prepare('UPDATE api_keys SET key_enc = NULL WHERE id = ?').bind(oldId).run();
  const legRev = await reqJson(env, 'POST', `/api/admin/api-keys/${oldId}/reveal`, { headers: adminHdr });
  assert.equal(legRev.status, 404);
  assert.equal(legRev.json.error.code, 'KEY_SECRET_UNAVAILABLE');

  // Explicit revoke endpoint sets revoked_at
  const revokeRes = await reqJson(env, 'POST', `/api/admin/api-keys/${newId}/revoke`, { headers: adminHdr });
  assert.equal(revokeRes.status, 200);
  assert.ok(revokeRes.json.revoked_at);

  // DELETE permanently removes key row
  const delRes = await reqJson(env, 'DELETE', `/api/admin/api-keys/${oldId}`, { headers: adminHdr });
  assert.equal(delRes.status, 200);
  assert.equal(delRes.json.deleted, true);

  const list2 = await reqJson(env, 'GET', '/api/admin/api-keys', { headers: adminHdr });
  assert.deepEqual(list2.json.api_keys.map((k) => k.id), [newId]);
});

test('Agent guide & authenticated client bundle download match repo and reject unauthenticated requests', async () => {
  const schemaSql = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
  const env = makeEnv(schemaSql);

  // Unauthenticated must be 401 on all 3 endpoints
  for (const p of ['/api/v1/agent-guide', '/api/v1/client/info', '/api/v1/client.tar.gz']) {
    const r = await reqJson(env, 'GET', p);
    assert.equal(r.status, 401, `${p} must require auth`);
  }

  // Create admin session & API key
  const login = await reqJson(env, 'POST', '/api/admin/login', { body: { password: env.ADMIN_PASSWORD } });
  const adminHdr = { Authorization: `Bearer ${login.json.token}` };
  const created = await reqJson(env, 'POST', '/api/admin/api-keys', { headers: adminHdr, body: { label: 'AgentBot' } });
  const rawKey = created.json.api_key.raw_key;
  const keyId = created.json.api_key.id;
  const keyHdr = { Authorization: `Bearer ${rawKey}` };

  // Guide JSON served to Admin matches raw markdown with live origin filled in
  const guideAdmin = await reqJson(env, 'GET', '/api/v1/agent-guide?format=json', { headers: adminHdr });
  assert.equal(guideAdmin.status, 200);
  assert.equal(guideAdmin.json.base_url, 'https://saltvault.test');
  assert.ok(!guideAdmin.json.markdown.includes('{{SALTVAULT_URL}}'));
  assert.ok(guideAdmin.json.markdown.includes('https://saltvault.test'));
  assert.ok(!guideAdmin.json.markdown.includes(rawKey), 'Guide must NEVER contain real API key');

  // Guide markdown served to API key matches repo source template after substitution
  const guideKeyReq = new Request('https://saltvault.test/api/v1/agent-guide', { headers: keyHdr });
  const guideKeyRes = await handleRequest(guideKeyReq, env);
  assert.equal(guideKeyRes.status, 200);
  const guideMd = await guideKeyRes.text();
  assert.equal(guideMd, guideAdmin.json.markdown);
  const repoTemplate = fs.readFileSync(path.join(WORKER_DIR, '..', 'docs', 'USING_SALTVAULT.md'), 'utf8');
  assert.equal(
    guideMd,
    repoTemplate
      .replaceAll('{{SALTVAULT_URL}}', 'https://saltvault.test')
      .replaceAll('{{GUIDE_VERSION}}', guideAdmin.json.guide_version)
      .replaceAll('{{CLIENT_SHA256}}', guideAdmin.json.client.sha256)
  );

  // Client tarball served to API key has matching SHA-256 and valid gzip header
  const dlReq = new Request('https://saltvault.test/api/v1/client.tar.gz', { headers: keyHdr });
  const dlRes = await handleRequest(dlReq, env);
  assert.equal(dlRes.status, 200);
  assert.equal(dlRes.headers.get('content-type'), 'application/gzip');
  const buf = Buffer.from(await dlRes.arrayBuffer());
  assert.equal(buf[0], 0x1f);
  assert.equal(buf[1], 0x8b);
  const sha = crypto.createHash('sha256').update(buf).digest('hex');
  assert.equal(sha, dlRes.headers.get('x-content-sha256'));
  assert.equal(sha, guideAdmin.json.client.sha256);

  // Revoked API key is rejected
  await reqJson(env, 'POST', `/api/admin/api-keys/${keyId}/revoke`, { headers: adminHdr });
  const revDl = await reqJson(env, 'GET', '/api/v1/client.tar.gz', { headers: keyHdr });
  assert.equal(revDl.status, 401);
});
