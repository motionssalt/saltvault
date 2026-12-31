import type { Env, SlotRow } from '../types';
import { authenticateApiKey } from '../auth';
import { decryptSecret, nowSec, randomId, randomToken, sha256Hex } from '../crypto';
import { errorResp, json, readJson } from '../http';
import { sanitizeSlot } from './admin';

export interface ActiveLease {
  slot: SlotRow;
  leaseId: string;
  leaseTokenHash: string;
}

export async function verifyActiveLease(
  env: Env,
  leaseToken: string | null | undefined,
  apiKeyId: string
): Promise<ActiveLease | null> {
  if (!leaseToken || leaseToken.length < 16) return null;
  const tokenHash = await sha256Hex(leaseToken.trim());
  const now = nowSec();
  const slot = await env.DB.prepare(
    `SELECT * FROM slots
     WHERE lease_token_hash = ?
       AND lease_holder_key_id = ?
       AND lease_expires_at > ?
       AND status = 'connected'
     LIMIT 1`
  )
    .bind(tokenHash, apiKeyId, now)
    .first<SlotRow>();
  if (!slot || !slot.lease_id) return null;
  return { slot, leaseId: slot.lease_id, leaseTokenHash: tokenHash };
}

export async function handleSlotRoutes(
  req: Request,
  env: Env,
  path: string,
  method: string
): Promise<Response | null> {
  if (!path.startsWith('/api/v1/slots/')) return null;

  const apiKey = await authenticateApiKey(req, env);
  if (!apiKey) {
    return errorResp('UNAUTHORIZED', 'Valid SaltVault API key required.', 401);
  }

  // GET /api/v1/slots/status (non-secret status summary)
  if (path === '/api/v1/slots/status' && method === 'GET') {
    const rows = await env.DB.prepare('SELECT * FROM slots ORDER BY id ASC').all<SlotRow>();
    const now = nowSec();
    return json({ ok: true, slots: (rows.results || []).map((r) => sanitizeSlot(r, now)) });
  }

  // POST /api/v1/slots/lease
  if (path === '/api/v1/slots/lease' && method === 'POST') {
    const body = await readJson<{
      ttl_sec?: number;
      preferred_slot_id?: string;
      holder_label?: string;
      skip_session?: boolean;
    }>(req);

    const now = nowSec();
    const defaultTtl = Number(env.DEFAULT_LEASE_TTL_SEC || 120);
    const ttlSec = Math.max(30, Math.min(600, Number(body?.ttl_sec || defaultTtl)));
    const leaseExpiresAt = now + ttlSec;
    const leaseId = randomId('lease');
    const leaseToken = randomToken(32);
    const leaseTokenHash = await sha256Hex(leaseToken);
    const holderLabel = (body?.holder_label || apiKey.label).trim().slice(0, 80);

    // Atomic conditional UPDATE ensures two simultaneous callers can NEVER acquire the same slot.
    // Expired leases remain locked until lease_expires_at + safety_cooldown_sec has passed.
    let leased: SlotRow | null = null;

    if (body?.preferred_slot_id) {
      leased = await env.DB.prepare(
        `UPDATE slots SET
           lease_token_hash = ?,
           lease_id = ?,
           lease_holder_key_id = ?,
           lease_holder_label = ?,
           leased_at = ?,
           lease_expires_at = ?,
           updated_at = ?
         WHERE id = ?
           AND status = 'connected'
           AND session_enc IS NOT NULL
           AND (lease_token_hash IS NULL OR (lease_expires_at + safety_cooldown_sec <= ?))
           AND cooldown_until <= ?
           AND flood_wait_until <= ?
         RETURNING *`
      )
        .bind(
          leaseTokenHash,
          leaseId,
          apiKey.id,
          holderLabel,
          now,
          leaseExpiresAt,
          now,
          body.preferred_slot_id,
          now,
          now,
          now
        )
        .first<SlotRow>();
    }

    if (!leased) {
      leased = await env.DB.prepare(
        `UPDATE slots SET
           lease_token_hash = ?,
           lease_id = ?,
           lease_holder_key_id = ?,
           lease_holder_label = ?,
           leased_at = ?,
           lease_expires_at = ?,
           updated_at = ?
         WHERE id = (
           SELECT id FROM slots
           WHERE status = 'connected'
             AND session_enc IS NOT NULL
             AND (lease_token_hash IS NULL OR (lease_expires_at + safety_cooldown_sec <= ?))
             AND cooldown_until <= ?
             AND flood_wait_until <= ?
           ORDER BY last_released_at ASC, id ASC
           LIMIT 1
         )
         RETURNING *`
      )
        .bind(leaseTokenHash, leaseId, apiKey.id, holderLabel, now, leaseExpiresAt, now, now, now, now)
        .first<SlotRow>();
    }

    if (!leased) {
      // Explain cleanly why no slot could be leased and suggest retry_after_sec.
      const all = await env.DB.prepare('SELECT * FROM slots ORDER BY id ASC').all<SlotRow>();
      const slots = all.results || [];
      const connected = slots.filter((s) => s.status === 'connected' && s.session_enc);
      if (connected.length === 0) {
        return errorResp(
          'NO_CONNECTED_SLOTS',
          'No Telegram session slots are connected yet. Open /connect and sign in.',
          503,
          { retry_after_sec: 30 }
        );
      }
      let minWait = Number.POSITIVE_INFINITY;
      let reason = 'NO_FREE_SLOT';
      const targets = body?.preferred_slot_id
        ? connected.filter((s) => s.id === body.preferred_slot_id)
        : connected;
      for (const s of (targets.length > 0 ? targets : connected)) {
        const waitExpiry =
          s.lease_token_hash && s.lease_expires_at
            ? s.lease_expires_at + (s.safety_cooldown_sec || 60) - now
            : 0;
        const waitCooldown = (s.cooldown_until || 0) - now;
        const waitFlood = (s.flood_wait_until || 0) - now;
        const slotWait = Math.max(waitExpiry, waitCooldown, waitFlood, 1);
        if (slotWait < minWait) {
          minWait = slotWait;
          if (waitFlood >= waitExpiry && waitFlood >= waitCooldown && waitFlood > 0) reason = 'FLOOD_WAIT';
          else if (waitCooldown > 0 && !(s.lease_expires_at && s.lease_expires_at > now)) reason = 'COOLDOWN';
          else reason = 'NO_FREE_SLOT';
        }
      }
      return errorResp(reason, 'All connected slots are currently busy or cooling down.', 429, {
        retry_after_sec: Math.max(1, Math.min(300, Math.ceil(minWait))),
      });
    }

    let sessionString: string | undefined;
    if (!body?.skip_session) {
      if (!leased.session_enc) {
        return errorResp('SLOT_EMPTY', 'Selected slot has no session stored.', 500);
      }
      sessionString = await decryptSecret(leased.session_enc, env.SESSION_ENC_KEY);
    }

    return json({
      ok: true,
      lease: {
        lease_id: leaseId,
        lease_token: leaseToken,
        slot_id: leased.id,
        label: leased.label,
        is_premium: Boolean(leased.is_premium),
        max_upload_bytes: leased.max_upload_bytes,
        expires_at: leaseExpiresAt,
        ttl_sec: ttlSec,
        heartbeat_interval_sec: Math.max(15, Math.floor(ttlSec / 3)),
        ...(sessionString !== undefined ? { session_string: sessionString } : {}),
      },
    });
  }

  // POST /api/v1/slots/heartbeat
  if (path === '/api/v1/slots/heartbeat' && method === 'POST') {
    const body = await readJson<{ lease_token?: string; ttl_sec?: number }>(req);
    const leaseToken = String(body?.lease_token ?? '').trim();
    if (!leaseToken) return errorResp('MISSING_LEASE_TOKEN', 'lease_token is required.', 400);

    const tokenHash = await sha256Hex(leaseToken);
    const now = nowSec();
    const defaultTtl = Number(env.DEFAULT_LEASE_TTL_SEC || 120);
    const ttlSec = Math.max(30, Math.min(600, Number(body?.ttl_sec || defaultTtl)));
    const nextExpiry = now + ttlSec;

    const updated = await env.DB.prepare(
      `UPDATE slots SET
         lease_expires_at = ?,
         updated_at = ?
       WHERE lease_token_hash = ?
         AND lease_holder_key_id = ?
         AND lease_expires_at > ?
         AND status = 'connected'
       RETURNING id, lease_id, lease_expires_at`
    )
      .bind(nextExpiry, now, tokenHash, apiKey.id, now)
      .first<{ id: string; lease_id: string; lease_expires_at: number }>();

    if (!updated) {
      return errorResp(
        'LEASE_LOST',
        'Lease has expired or was revoked. Disconnect from Telegram immediately.',
        409
      );
    }

    return json({
      ok: true,
      slot_id: updated.id,
      lease_id: updated.lease_id,
      expires_at: updated.lease_expires_at,
      heartbeat_interval_sec: Math.max(15, Math.floor(ttlSec / 3)),
    });
  }

  // POST /api/v1/slots/flood-wait
  if (path === '/api/v1/slots/flood-wait' && method === 'POST') {
    const body = await readJson<{ lease_token?: string; wait_sec?: number; reason?: string }>(req);
    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active lease required.', 409);

    const waitSec = Math.max(1, Math.min(86400, Math.ceil(Number(body?.wait_sec || 30))));
    const now = nowSec();
    const until = now + waitSec + 5; // safety buffer
    const reason = String(body?.reason || 'FLOOD_WAIT').slice(0, 120);

    await env.DB.prepare(
      `UPDATE slots SET
         flood_wait_until = CASE WHEN ? > flood_wait_until THEN ? ELSE flood_wait_until END,
         flood_wait_reason = ?,
         updated_at = ?
       WHERE id = ? AND lease_token_hash = ?`
    )
      .bind(until, until, reason, now, active.slot.id, active.leaseTokenHash)
      .run();

    return json({ ok: true, slot_id: active.slot.id, flood_wait_until: until });
  }

  // POST /api/v1/slots/release
  if (path === '/api/v1/slots/release' && method === 'POST') {
    const body = await readJson<{
      lease_token?: string;
      flood_wait_sec?: number;
      max_upload_bytes?: number;
      is_premium?: boolean;
      error?: string;
    }>(req);
    const leaseToken = String(body?.lease_token ?? '').trim();
    if (!leaseToken) return errorResp('MISSING_LEASE_TOKEN', 'lease_token is required.', 400);

    const tokenHash = await sha256Hex(leaseToken);
    const now = nowSec();
    const cleanCooldown = Math.max(0, Number(env.DEFAULT_CLEAN_RELEASE_COOLDOWN_SEC || 5));
    const cooldownUntil = now + cleanCooldown;
    const floodUntil =
      body?.flood_wait_sec && Number(body.flood_wait_sec) > 0
        ? now + Math.ceil(Number(body.flood_wait_sec)) + 5
        : 0;

    const updated = await env.DB.prepare(
      `UPDATE slots SET
         lease_token_hash = NULL,
         lease_id = NULL,
         lease_holder_key_id = NULL,
         lease_holder_label = NULL,
         leased_at = NULL,
         lease_expires_at = NULL,
         last_released_at = ?,
         cooldown_until = CASE WHEN ? > cooldown_until THEN ? ELSE cooldown_until END,
         flood_wait_until = CASE WHEN ? > flood_wait_until THEN ? ELSE flood_wait_until END,
         flood_wait_reason = CASE WHEN ? > 0 THEN 'FLOOD_WAIT' ELSE flood_wait_reason END,
         is_premium = COALESCE(?, is_premium),
         max_upload_bytes = COALESCE(?, max_upload_bytes),
         last_error = COALESCE(?, last_error),
         updated_at = ?
       WHERE lease_token_hash = ? AND lease_holder_key_id = ?
       RETURNING id, cooldown_until, flood_wait_until`
    )
      .bind(
        now,
        cooldownUntil,
        cooldownUntil,
        floodUntil,
        floodUntil,
        floodUntil,
        typeof body?.is_premium === 'boolean' ? (body.is_premium ? 1 : 0) : null,
        body?.max_upload_bytes && Number(body.max_upload_bytes) > 100 * 1024 * 1024
          ? Math.floor(Number(body.max_upload_bytes))
          : null,
        body?.error ? String(body.error).slice(0, 240) : null,
        now,
        tokenHash,
        apiKey.id
      )
      .first<{ id: string; cooldown_until: number; flood_wait_until: number }>();

    if (!updated) {
      return json({ ok: true, already_released: true });
    }
    return json({
      ok: true,
      slot_id: updated.id,
      cooldown_until: updated.cooldown_until,
      flood_wait_until: updated.flood_wait_until > now ? updated.flood_wait_until : null,
    });
  }

  return null;
}
