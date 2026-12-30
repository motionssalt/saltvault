/**
 * Q6 headless browser verification for SaltVault /connect and /library pages.
 * Serves the real bundled Cloudflare Worker backed by in-memory SQLite (node:sqlite)
 * with realistic seeded data, then captures mobile (390x844) and desktop (1280x800)
 * screenshots into reports/screenshots/.
 */
import http from 'node:http';
import fs from 'node:fs';
import path from 'node:path';
import crypto from 'node:crypto';
import assert from 'node:assert/strict';
import { execFileSync } from 'node:child_process';
import { DatabaseSync } from 'node:sqlite';
import { fileURLToPath } from 'node:url';
import { chromium } from 'playwright';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, '..');
const WORKER_DIR = path.join(ROOT, 'worker');
const SHOT_DIR = path.join(ROOT, 'reports', 'screenshots');
fs.mkdirSync(SHOT_DIR, { recursive: true });

const BUNDLE_OUT = path.join('/tmp', 'saltvault_browser_worker.mjs');
execFileSync('npx', [
  'esbuild',
  path.join(WORKER_DIR, 'src', 'index.ts'),
  '--bundle',
  '--format=esm',
  '--platform=neutral',
  '--target=es2022',
  `--outfile=${BUNDLE_OUT}`,
], { cwd: WORKER_DIR });

const { handleRequest } = await import(`file://${BUNDLE_OUT}`);

class FakeStmt {
  constructor(db, sql, params = []) { this.db = db; this.sql = sql; this.params = params; }
  bind(...params) { return new FakeStmt(this.db, this.sql, params); }
  async first(col) {
    const row = this.db.prepare(this.sql).get(...this.params);
    if (!row) return null;
    return col ? row[col] : { ...row };
  }
  async all() { return { ok: true, results: this.db.prepare(this.sql).all(...this.params).map((r) => ({ ...r })) }; }
  async run() {
    const info = this.db.prepare(this.sql).run(...this.params);
    return { ok: true, meta: { changes: Number(info.changes ?? 0) } };
  }
}

class FakeD1 {
  constructor(schemaSql) {
    this.db = new DatabaseSync(':memory:');
    this.db.exec('PRAGMA foreign_keys = ON;');
    this.db.exec(schemaSql);
  }
  prepare(sql) { return new FakeStmt(this.db, sql); }
  async batch(stmts) {
    this.db.exec('BEGIN;');
    try {
      const out = [];
      for (const s of stmts) out.push(/^\s*(SELECT|.*RETURNING\b)/i.test(s.sql) ? await s.all() : await s.run());
      this.db.exec('COMMIT;');
      return out;
    } catch (e) { this.db.exec('ROLLBACK;'); throw e; }
  }
}

const schema = fs.readFileSync(path.join(WORKER_DIR, 'schema.sql'), 'utf8');
const env = {
  DB: new FakeD1(schema),
  ADMIN_PASSWORD: 'browser-test-password',
  SESSION_ENC_KEY: crypto.randomBytes(32).toString('base64'),
  JOB_AUTH_SECRET: crypto.randomBytes(32).toString('base64'),
  GH_DISPATCH_TOKEN: 'mock',
  GITHUB_OWNER: 'motionssalt',
  GITHUB_REPO: 'saltvault',
  LOGIN_WORKFLOW_FILE: 'telegram-login.yml',
  MAX_NEW_CHANNELS_PER_DAY: '5',
  DEFAULT_LEASE_TTL_SEC: '120',
  DEFAULT_SAFETY_COOLDOWN_SEC: '60',
  DEFAULT_CLEAN_RELEASE_COOLDOWN_SEC: '5',
  LOGIN_JOB_TIMEOUT_SEC: '300',
};

// Seed realistic spaces, files, connected slot, and API key for screenshots
const now = Math.floor(Date.now() / 1000);
env.DB.db.prepare(`
  UPDATE slots SET status='connected', session_enc='v1:mock:mock', tg_user_id='55512345',
    tg_username='motionssalt_vault', tg_phone_masked='+234***7890', is_premium=0,
    max_upload_bytes=2097152000, last_login_at=? WHERE id='slot-1'
`).run(now - 3600);
env.DB.db.prepare(`
  INSERT INTO spaces (id, slug, name, status, tg_channel_id, tg_title, tg_kind, created_at, updated_at)
  VALUES ('spc-renders', 'renders', 'Renders', 'ready', '2145678901', 'SaltVault: Renders', 'channel', ?, ?),
         ('spc-assets', 'assets', 'Assets', 'ready', '2145678902', 'SaltVault: Assets', 'channel', ?, ?)
`).run(now - 7200, now - 7200, now - 5400, now - 5400);
env.DB.db.prepare(`
  INSERT INTO files (id, space_id, name, caption, total_size, sha256, part_count, max_part_bytes, tags_json, status, tg_channel_id, first_tg_message_id, created_at, updated_at)
  VALUES ('file-1', 'spc-renders', 'episode-04-final-4k.mp4', 'Episode 4 final cut', 1124073472, '${'a1b2c3d4'.repeat(8)}', 1, 2097152000, '["final","4k","video"]', 'ready', '2145678901', 42, ?, ?),
         ('file-2', 'spc-assets', 'motionssalt-lut-pack-v2.zip', 'LUT pack v2', 314572800, '${'f0e1d2c3'.repeat(8)}', 1, 2097152000, '["lut","assets"]', 'ready', '2145678902', 17, ?, ?),
         ('file-3', 'spc-renders', 'raw-broll-bundle.tar', 'B-roll archive', 2684354560, '${'99887766'.repeat(8)}', 2, 2097152000, '["raw","archive"]', 'delete_requested', '2145678901', 43, ?, ?)
`).run(now - 1800, now - 1800, now - 1200, now - 1200, now - 600, now - 600);
env.DB.db.prepare(`
  INSERT INTO api_keys (id, label, key_prefix, key_hash, allowed_spaces_json, quota_bytes, created_at)
  VALUES ('key-1', 'video-editor-gha', 'sv_a1b2c3d4', '${'0'.repeat(64)}', '["renders"]', 21474836480, ?)
`).run(now - 4000);

const server = http.createServer(async (req, res) => {
  const chunks = [];
  for await (const c of req) chunks.push(c);
  const body = chunks.length > 0 ? Buffer.concat(chunks) : undefined;
  const fullUrl = `http://127.0.0.1:${server.address().port}${req.url}`;
  const webReq = new Request(fullUrl, {
    method: req.method,
    headers: req.headers,
    body: ['GET', 'HEAD'].includes(req.method) ? undefined : body,
  });
  const webRes = await handleRequest(webReq, env);
  res.statusCode = webRes.status;
  for (const [k, v] of webRes.headers.entries()) res.setHeader(k, v);
  const buf = Buffer.from(await webRes.arrayBuffer());
  res.end(buf);
});

await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
const baseUrl = `http://127.0.0.1:${server.address().port}`;
const browser = await chromium.launch();

try {
  // Mobile viewport (390x844)
  const mCtx = await browser.newContext({ viewport: { width: 390, height: 844 } });
  const mPage = await mCtx.newPage();
  const consoleErrors = [];
  mPage.on('pageerror', (e) => consoleErrors.push(e.message));

  await mPage.goto(`${baseUrl}/library`);
  await mPage.waitForSelector('#auth-gate:not(.hidden)');
  await mPage.screenshot({ path: path.join(SHOT_DIR, 'library-login-mobile.png'), fullPage: true });

  await mPage.fill('#admin-pw', 'browser-test-password');
  await mPage.click('#auth-form button[type="submit"]');
  await mPage.waitForSelector('#app-main:not(.hidden)');
  await mPage.waitForSelector('#files-list .card');
  const tgLinks = await mPage.$$eval('#files-list a[href^="https://t.me/c/"]', (els) => els.map((e) => e.getAttribute('href')));
  assert.deepEqual(tgLinks, ['https://t.me/c/2145678902/17', 'https://t.me/c/2145678901/42']);
  await mPage.screenshot({ path: path.join(SHOT_DIR, 'library-files-mobile.png'), fullPage: true });

  await mPage.click('.tab[data-tab="spaces"]');
  await mPage.waitForSelector('#spaces-list .card');
  await mPage.screenshot({ path: path.join(SHOT_DIR, 'library-spaces-mobile.png'), fullPage: true });

  await mPage.click('.tab[data-tab="keys"]');
  await mPage.waitForSelector('#keys-list .card');
  await mPage.screenshot({ path: path.join(SHOT_DIR, 'library-keys-mobile.png'), fullPage: true });

  await mPage.click('.tab[data-tab="slots"]');
  await mPage.waitForSelector('#lib-slots-list .card');
  await mPage.screenshot({ path: path.join(SHOT_DIR, 'library-slots-mobile.png'), fullPage: true });

  await mPage.goto(`${baseUrl}/connect`);
  await mPage.waitForSelector('#slots-container .card');
  await mPage.screenshot({ path: path.join(SHOT_DIR, 'connect-mobile.png'), fullPage: true });

  assert.equal(consoleErrors.length, 0, `Browser errors: ${consoleErrors.join('; ')}`);

  // Desktop viewport (1280x800)
  const dCtx = await browser.newContext({ viewport: { width: 1280, height: 800 } });
  const dPage = await dCtx.newPage();
  await dPage.goto(`${baseUrl}/library`);
  await dPage.fill('#admin-pw', 'browser-test-password');
  await dPage.click('#auth-form button[type="submit"]');
  await dPage.waitForSelector('#files-list .card');
  await dPage.screenshot({ path: path.join(SHOT_DIR, 'library-files-desktop.png'), fullPage: true });

  await dPage.goto(`${baseUrl}/connect`);
  await dPage.waitForSelector('#slots-container .card');
  await dPage.screenshot({ path: path.join(SHOT_DIR, 'connect-desktop.png'), fullPage: true });

  console.log('Browser tests passed! Screenshots saved to reports/screenshots/');
} finally {
  await browser.close();
  server.close();
}
