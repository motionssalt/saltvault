import type { Env } from '../types';
import { authenticateApiKey, isAdminAuthenticated, isSpaceAllowedForKey } from '../auth';
import { nowSec, randomId, slugifySpace, todayUtc } from '../crypto';
import { errorResp, json, readJson } from '../http';
import { verifyActiveLease } from './slots';

interface SpaceRow {
  id: string;
  slug: string;
  name: string;
  status: string;
  tg_channel_id: string | null;
  tg_access_hash: string | null;
  tg_title: string | null;
  tg_kind: string;
  creating_lease_id: string | null;
  creating_expires_at: number | null;
  last_error: string | null;
  created_by_key_id: string | null;
  attached_existing: number;
  created_at: number;
  updated_at: number;
  file_count?: number;
  total_bytes?: number;
}

function publicSpace(s: SpaceRow) {
  return {
    id: s.id,
    slug: s.slug,
    name: s.name,
    status: s.status,
    tg_channel_id: s.tg_channel_id,
    tg_access_hash: s.tg_access_hash,
    tg_title: s.tg_title,
    tg_kind: s.tg_kind,
    attached_existing: Boolean(s.attached_existing),
    last_error: s.last_error,
    file_count: Number(s.file_count ?? 0),
    total_bytes: Number(s.total_bytes ?? 0),
    created_at: s.created_at,
    updated_at: s.updated_at,
  };
}

export async function handleSpaceRoutes(
  req: Request,
  env: Env,
  path: string,
  method: string
): Promise<Response | null> {
  if (!path.startsWith('/api/v1/spaces') && !path.startsWith('/api/admin/spaces')) return null;

  const isAdminRoute = path.startsWith('/api/admin/spaces');
  const apiKey = isAdminRoute ? null : await authenticateApiKey(req, env);
  const adminOk = isAdminRoute ? await isAdminAuthenticated(req, env) : false;

  if (isAdminRoute && !adminOk) {
    return errorResp('UNAUTHORIZED', 'Admin authentication required.', 401);
  }
  if (!isAdminRoute && !apiKey) {
    return errorResp('UNAUTHORIZED', 'Valid SaltVault API key required.', 401);
  }

  // GET /api/v1/spaces OR /api/admin/spaces
  if ((path === '/api/v1/spaces' || path === '/api/admin/spaces') && method === 'GET') {
    const rows = await env.DB.prepare(
      `SELECT s.*,
         COUNT(CASE WHEN f.status = 'ready' THEN 1 END) as file_count,
         COALESCE(SUM(CASE WHEN f.status = 'ready' THEN f.total_size ELSE 0 END), 0) as total_bytes
       FROM spaces s
       LEFT JOIN files f ON f.space_id = s.id
       GROUP BY s.id
       ORDER BY s.created_at DESC`
    ).all<SpaceRow>();

    const list = (rows.results || []).filter((s) =>
      isAdminRoute ? true : isSpaceAllowedForKey(apiKey, s.id, s.slug)
    );
    const day = todayUtc();
    const capRow = await env.DB.prepare(
      'SELECT created_count FROM channel_daily_counts WHERE day_utc = ?'
    )
      .bind(day)
      .first<{ created_count: number }>();

    return json({
      ok: true,
      spaces: list.map(publicSpace),
      daily_channels: {
        day_utc: day,
        created_today: Number(capRow?.created_count ?? 0),
        limit_per_day: Number(env.MAX_NEW_CHANNELS_PER_DAY || 5),
      },
    });
  }

  // POST /api/v1/spaces/attach OR /api/admin/spaces/attach
  if ((path === '/api/v1/spaces/attach' || path === '/api/admin/spaces/attach') && method === 'POST') {
    const body = await readJson<{
      name?: string;
      tg_channel_id?: string | number;
      tg_access_hash?: string | number | null;
      tg_title?: string;
      tg_kind?: string;
    }>(req);

    const name = String(body?.name ?? '').trim().slice(0, 80);
    const slug = slugifySpace(name);
    if (!slug) return errorResp('INVALID_NAME', 'Space name must include letters or digits.', 400);

    if (apiKey && !isSpaceAllowedForKey(apiKey, slug, slug)) {
      return errorResp('FORBIDDEN_SPACE', 'This API key is not allowed to access that space.', 403);
    }

    const rawChannelId = String(body?.tg_channel_id ?? '').replace(/^-100/, '').trim();
    if (!/^\d{5,20}$/.test(rawChannelId)) {
      return errorResp('INVALID_CHANNEL_ID', 'Provide a valid numeric Telegram channel/group ID.', 400);
    }
    const kind = ['channel', 'supergroup', 'group'].includes(String(body?.tg_kind || 'channel'))
      ? String(body?.tg_kind || 'channel')
      : 'channel';
    const now = nowSec();
    const id = randomId('spc');

    const existing = await env.DB.prepare(
      'SELECT * FROM spaces WHERE slug = ? OR tg_channel_id = ? LIMIT 1'
    )
      .bind(slug, rawChannelId)
      .first<SpaceRow>();

    if (existing) {
      if (existing.slug === slug && existing.tg_channel_id === rawChannelId) {
        return json({ ok: true, action: 'existing', space: publicSpace(existing) });
      }
      return errorResp(
        'SPACE_CONFLICT',
        'A space with that name or Telegram channel ID already exists.',
        409
      );
    }

    await env.DB.prepare(
      `INSERT INTO spaces (id, slug, name, status, tg_channel_id, tg_access_hash, tg_title, tg_kind, created_by_key_id, attached_existing, created_at, updated_at)
       VALUES (?, ?, ?, 'ready', ?, ?, ?, ?, ?, 1, ?, ?)`
    )
      .bind(
        id,
        slug,
        name,
        rawChannelId,
        body?.tg_access_hash ? String(body.tg_access_hash) : null,
        (body?.tg_title || name).trim().slice(0, 128),
        kind,
        apiKey?.id ?? 'admin',
        now,
        now
      )
      .run();

    const created = await env.DB.prepare('SELECT * FROM spaces WHERE id = ?').bind(id).first<SpaceRow>();
    return json({ ok: true, action: 'attached', space: created ? publicSpace(created) : null }, 201);
  }

  // Only API-key clients below this line
  if (!apiKey) return errorResp('UNAUTHORIZED', 'Valid SaltVault API key required.', 401);

  // POST /api/v1/spaces/ensure { name, lease_token }
  if (path === '/api/v1/spaces/ensure' && method === 'POST') {
    const body = await readJson<{ name?: string; lease_token?: string }>(req);
    const name = String(body?.name ?? '').trim().slice(0, 80);
    const slug = slugifySpace(name);
    if (!slug) return errorResp('INVALID_NAME', 'Space name must include letters or digits.', 400);

    if (!isSpaceAllowedForKey(apiKey, slug, slug)) {
      return errorResp('FORBIDDEN_SPACE', 'This API key is not allowed to use that space.', 403);
    }

    const now = nowSec();
    const existing = await env.DB.prepare('SELECT * FROM spaces WHERE slug = ? LIMIT 1')
      .bind(slug)
      .first<SpaceRow>();

    if (existing && existing.status === 'ready') {
      return json({ ok: true, action: 'existing', space: publicSpace(existing) });
    }

    // Require an active lease when claiming creation rights
    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) {
      if (existing && existing.status === 'creating' && (existing.creating_expires_at ?? 0) > now) {
        return json({ ok: true, action: 'wait', retry_after_sec: 2, space: publicSpace(existing) }, 202);
      }
      return errorResp('LEASE_REQUIRED', 'An active slot lease is required to create a new space.', 409);
    }

    const creatingExpiry = now + 90;

    // Atomically insert creating placeholder if it does not exist yet (UNIQUE(slug) prevents duplicates).
    let didInsert = false;
    if (!existing) {
      const candidateId = randomId('spc');
      const ins = await env.DB.prepare(
        `INSERT OR IGNORE INTO spaces (id, slug, name, status, creating_lease_id, creating_expires_at, created_by_key_id, created_at, updated_at)
         VALUES (?, ?, ?, 'creating', ?, ?, ?, ?, ?)`
      )
        .bind(candidateId, slug, name, active.leaseId, creatingExpiry, apiKey.id, now, now)
        .run();
      didInsert = Number(ins.meta?.changes ?? 0) > 0;
    }

    // Re-read row after race
    const row = await env.DB.prepare('SELECT * FROM spaces WHERE slug = ? LIMIT 1')
      .bind(slug)
      .first<SpaceRow>();
    if (!row) return errorResp('INTERNAL_ERROR', 'Space record vanished during ensure.', 500);

    if (row.status === 'ready') {
      return json({ ok: true, action: 'existing', space: publicSpace(row) });
    }

    // Someone else currently holds the creation lock and it hasn't expired
    if (
      row.status === 'creating' &&
      row.creating_lease_id &&
      row.creating_lease_id !== active.leaseId &&
      (row.creating_expires_at ?? 0) > now
    ) {
      return json({ ok: true, action: 'wait', retry_after_sec: 2, space: publicSpace(row) }, 202);
    }

    // Same lease retrying while already holding active creating lock: idempotent without double-counting daily cap.
    if (
      !didInsert &&
      row.status === 'creating' &&
      row.creating_lease_id === active.leaseId &&
      (row.creating_expires_at ?? 0) > now
    ) {
      return json({ ok: true, action: 'create', idempotent: true, space: publicSpace(row) });
    }

    // If we didn't just acquire it (e.g., previous creating lock expired or status='error'), atomically claim it.
    if (!didInsert) {
      const claimed = await env.DB.prepare(
        `UPDATE spaces SET
           status = 'creating',
           creating_lease_id = ?,
           creating_expires_at = ?,
           last_error = NULL,
           updated_at = ?
         WHERE id = ?
           AND (status = 'error' OR (status = 'creating' AND COALESCE(creating_expires_at, 0) <= ?))
         RETURNING *`
      )
        .bind(active.leaseId, creatingExpiry, now, row.id, now)
        .first<SpaceRow>();
      if (!claimed) {
        const fresh = await env.DB.prepare('SELECT * FROM spaces WHERE id = ?').bind(row.id).first<SpaceRow>();
        if (fresh?.status === 'ready') {
          return json({ ok: true, action: 'existing', space: publicSpace(fresh) });
        }
        return json({ ok: true, action: 'wait', retry_after_sec: 2, space: fresh ? publicSpace(fresh) : null }, 202);
      }
    }

    // Atomically enforce daily channel creation cap (default 5/day UTC)
    const day = todayUtc();
    const maxPerDay = Math.max(1, Number(env.MAX_NEW_CHANNELS_PER_DAY || 5));

    await env.DB.prepare(
      'INSERT OR IGNORE INTO channel_daily_counts (day_utc, created_count, updated_at) VALUES (?, 0, ?)'
    )
      .bind(day, now)
      .run();

    const bumped = await env.DB.prepare(
      `UPDATE channel_daily_counts
       SET created_count = created_count + 1, updated_at = ?
       WHERE day_utc = ? AND created_count < ?
       RETURNING created_count`
    )
      .bind(now, day, maxPerDay)
      .first<{ created_count: number }>();

    if (!bumped) {
      // Release creation lock so it can be retried tomorrow (or attached manually)
      await env.DB.prepare(
        `UPDATE spaces SET status = 'error', creating_lease_id = NULL, creating_expires_at = NULL, last_error = 'Daily channel creation cap reached', updated_at = ?
         WHERE id = ? AND creating_lease_id = ?`
      )
        .bind(now, row.id, active.leaseId)
        .run();
      return errorResp(
        'DAILY_CHANNEL_CAP_REACHED',
        `Daily new channel cap (${maxPerDay}/day UTC) has been reached. Try again tomorrow or attach an existing channel.`,
        429,
        { limit_per_day: maxPerDay, day_utc: day }
      );
    }

    return json({
      ok: true,
      action: 'create',
      space: publicSpace({ ...row, status: 'creating', creating_lease_id: active.leaseId }),
      daily_channels: { day_utc: day, created_today: bumped.created_count, limit_per_day: maxPerDay },
    });
  }

  // POST /api/v1/spaces/register { space_id, lease_token, tg_channel_id, tg_access_hash, tg_title, tg_kind }
  if (path === '/api/v1/spaces/register' && method === 'POST') {
    const body = await readJson<{
      space_id?: string;
      lease_token?: string;
      tg_channel_id?: string | number;
      tg_access_hash?: string | number | null;
      tg_title?: string;
      tg_kind?: string;
    }>(req);

    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active lease required to register space.', 409);

    const spaceId = String(body?.space_id ?? '').trim();
    const rawChannelId = String(body?.tg_channel_id ?? '').replace(/^-100/, '').trim();
    if (!/^\d{5,20}$/.test(rawChannelId)) {
      return errorResp('INVALID_CHANNEL_ID', 'Valid numeric Telegram channel ID required.', 400);
    }

    const now = nowSec();
    const updated = await env.DB.prepare(
      `UPDATE spaces SET
         status = 'ready',
         tg_channel_id = ?,
         tg_access_hash = ?,
         tg_title = COALESCE(?, tg_title, name),
         tg_kind = ?,
         creating_lease_id = NULL,
         creating_expires_at = NULL,
         last_error = NULL,
         updated_at = ?
       WHERE id = ? AND (creating_lease_id = ? OR status = 'ready')
       RETURNING *`
    )
      .bind(
        rawChannelId,
        body?.tg_access_hash ? String(body.tg_access_hash) : null,
        body?.tg_title ? String(body.tg_title).trim().slice(0, 128) : null,
        ['channel', 'supergroup', 'group'].includes(String(body?.tg_kind || 'channel'))
          ? String(body?.tg_kind || 'channel')
          : 'channel',
        now,
        spaceId,
        active.leaseId
      )
      .first<SpaceRow>();

    if (!updated) {
      return errorResp('SPACE_CLAIM_LOST', 'Could not register space — claim may have expired.', 409);
    }
    return json({ ok: true, space: publicSpace(updated) });
  }

  // POST /api/v1/spaces/fail { space_id, lease_token, error, refund_cap }
  if (path === '/api/v1/spaces/fail' && method === 'POST') {
    const body = await readJson<{
      space_id?: string;
      lease_token?: string;
      error?: string;
      refund_cap?: boolean;
    }>(req);
    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active lease required.', 409);

    const now = nowSec();
    const updated = await env.DB.prepare(
      `UPDATE spaces SET
         status = 'error',
         creating_lease_id = NULL,
         creating_expires_at = NULL,
         last_error = ?,
         updated_at = ?
       WHERE id = ? AND creating_lease_id = ? AND status = 'creating'
       RETURNING id`
    )
      .bind(String(body?.error || 'Channel creation failed').slice(0, 240), now, String(body?.space_id || ''), active.leaseId)
      .first();

    if (updated && body?.refund_cap) {
      const day = todayUtc();
      await env.DB.prepare(
        `UPDATE channel_daily_counts SET created_count = MAX(0, created_count - 1), updated_at = ? WHERE day_utc = ?`
      )
        .bind(now, day)
        .run();
    }
    return json({ ok: true });
  }

  return null;
}
