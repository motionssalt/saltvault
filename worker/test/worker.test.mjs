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
const OUT_FILE = path.join('/tmp', 'saltvault_worker_bundle.mjs');

// Bundle worker TS into a single ESM module using esbuild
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

// Minimal faithful D1 adapter over node:sqlite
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
    return { ok: true, results };
  }
  async run() {
    const stmt = this.db.prepare(this.sql);
    const info = stmt.run(...this.params);
    return { ok: true, meta: { changes: Number(info.changes ?? 0) } };
  }
}

class FakeD1Database {
  constructor(schemaSql) {
    this.db = new DatabaseSync(':memory:');
    this.db.exec('PRAGMA foreign_keys = ON;');
    this.db.exec(schemaSql);
  }
  prepare(sql) {
    return new FakeD1Statement(this.db, sql);
  }
  async batch(stmts) {
    this.db.exec('BEGIN;');
    try {
      const out = [];
      for (const s of stmts) {
        if (/^\s*(SELECT|.*RETURNING\b)/i.test(s.sql)) {
          out.push(await s.all());
        } else {
          out.push(await s.run());
        }
      }
      this.db.exec('COMMIT;');
      return out;
    } catch (e) {
      this.db.exec('ROLLBACK;');
      throw e;
    }
  }
}

function makeEnv(overrides = {}) {
  const schema = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
  return {
    DB: new FakeD1Database(schema),
    ADMIN_PASSWORD: 'test-admin-password-123',
    SESSION_ENC_KEY: crypto.randomBytes(32).toString('base64'),
    JOB_AUTH_SECRET: crypto.randomBytes(32).toString('base64'),
    GH_DISPATCH_TOKEN: 'gh_mock_token',
    GITHUB_OWNER: 'motionssalt',
    GITHUB_REPO: 'saltvault',
    LOGIN_WORKFLOW_FILE: 'telegram-login.yml',
    MAX_NEW_CHANNELS_PER_DAY: '2',
    DEFAULT_LEASE_TTL_SEC: '60',
    DEFAULT_SAFETY_COOLDOWN_SEC: '60',
    DEFAULT_CLEAN_RELEASE_COOLDOWN_SEC: '0',
    LOGIN_JOB_TIMEOUT_SEC: '300',
    ...overrides,
  };
}

function req(pathAndQuery, { method = 'GET', body, cookie, token, origin } = {}) {
  const headers = new Headers();
  if (body !== undefined) headers.set('content-type', 'application/json');
  if (cookie) headers.set('cookie', cookie);
  if (token) headers.set('authorization', `Bearer ${token}`);
  if (origin) headers.set('origin', origin);
  return new Request(`https://saltvault.test${pathAndQuery}`, {
    method,
    headers,
    body: body !== undefined ? JSON.stringify(body) : undefined,
  });
}

function extractCookie(res) {
  const sc = res.headers.get('set-cookie');
  return sc ? sc.split(';')[0] : null;
}

function computeJobToken(secret, jobId) {
  return crypto.createHmac('sha256', secret).update(jobId).digest('hex');
}

async function loginAdmin(env) {
  const r = await handleRequest(
    req('/api/admin/login', { method: 'POST', body: { password: env.ADMIN_PASSWORD } }),
    env
  );
  assert.equal(r.status, 200);
  const cookie = extractCookie(r);
  assert.ok(cookie);
  return cookie;
}

async function mockConnectSlot(env, cookie, slotId = 'slot-1', sessionStr = '1BJWap1FakeMockSessionStringForTestingOnly1234567890') {
  const origFetch = globalThis.fetch;
  let capturedInputs = null;
  globalThis.fetch = async (url, init) => {
    if (String(url).includes('/dispatches')) {
      capturedInputs = JSON.parse(init.body).inputs;
      return new Response(null, { status: 204 });
    }
    return origFetch(url, init);
  };
  try {
    const startRes = await handleRequest(
      req('/api/connect/start', { method: 'POST', cookie, body: { slot_id: slotId, phone: '+2348012345678' } }),
      env
    );
    assert.equal(startRes.status, 201);
    const startJson = await startRes.json();
    const jobId = startJson.job.id;

    // Verify workflow dispatch input contains ONLY job_id (no phone, code, password, session)
    assert.deepEqual(Object.keys(capturedInputs), ['job_id']);
    assert.equal(capturedInputs.job_id, jobId);

    const jobToken = computeJobToken(env.JOB_AUTH_SECRET, jobId);

    // Reject wrong job token
    const badRes = await handleRequest(
      req(`/api/jobs/login/${jobId}/claim`, { method: 'POST', token: '0'.repeat(64) }),
      env
    );
    assert.equal(badRes.status, 401);

    // Claim phone (wipes phone_enc immediately)
    const claimRes = await handleRequest(
      req(`/api/jobs/login/${jobId}/claim`, { method: 'POST', token: jobToken }),
      env
    );
    assert.equal(claimRes.status, 200);
    const claimJson = await claimRes.json();
    assert.equal(claimJson.phone, '+2348012345678');

    const rowAfterClaim = env.DB.db.prepare('SELECT phone_enc FROM jobs WHERE id = ?').get(jobId);
    assert.equal(rowAfterClaim.phone_enc, null);

    // Job sets awaiting_code
    await handleRequest(
      req(`/api/jobs/login/${jobId}/status`, { method: 'POST', token: jobToken, body: { status: 'awaiting_code' } }),
      env
    );

    // Victor submits code
    const codeRes = await handleRequest(
      req(`/api/connect/jobs/${jobId}/code`, { method: 'POST', cookie, body: { code: '12345' } }),
      env
    );
    assert.equal(codeRes.status, 200);

    // Ensure code is encrypted in DB (never plaintext)
    const rowWithCode = env.DB.db.prepare('SELECT code_enc FROM jobs WHERE id = ?').get(jobId);
    assert.ok(rowWithCode.code_enc.startsWith('v1:'));
    assert.ok(!rowWithCode.code_enc.includes('12345'));

    // Job consumes code -> WIPED immediately
    const inp1 = await (await handleRequest(req(`/api/jobs/login/${jobId}/input`, { token: jobToken }), env)).json();
    assert.equal(inp1.kind, 'code');
    assert.equal(inp1.value, '12345');
    const rowAfterCode = env.DB.db.prepare('SELECT code_enc FROM jobs WHERE id = ?').get(jobId);
    assert.equal(rowAfterCode.code_enc, null);

    // Simulate 2FA prompt
    await handleRequest(
      req(`/api/jobs/login/${jobId}/status`, { method: 'POST', token: jobToken, body: { status: 'awaiting_2fa' } }),
      env
    );
    await handleRequest(
      req(`/api/connect/jobs/${jobId}/2fa`, { method: 'POST', cookie, body: { password: 'my-2fa-secret' } }),
      env
    );
    const rowWith2fa = env.DB.db.prepare('SELECT password_enc FROM jobs WHERE id = ?').get(jobId);
    assert.ok(!rowWith2fa.password_enc.includes('my-2fa-secret'));

    const inp2 = await (await handleRequest(req(`/api/jobs/login/${jobId}/input`, { token: jobToken }), env)).json();
    assert.equal(inp2.kind, '2fa');
    assert.equal(inp2.value, 'my-2fa-secret');
    const rowAfter2fa = env.DB.db.prepare('SELECT password_enc FROM jobs WHERE id = ?').get(jobId);
    assert.equal(rowAfter2fa.password_enc, null);

    // Complete login -> session encrypted in slots table
    const doneRes = await handleRequest(
      req(`/api/jobs/login/${jobId}/complete`, {
        method: 'POST',
        token: jobToken,
        body: {
          session_string: sessionStr,
          tg_user_id: 987654321,
          tg_username: 'motionssalt_vault',
          is_premium: false,
          max_upload_bytes: 2097152000,
        },
      }),
      env
    );
    assert.equal(doneRes.status, 200);

    const slotRow = env.DB.db.prepare('SELECT session_enc, status FROM slots WHERE id = ?').get(slotId);
    assert.equal(slotRow.status, 'connected');
    assert.ok(slotRow.session_enc.startsWith('v1:'));
    assert.ok(!slotRow.session_enc.includes(sessionStr));
  } finally {
    globalThis.fetch = origFetch;
  }
}

test('Q1: health endpoint reports ok and 3 seeded slots', async () => {
  const env = makeEnv();
  const res = await handleRequest(req('/api/health'), env);
  assert.equal(res.status, 200);
  const data = await res.json();
  assert.equal(data.ok, true);
  assert.equal(data.db, 'ok');
  assert.equal(data.slots_configured, 3);
});

test('Q2: admin auth protection, full encrypted login flow with 2FA, logout, and HTML pages', async () => {
  const env = makeEnv();
  // Unauthenticated blocked
  assert.equal((await handleRequest(req('/api/admin/slots'), env)).status, 401);
  assert.equal((await handleRequest(req('/api/connect/start', { method: 'POST', body: {} }), env)).status, 401);
  // Wrong password rejected
  assert.equal((await handleRequest(req('/api/admin/login', { method: 'POST', body: { password: 'wrong' } }), env)).status, 401);
  // Pages render cleanly
  const connectHtml = await (await handleRequest(req('/connect'), env)).text();
  assert.ok(connectHtml.includes('Telegram Connect'));
  const libHtml = await (await handleRequest(req('/library'), env)).text();
  assert.ok(libHtml.includes('SaltVault Library'));

  const cookie = await loginAdmin(env);
  await mockConnectSlot(env, cookie, 'slot-1');

  // Slot list never exposes session_enc or session string
  const slotsJson = await (await handleRequest(req('/api/admin/slots', { cookie }), env)).json();
  assert.equal(slotsJson.slots[0].status, 'connected');
  assert.equal(slotsJson.slots[0].has_session, true);
  assert.equal(slotsJson.slots[0].session_enc, undefined);

  // Logout wipes encrypted session
  const logoutRes = await handleRequest(req('/api/admin/slots/slot-1/logout', { method: 'POST', cookie }), env);
  assert.equal(logoutRes.status, 200);
  const afterLogout = env.DB.db.prepare('SELECT session_enc, status FROM slots WHERE id = ?').get('slot-1');
  assert.equal(afterLogout.session_enc, null);
  assert.equal(afterLogout.status, 'logged_out');
});

test('Q3: exclusive slot lease race, expiry safety cooldown, flood_wait, ensure-space race, and daily cap', async () => {
  const env = makeEnv({ MAX_NEW_CHANNELS_PER_DAY: '2' });
  const cookie = await loginAdmin(env);
  await mockConnectSlot(env, cookie, 'slot-1', '1SessionSlotOneFakeStringForTestingOnly1234567890');

  // Create API key (hashed in DB, shown once)
  const keyRes = await handleRequest(
    req('/api/admin/api-keys', { method: 'POST', cookie, body: { label: 'tool-a' } }),
    env
  );
  assert.equal(keyRes.status, 201);
  const apiKey = (await keyRes.json()).api_key.raw_key;
  const storedKey = env.DB.db.prepare('SELECT key_hash FROM api_keys LIMIT 1').get();
  assert.ok(!storedKey.key_hash.includes(apiKey));

  // Two simultaneous lease attempts on 1 connected slot -> ONLY ONE succeeds!
  const [l1, l2] = await Promise.all([
    handleRequest(req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: { ttl_sec: 60 } }), env),
    handleRequest(req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: { ttl_sec: 60 } }), env),
  ]);
  const statuses = [l1.status, l2.status].sort();
  assert.deepEqual(statuses, [200, 429]);
  const winnerRes = l1.status === 200 ? l1 : l2;
  const lease = (await winnerRes.json()).lease;
  assert.equal(lease.slot_id, 'slot-1');
  assert.ok(lease.session_string.startsWith('1SessionSlotOne'));

  // Heartbeat succeeds for winner, fails for bogus token
  assert.equal(
    (await handleRequest(req('/api/v1/slots/heartbeat', { method: 'POST', token: apiKey, body: { lease_token: lease.lease_token } }), env)).status,
    200
  );
  assert.equal(
    (await handleRequest(req('/api/v1/slots/heartbeat', { method: 'POST', token: apiKey, body: { lease_token: 'bad-token-1234567890' } }), env)).status,
    409
  );

  // Two simultaneous ensure-space calls for same name -> ONLY ONE gets action:'create'
  const [s1, s2] = await Promise.all([
    handleRequest(req('/api/v1/spaces/ensure', { method: 'POST', token: apiKey, body: { name: 'Renders', lease_token: lease.lease_token } }), env),
    handleRequest(req('/api/v1/spaces/ensure', { method: 'POST', token: apiKey, body: { name: 'renders', lease_token: lease.lease_token } }), env),
  ]);
  const s1j = await s1.json();
  const s2j = await s2.json();
  // Note: same leaseId calling twice gets idempotent 'create' for itself; test with a SECOND slot/lease!
  assert.equal(s1j.space.id, s2j.space.id);

  // Connect slot-2 so a different client can race ensure-space
  await mockConnectSlot(env, cookie, 'slot-2', '1SessionSlotTwoFakeStringForTestingOnly1234567890');
  const lease2 = (await (await handleRequest(req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: {} }), env)).json()).lease;
  assert.equal(lease2.slot_id, 'slot-2');

  const [rA, rB] = await Promise.all([
    handleRequest(req('/api/v1/spaces/ensure', { method: 'POST', token: apiKey, body: { name: 'Assets', lease_token: lease.lease_token } }), env),
    handleRequest(req('/api/v1/spaces/ensure', { method: 'POST', token: apiKey, body: { name: 'Assets', lease_token: lease2.lease_token } }), env),
  ]);
  const actions = [(await rA.json()).action, (await rB.json()).action].sort();
  assert.deepEqual(actions, ['create', 'wait']);

  // Register Renders channel
  const regRes = await handleRequest(
    req('/api/v1/spaces/register', {
      method: 'POST',
      token: apiKey,
      body: { space_id: s1j.space.id, lease_token: lease.lease_token, tg_channel_id: '2145678901', tg_title: 'SV Renders' },
    }),
    env
  );
  assert.equal(regRes.status, 200);

  // Daily cap is 2 (Renders + Assets consumed both) -> 3rd new space gets 429 DAILY_CHANNEL_CAP_REACHED!
  const capRes = await handleRequest(
    req('/api/v1/spaces/ensure', { method: 'POST', token: apiKey, body: { name: 'Overflow', lease_token: lease.lease_token } }),
    env
  );
  assert.equal(capRes.status, 429);
  assert.equal((await capRes.json()).error.code, 'DAILY_CHANNEL_CAP_REACHED');

  // Attach existing channel bypasses daily cap
  const attachRes = await handleRequest(
    req('/api/v1/spaces/attach', {
      method: 'POST',
      token: apiKey,
      body: { name: 'Archive', tg_channel_id: '-1003334445556', tg_kind: 'channel' },
    }),
    env
  );
  assert.equal(attachRes.status, 201);
  assert.equal((await attachRes.json()).space.tg_channel_id, '3334445556');

  // Force-expire slot-1 lease (simulate crashed client) -> must NOT be immediately reusable (safety cooldown 60s)
  const past = Math.floor(Date.now() / 1000) - 10;
  env.DB.db.prepare('UPDATE slots SET lease_expires_at = ? WHERE id = ?').run(past, 'slot-1');
  const blockedLease = await handleRequest(
    req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: { preferred_slot_id: 'slot-1' } }),
    env
  );
  assert.equal(blockedLease.status, 429);

  // Expired lease heartbeat returns 409 LEASE_LOST
  const lostHb = await handleRequest(
    req('/api/v1/slots/heartbeat', { method: 'POST', token: apiKey, body: { lease_token: lease.lease_token } }),
    env
  );
  assert.equal(lostHb.status, 409);

  // Move expiry past safety cooldown (60s) -> slot-1 becomes leasable again!
  env.DB.db.prepare('UPDATE slots SET lease_expires_at = ? WHERE id = ?').run(past - 120, 'slot-1');
  const recovered = await handleRequest(
    req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: { preferred_slot_id: 'slot-1' } }),
    env
  );
  assert.equal(recovered.status, 200);
  const recLease = (await recovered.json()).lease;

  // Report flood_wait & release -> slot cannot be leased while flood_wait active
  await handleRequest(
    req('/api/v1/slots/release', { method: 'POST', token: apiKey, body: { lease_token: recLease.lease_token, flood_wait_sec: 120 } }),
    env
  );
  const fwBlocked = await handleRequest(
    req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: { preferred_slot_id: 'slot-1' } }),
    env
  );
  assert.equal(fwBlocked.status, 429);
  assert.equal((await fwBlocked.json()).error.code, 'FLOOD_WAIT');
});

test('Q4: file init, hidden while uploading, part resume, complete, search, t.me/c link, quota, revoke, and delete', async () => {
  const env = makeEnv();
  const cookie = await loginAdmin(env);
  await mockConnectSlot(env, cookie, 'slot-1', '1SessionSlotOneFakeStringForTestingOnly1234567890');

  const kRes = await handleRequest(
    req('/api/admin/api-keys', {
      method: 'POST',
      cookie,
      body: { label: 'editor', allowed_spaces: ['renders'], quota_bytes: 5000 },
    }),
    env
  );
  const kJson = await kRes.json();
  const apiKey = kJson.api_key.raw_key;
  const keyId = kJson.api_key.id;

  const lease = (await (await handleRequest(req('/api/v1/slots/lease', { method: 'POST', token: apiKey, body: {} }), env)).json()).lease;
  await handleRequest(
    req('/api/admin/spaces/attach', { method: 'POST', cookie, body: { name: 'renders', tg_channel_id: '2223334445' } }),
    env
  );
  await handleRequest(
    req('/api/admin/spaces/attach', { method: 'POST', cookie, body: { name: 'secret-space', tg_channel_id: '9998887776' } }),
    env
  );

  // Space restriction enforced
  const forbid = await handleRequest(
    req('/api/v1/files/init', {
      method: 'POST',
      token: apiKey,
      body: { space: 'secret-space', name: 'x.bin', total_size: 100, sha256: 'a'.repeat(64), lease_token: lease.lease_token },
    }),
    env
  );
  assert.equal(forbid.status, 403);

  // Quota enforced
  const overQuota = await handleRequest(
    req('/api/v1/files/init', {
      method: 'POST',
      token: apiKey,
      body: { space: 'renders', name: 'huge.bin', total_size: 9000, sha256: 'b'.repeat(64), lease_token: lease.lease_token },
    }),
    env
  );
  assert.equal(overQuota.status, 403);

  // Multi-part init (2 parts of 500 bytes each = 1000 bytes)
  const sha = 'c'.repeat(64);
  const init1 = await (await handleRequest(
    req('/api/v1/files/init', {
      method: 'POST',
      token: apiKey,
      body: {
        space: 'renders',
        name: 'demo-cut.mp4',
        tags: ['final', 'reel'],
        total_size: 1000,
        sha256: sha,
        part_count: 2,
        max_part_bytes: 500,
        lease_token: lease.lease_token,
      },
    }),
    env
  )).json();
  const fileId = init1.file.id;

  // Upload part 0
  await handleRequest(
    req(`/api/v1/files/${fileId}/parts`, {
      method: 'POST',
      token: apiKey,
      body: { lease_token: lease.lease_token, part_index: 0, byte_offset: 0, byte_size: 500, sha256: 'd'.repeat(64), tg_message_id: 101 },
    }),
    env
  );

  // File MUST NOT appear in list/search while incomplete
  const listMid = await (await handleRequest(req('/api/v1/files?space=renders', { token: apiKey }), env)).json();
  assert.equal(listMid.files.length, 0);

  // Cannot complete before all parts arrive
  const earlyDone = await handleRequest(
    req(`/api/v1/files/${fileId}/complete`, { method: 'POST', token: apiKey, body: { lease_token: lease.lease_token } }),
    env
  );
  assert.equal(earlyDone.status, 409);

  // Re-calling init resumes and returns part 0 already uploaded!
  const initResume = await (await handleRequest(
    req('/api/v1/files/init', {
      method: 'POST',
      token: apiKey,
      body: { space: 'renders', name: 'demo-cut.mp4', total_size: 1000, sha256: sha, part_count: 2, lease_token: lease.lease_token },
    }),
    env
  )).json();
  assert.equal(initResume.resumed, true);
  assert.equal(initResume.file.id, fileId);
  assert.equal(initResume.uploaded_parts.length, 1);

  // Upload part 1 and complete
  await handleRequest(
    req(`/api/v1/files/${fileId}/parts`, {
      method: 'POST',
      token: apiKey,
      body: { lease_token: lease.lease_token, part_index: 1, byte_offset: 500, byte_size: 500, sha256: 'e'.repeat(64), tg_message_id: 102 },
    }),
    env
  );
  const done = await (await handleRequest(
    req(`/api/v1/files/${fileId}/complete`, { method: 'POST', token: apiKey, body: { lease_token: lease.lease_token } }),
    env
  )).json();
  assert.equal(done.ok, true);
  assert.equal(done.file.status, 'ready');
  assert.equal(done.file.telegram_url, 'https://t.me/c/2223334445/101');

  // Now searchable by tag and query
  const searchRes = await (await handleRequest(req('/api/v1/files/search?q=demo&tag=reel', { token: apiKey }), env)).json();
  assert.equal(searchRes.files.length, 1);
  assert.equal(searchRes.files[0].id, fileId);

  // Admin requests delete -> appears in pending-deletes -> client confirms delete
  const delReq = await handleRequest(req(`/api/admin/files/${fileId}`, { method: 'DELETE', cookie }), env);
  assert.equal(delReq.status, 200);
  const pending = await (await handleRequest(req('/api/v1/files/pending-deletes', { token: apiKey }), env)).json();
  assert.equal(pending.pending_deletes.length, 1);
  assert.equal(pending.pending_deletes[0].parts.length, 2);

  const confirm = await handleRequest(
    req(`/api/v1/files/${fileId}/confirm-delete`, { method: 'POST', token: apiKey, body: { lease_token: lease.lease_token } }),
    env
  );
  assert.equal(confirm.status, 200);
  const afterDel = await (await handleRequest(req('/api/v1/files?space=renders', { token: apiKey }), env)).json();
  assert.equal(afterDel.files.length, 0);

  // Revoke API key -> immediately blocked
  await handleRequest(req(`/api/admin/api-keys/${keyId}`, { method: 'DELETE', cookie }), env);
  const revokedRes = await handleRequest(req('/api/v1/files?space=renders', { token: apiKey }), env);
  assert.equal(revokedRes.status, 401);
});
