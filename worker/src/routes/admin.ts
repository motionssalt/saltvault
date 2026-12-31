import type { Env, SlotRow } from '../types';
import {
  ADMIN_COOKIE_NAME,
  ADMIN_SESSION_TTL_SEC,
  checkRateLimit,
  extractAdminToken,
  isAdminAuthenticated,
  verifyAdminPassword,
} from '../auth';
import { decryptSecret, encryptSecret, nowSec, randomId, randomToken, sha256Hex, slugifySpace, todayUtc } from '../crypto';
import { errorResp, json, readJson } from '../http';

export function sanitizeSlot(s: SlotRow, now = nowSec()) {
  const leaseActive = Boolean(s.lease_token_hash && (s.lease_expires_at ?? 0) > now);
  const expiredSafetyUntil =
    s.lease_token_hash && (s.lease_expires_at ?? 0) <= now
      ? (s.lease_expires_at ?? 0) + (s.safety_cooldown_sec || 60)
      : 0;
  const effectiveCooldownUntil = Math.max(s.cooldown_until || 0, expiredSafetyUntil);
  const inCooldown = effectiveCooldownUntil > now;
  const inFloodWait = (s.flood_wait_until || 0) > now;

  let leaseState: 'free' | 'leased' | 'cooldown' | 'flood_wait' | 'unavailable' = 'unavailable';
  if (s.status === 'connected') {
    if (inFloodWait) leaseState = 'flood_wait';
    else if (leaseActive) leaseState = 'leased';
    else if (inCooldown) leaseState = 'cooldown';
    else leaseState = 'free';
  }

  return {
    id: s.id,
    label: s.label,
    status: s.status,
    has_session: Boolean(s.session_enc),
    tg_user_id: s.tg_user_id,
    tg_username: s.tg_username,
    tg_phone_masked: s.tg_phone_masked,
    is_premium: Boolean(s.is_premium),
    max_upload_bytes: s.max_upload_bytes,
    last_error: s.last_error,
    last_login_at: s.last_login_at,
    lease_state: leaseState,
    lease_id: leaseActive ? s.lease_id : null,
    lease_holder_label: leaseActive ? s.lease_holder_label : null,
    lease_expires_at: leaseActive ? s.lease_expires_at : null,
    cooldown_until: inCooldown ? effectiveCooldownUntil : null,
    flood_wait_until: inFloodWait ? s.flood_wait_until : null,
    flood_wait_reason: inFloodWait ? s.flood_wait_reason : null,
    safety_cooldown_sec: s.safety_cooldown_sec,
    last_released_at: s.last_released_at,
    updated_at: s.updated_at,
  };
}

export async function handleAdminRoutes(
  req: Request,
  env: Env,
  path: string,
  method: string
): Promise<Response | null> {
  // POST /api/admin/login
  if (path === '/api/admin/login' && method === 'POST') {
    const ip = req.headers.get('cf-connecting-ip') || 'unknown';
    const rl = await checkRateLimit(env, `admin_login:${ip}`, 10, 300);
    if (!rl.allowed) {
      return errorResp('RATE_LIMITED', 'Too many login attempts. Please wait and try again.', 429, {
        retry_after_sec: rl.retryAfterSec,
      });
    }
    const body = await readJson<{ password?: string }>(req);
    const password = String(body?.password ?? '');
    const valid = await verifyAdminPassword(password, env);
    if (!valid) {
      return errorResp('INVALID_PASSWORD', 'Incorrect admin password.', 401);
    }

    const token = randomToken(32);
    const tokenHash = await sha256Hex(token);
    const now = nowSec();
    const expiresAt = now + ADMIN_SESSION_TTL_SEC;

    await env.DB.prepare(
      'INSERT INTO admin_sessions (token_hash, created_at, expires_at) VALUES (?, ?, ?)'
    )
      .bind(tokenHash, now, expiresAt)
      .run();

    // Opportunistic cleanup of expired sessions
    await env.DB.prepare('DELETE FROM admin_sessions WHERE expires_at <= ?').bind(now).run();

    const isHttps = new URL(req.url).protocol === 'https:';
    const cookieParts = [
      `${ADMIN_COOKIE_NAME}=${encodeURIComponent(token)}`,
      'HttpOnly',
      'SameSite=Strict',
      'Path=/',
      `Max-Age=${ADMIN_SESSION_TTL_SEC}`,
    ];
    if (isHttps) cookieParts.push('Secure');

    return json(
      { ok: true, token, expires_at: expiresAt },
      200,
      { 'set-cookie': cookieParts.join('; ') }
    );
  }

  // POST /api/admin/logout
  if (path === '/api/admin/logout' && method === 'POST') {
    const token = extractAdminToken(req);
    if (token) {
      const tokenHash = await sha256Hex(token);
      await env.DB.prepare('DELETE FROM admin_sessions WHERE token_hash = ?').bind(tokenHash).run();
    }
    const isHttps = new URL(req.url).protocol === 'https:';
    const clearCookie = [
      `${ADMIN_COOKIE_NAME}=`,
      'HttpOnly',
      'SameSite=Strict',
      'Path=/',
      'Max-Age=0',
      ...(isHttps ? ['Secure'] : []),
    ].join('; ');
    return json({ ok: true }, 200, { 'set-cookie': clearCookie });
  }

  // GET /api/admin/me
  if (path === '/api/admin/me' && method === 'GET') {
    const authed = await isAdminAuthenticated(req, env);
    return json({ ok: true, authenticated: authed });
  }

  // Everything else under /api/admin/* requires admin auth
  if (!path.startsWith('/api/admin/')) return null;
  if (!(await isAdminAuthenticated(req, env))) {
    return errorResp('UNAUTHORIZED', 'Admin authentication required.', 401);
  }

  // GET /api/admin/telegram-config (admin-auth only — keeps api_id/api_hash out of Android APK)
  if (path === '/api/admin/telegram-config' && method === 'GET') {
    const apiId = Number(env.TELEGRAM_API_ID || 0);
    const apiHash = String(env.TELEGRAM_API_HASH || '');
    return json({
      ok: true,
      configured: Boolean(apiId > 0 && apiHash),
      telegram_api_id: apiId > 0 ? apiId : null,
      telegram_api_hash: apiHash || null,
    });
  }

  // GET /api/admin/slots
  if (path === '/api/admin/slots' && method === 'GET') {
    const rows = await env.DB.prepare('SELECT * FROM slots ORDER BY id ASC').all<SlotRow>();
    const now = nowSec();
    return json({ ok: true, slots: (rows.results || []).map((r) => sanitizeSlot(r, now)) });
  }

  // POST /api/admin/slots (add a new slot beyond default 3)
  if (path === '/api/admin/slots' && method === 'POST') {
    const body = await readJson<{ label?: string; id?: string; safety_cooldown_sec?: number }>(req);
    const countRow = await env.DB.prepare('SELECT COUNT(*) as c FROM slots').first<{ c: number }>();
    const nextNum = Number(countRow?.c ?? 0) + 1;
    const id = body?.id ? slugifySpace(body.id) : `slot-${nextNum}`;
    if (!id) return errorResp('INVALID_SLOT_ID', 'Slot id must be alphanumeric.', 400);
    const label = (body?.label || `Slot ${nextNum}`).trim().slice(0, 64);
    const safety = Math.max(15, Math.min(600, Number(body?.safety_cooldown_sec ?? env.DEFAULT_SAFETY_COOLDOWN_SEC ?? 60)));
    const now = nowSec();

    await env.DB.prepare(
      'INSERT OR IGNORE INTO slots (id, label, status, safety_cooldown_sec, updated_at) VALUES (?, ?, ?, ?, ?)'
    )
      .bind(id, label, 'empty', safety, now)
      .run();

    const slot = await env.DB.prepare('SELECT * FROM slots WHERE id = ?').bind(id).first<SlotRow>();
    if (!slot) return errorResp('SLOT_CREATE_FAILED', 'Could not create slot.', 500);
    return json({ ok: true, slot: sanitizeSlot(slot, now) }, 201);
  }

  // POST /api/admin/slots/:id/logout
  const slotLogoutMatch = path.match(/^\/api\/admin\/slots\/([a-z0-9-]+)\/logout$/);
  if (slotLogoutMatch && method === 'POST') {
    const slotId = slotLogoutMatch[1];
    const now = nowSec();
    const res = await env.DB.prepare(
      `UPDATE slots SET
         status = 'logged_out',
         session_enc = NULL,
         tg_user_id = NULL,
         tg_username = NULL,
         tg_phone_masked = NULL,
         lease_token_hash = NULL,
         lease_id = NULL,
         lease_holder_key_id = NULL,
         lease_holder_label = NULL,
         leased_at = NULL,
         lease_expires_at = NULL,
         cooldown_until = ?,
         last_error = NULL,
         updated_at = ?
       WHERE id = ? RETURNING *`
    )
      .bind(now + 60, now, slotId)
      .first<SlotRow>();
    if (!res) return errorResp('NOT_FOUND', 'Slot not found.', 404);
    // Cancel any active login jobs on this slot and wipe ephemeral secrets
    await env.DB.prepare(
      `UPDATE jobs SET
         status = 'cancelled',
         phone_enc = NULL,
         code_enc = NULL,
         password_enc = NULL,
         updated_at = ?
       WHERE kind = 'login' AND slot_id = ? AND status IN ('queued','starting','requesting_code','awaiting_code','verifying_code','awaiting_2fa','verifying_2fa')`
    )
      .bind(now, slotId)
      .run();
    return json({ ok: true, slot: sanitizeSlot(res, now) });
  }

  // POST /api/admin/slots/:id/force-release
  const slotForceMatch = path.match(/^\/api\/admin\/slots\/([a-z0-9-]+)\/force-release$/);
  if (slotForceMatch && method === 'POST') {
    const slotId = slotForceMatch[1];
    const now = nowSec();
    const slot = await env.DB.prepare('SELECT * FROM slots WHERE id = ?').bind(slotId).first<SlotRow>();
    if (!slot) return errorResp('NOT_FOUND', 'Slot not found.', 404);
    const cooldownUntil = now + (slot.safety_cooldown_sec || 60);
    const updated = await env.DB.prepare(
      `UPDATE slots SET
         lease_token_hash = NULL,
         lease_id = NULL,
         lease_holder_key_id = NULL,
         lease_holder_label = NULL,
         leased_at = NULL,
         lease_expires_at = NULL,
         last_released_at = ?,
         cooldown_until = ?,
         updated_at = ?
       WHERE id = ? RETURNING *`
    )
      .bind(now, cooldownUntil, now, slotId)
      .first<SlotRow>();
    return json({ ok: true, slot: updated ? sanitizeSlot(updated, now) : null });
  }

  // GET /api/admin/api-keys
  if (path === '/api/admin/api-keys' && method === 'GET') {
    const rows = await env.DB.prepare(
      `SELECT id, label, key_prefix, allowed_spaces_json, quota_bytes, created_at, last_used_at, revoked_at,
              (key_enc IS NOT NULL AND key_enc != '') as has_secret
       FROM api_keys ORDER BY created_at DESC`
    ).all();
    return json({
      ok: true,
      api_keys: (rows.results || []).map((k: Record<string, unknown>) => ({
        id: k.id,
        label: k.label,
        key_prefix: k.key_prefix,
        allowed_spaces_json: k.allowed_spaces_json,
        allowed_spaces: k.allowed_spaces_json ? JSON.parse(String(k.allowed_spaces_json)) : null,
        quota_bytes: k.quota_bytes,
        created_at: k.created_at,
        last_used_at: k.last_used_at,
        revoked_at: k.revoked_at,
        has_secret: Boolean(k.has_secret),
      })),
    });
  }

  // POST /api/admin/api-keys
  if (path === '/api/admin/api-keys' && method === 'POST') {
    const body = await readJson<{
      label?: string;
      allowed_spaces?: string[] | null;
      quota_bytes?: number | null;
    }>(req);
    const label = (body?.label || '').trim().slice(0, 80);
    if (!label) return errorResp('INVALID_LABEL', 'API key label is required.', 400);

    const rawSuffix = randomToken(24);
    const keyPrefix = `sv_${rawSuffix.slice(0, 8)}`;
    const rawKey = `sv_${rawSuffix}`;
    const keyHash = await sha256Hex(rawKey);
    const keyEnc = await encryptSecret(rawKey, env.SESSION_ENC_KEY);
    const id = randomId('key');
    const now = nowSec();

    let allowedJson: string | null = null;
    if (Array.isArray(body?.allowed_spaces) && body.allowed_spaces.length > 0) {
      const cleaned = [...new Set(body.allowed_spaces.map((s) => slugifySpace(String(s))).filter(Boolean))];
      if (cleaned.length > 0) allowedJson = JSON.stringify(cleaned);
    }
    if (!allowedJson) {
      const autoSlug = slugifySpace(label);
      if (autoSlug) allowedJson = JSON.stringify([autoSlug]);
    }
    const quotaBytes =
      body?.quota_bytes !== null && body?.quota_bytes !== undefined && Number(body.quota_bytes) > 0
        ? Math.floor(Number(body.quota_bytes))
        : null;

    await env.DB.prepare(
      'INSERT INTO api_keys (id, label, key_prefix, key_hash, key_enc, allowed_spaces_json, quota_bytes, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)'
    )
      .bind(id, label, keyPrefix, keyHash, keyEnc, allowedJson, quotaBytes, now)
      .run();

    return json(
      {
        ok: true,
        api_key: {
          id,
          label,
          key_prefix: keyPrefix,
          raw_key: rawKey,
          has_secret: true,
          allowed_spaces: allowedJson ? JSON.parse(allowedJson) : null,
          quota_bytes: quotaBytes,
          created_at: now,
        },
        note: 'API key saved encrypted in D1 so you can view or copy it anytime in the SaltVault app.',
      },
      201
    );
  }

  // POST /api/admin/api-keys/:id/reveal
  const keyRevealMatch = path.match(/^\/api\/admin\/api-keys\/([a-zA-Z0-9_-]+)\/reveal$/);
  if (keyRevealMatch && method === 'POST') {
    const id = keyRevealMatch[1];
    const row = await env.DB.prepare(
      'SELECT id, label, key_prefix, key_enc, allowed_spaces_json, revoked_at FROM api_keys WHERE id = ?'
    )
      .bind(id)
      .first<{
        id: string;
        label: string;
        key_prefix: string;
        key_enc: string | null;
        allowed_spaces_json: string | null;
        revoked_at: number | null;
      }>();
    if (!row) return errorResp('NOT_FOUND', 'API key not found.', 404);
    if (!row.key_enc) {
      return errorResp(
        'KEY_SECRET_UNAVAILABLE',
        'This key was created before key viewing was added. Tap Rotate to create a new key you can view anytime.',
        404
      );
    }
    const rawKey = await decryptSecret(row.key_enc, env.SESSION_ENC_KEY);
    return json({
      ok: true,
      id: row.id,
      label: row.label,
      key_prefix: row.key_prefix,
      raw_key: rawKey,
      allowed_spaces: row.allowed_spaces_json ? JSON.parse(row.allowed_spaces_json) : null,
      revoked_at: row.revoked_at,
    });
  }

  // POST /api/admin/api-keys/:id/revoke
  const keyRevokePostMatch = path.match(/^\/api\/admin\/api-keys\/([a-zA-Z0-9_-]+)\/revoke$/);
  if (keyRevokePostMatch && method === 'POST') {
    const id = keyRevokePostMatch[1];
    const now = nowSec();
    const res = await env.DB.prepare(
      'UPDATE api_keys SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ? RETURNING id, revoked_at'
    )
      .bind(now, id)
      .first<{ id: string; revoked_at: number }>();
    if (!res) return errorResp('NOT_FOUND', 'API key not found.', 404);
    return json({ ok: true, id: res.id, revoked_at: res.revoked_at });
  }

  // POST /api/admin/api-keys/:id/rotate (revoke old key & create brand-new active key with same tool channel)
  const keyRotateMatch = path.match(/^\/api\/admin\/api-keys\/([a-zA-Z0-9_-]+)\/rotate$/);
  if (keyRotateMatch && method === 'POST') {
    const oldId = keyRotateMatch[1];
    const existing = await env.DB.prepare(
      'SELECT id, label, allowed_spaces_json, quota_bytes FROM api_keys WHERE id = ?'
    )
      .bind(oldId)
      .first<{
        id: string;
        label: string;
        allowed_spaces_json: string | null;
        quota_bytes: number | null;
      }>();
    if (!existing) return errorResp('NOT_FOUND', 'API key not found.', 404);

    const rawSuffix = randomToken(24);
    const keyPrefix = `sv_${rawSuffix.slice(0, 8)}`;
    const rawKey = `sv_${rawSuffix}`;
    const keyHash = await sha256Hex(rawKey);
    const keyEnc = await encryptSecret(rawKey, env.SESSION_ENC_KEY);
    const newId = randomId('key');
    const now = nowSec();

    await env.DB.prepare(
      'UPDATE api_keys SET revoked_at = COALESCE(revoked_at, ?) WHERE id = ?'
    )
      .bind(now, oldId)
      .run();

    await env.DB.prepare(
      'INSERT INTO api_keys (id, label, key_prefix, key_hash, key_enc, allowed_spaces_json, quota_bytes, created_at) VALUES (?, ?, ?, ?, ?, ?, ?, ?)'
    )
      .bind(
        newId,
        existing.label,
        keyPrefix,
        keyHash,
        keyEnc,
        existing.allowed_spaces_json,
        existing.quota_bytes,
        now
      )
      .run();

    return json(
      {
        ok: true,
        rotated_from_id: oldId,
        api_key: {
          id: newId,
          label: existing.label,
          key_prefix: keyPrefix,
          raw_key: rawKey,
          has_secret: true,
          allowed_spaces: existing.allowed_spaces_json ? JSON.parse(existing.allowed_spaces_json) : null,
          quota_bytes: existing.quota_bytes,
          created_at: now,
        },
        note: 'Old key revoked and replaced with a new key for the same channel.',
      },
      201
    );
  }

  // DELETE /api/admin/api-keys/:id (permanently delete key row)
  const keyDeleteMatch = path.match(/^\/api\/admin\/api-keys\/([a-zA-Z0-9_-]+)$/);
  if (keyDeleteMatch && method === 'DELETE') {
    const id = keyDeleteMatch[1];
    const res = await env.DB.prepare('DELETE FROM api_keys WHERE id = ? RETURNING id')
      .bind(id)
      .first();
    if (!res) return errorResp('NOT_FOUND', 'API key not found.', 404);
    return json({ ok: true, id, deleted: true });
  }

  // GET /api/admin/overview
  if (path === '/api/admin/overview' && method === 'GET') {
    const now = nowSec();
    const day = todayUtc();
    const [slotsRes, capRow, maxCap, countsRow] = await Promise.all([
      env.DB.prepare('SELECT * FROM slots ORDER BY id ASC').all<SlotRow>(),
      env.DB.prepare('SELECT created_count FROM channel_daily_counts WHERE day_utc = ?').bind(day).first<{ created_count: number }>(),
      Promise.resolve(Number(env.MAX_NEW_CHANNELS_PER_DAY || 5)),
      env.DB.prepare(
        `SELECT
           (SELECT COUNT(*) FROM spaces WHERE status = 'ready') as ready_spaces,
           (SELECT COUNT(*) FROM api_keys WHERE revoked_at IS NULL) as active_api_keys`
      ).first<{ ready_spaces: number; active_api_keys: number }>(),
    ]);

    return json({
      ok: true,
      slots: (slotsRes.results || []).map((r) => sanitizeSlot(r, now)),
      daily_channels: {
        day_utc: day,
        created_today: Number(capRow?.created_count ?? 0),
        limit_per_day: maxCap,
      },
      summary: {
        ready_spaces: Number(countsRow?.ready_spaces ?? 0),
        active_api_keys: Number(countsRow?.active_api_keys ?? 0),
        index_mode: 'telegram_pinned_json_v1',
      },
    });
  }

  return null;
}
