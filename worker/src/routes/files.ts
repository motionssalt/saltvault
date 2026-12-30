import type { ApiKeyRow, Env } from '../types';
import { authenticateApiKey, isAdminAuthenticated, isSpaceAllowedForKey } from '../auth';
import { nowSec, randomId, slugifySpace } from '../crypto';
import { errorResp, json, readJson, telegramMessageUrl } from '../http';
import { verifyActiveLease } from './slots';

interface FileRow {
  id: string;
  space_id: string;
  space_slug?: string;
  space_name?: string;
  name: string;
  relative_path: string | null;
  caption: string | null;
  mime_type: string | null;
  total_size: number;
  sha256: string;
  part_count: number;
  max_part_bytes: number;
  tags_json: string;
  metadata_json: string;
  status: string;
  created_by_key_id: string | null;
  upload_lease_id: string | null;
  upload_resume_state_json: string | null;
  tg_channel_id: string | null;
  first_tg_message_id: number | null;
  delete_requested_at: number | null;
  delete_requested_by: string | null;
  deleted_at: number | null;
  last_error: string | null;
  created_at: number;
  updated_at: number;
}

interface PartRow {
  id: string;
  file_id: string;
  part_index: number;
  byte_offset: number;
  byte_size: number;
  sha256: string;
  tg_channel_id: string;
  tg_message_id: number;
  tg_file_name: string | null;
  uploaded_at: number;
}

function publicFile(f: FileRow) {
  let tags: string[] = [];
  let metadata: Record<string, unknown> = {};
  let resumeState: Record<string, unknown> | null = null;
  try { tags = JSON.parse(f.tags_json || '[]'); } catch { tags = []; }
  try { metadata = JSON.parse(f.metadata_json || '{}'); } catch { metadata = {}; }
  try { resumeState = f.upload_resume_state_json ? JSON.parse(f.upload_resume_state_json) : null; } catch { resumeState = null; }

  return {
    id: f.id,
    space_id: f.space_id,
    space_slug: f.space_slug,
    space_name: f.space_name,
    name: f.name,
    relative_path: f.relative_path,
    caption: f.caption,
    mime_type: f.mime_type,
    total_size: Number(f.total_size),
    sha256: f.sha256,
    part_count: Number(f.part_count),
    max_part_bytes: Number(f.max_part_bytes),
    tags,
    metadata,
    status: f.status,
    tg_channel_id: f.tg_channel_id,
    first_tg_message_id: f.first_tg_message_id,
    telegram_url: telegramMessageUrl(f.tg_channel_id, f.first_tg_message_id),
    delete_requested_at: f.delete_requested_at,
    deleted_at: f.deleted_at,
    last_error: f.last_error,
    resume_state: resumeState,
    created_at: f.created_at,
    updated_at: f.updated_at,
  };
}

function publicPart(p: PartRow) {
  return {
    id: p.id,
    part_index: Number(p.part_index),
    byte_offset: Number(p.byte_offset),
    byte_size: Number(p.byte_size),
    sha256: p.sha256,
    tg_channel_id: p.tg_channel_id,
    tg_message_id: Number(p.tg_message_id),
    tg_file_name: p.tg_file_name,
    telegram_url: telegramMessageUrl(p.tg_channel_id, p.tg_message_id),
    uploaded_at: p.uploaded_at,
  };
}

function normalizeTags(raw: unknown): string[] {
  if (!Array.isArray(raw)) return [];
  const seen = new Set<string>();
  const out: string[] = [];
  for (const t of raw) {
    const clean = String(t).trim().toLowerCase().slice(0, 32);
    if (clean && !seen.has(clean)) {
      seen.add(clean);
      out.push(clean);
    }
    if (out.length >= 20) break;
  }
  return out;
}

export async function handleFileRoutes(
  req: Request,
  env: Env,
  path: string,
  method: string
): Promise<Response | null> {
  const isAdminRoute = path.startsWith('/api/admin/files');
  const isApiRoute = path.startsWith('/api/v1/files');
  if (!isAdminRoute && !isApiRoute) return null;

  let apiKey: ApiKeyRow | null = null;
  if (isAdminRoute) {
    if (!(await isAdminAuthenticated(req, env))) {
      return errorResp('UNAUTHORIZED', 'Admin authentication required.', 401);
    }
  } else {
    apiKey = await authenticateApiKey(req, env);
    if (!apiKey) {
      return errorResp('UNAUTHORIZED', 'Valid SaltVault API key required.', 401);
    }
  }

  // GET /api/v1/files OR /api/v1/files/search OR /api/admin/files
  if (
    ((path === '/api/v1/files' || path === '/api/v1/files/search') && method === 'GET') ||
    (path === '/api/admin/files' && method === 'GET')
  ) {
    const url = new URL(req.url);
    const spaceParam = (url.searchParams.get('space') || '').trim();
    const qParam = (url.searchParams.get('q') || '').trim().toLowerCase();
    const tagParam = (url.searchParams.get('tag') || '').trim().toLowerCase();
    const statusParam = (url.searchParams.get('status') || '').trim().toLowerCase();
    const limit = Math.max(1, Math.min(200, Number(url.searchParams.get('limit') || 50)));
    const offset = Math.max(0, Number(url.searchParams.get('offset') || 0));

    const where: string[] = [];
    const params: unknown[] = [];

    if (isAdminRoute && statusParam && statusParam !== 'all') {
      where.push('f.status = ?');
      params.push(statusParam);
    } else if (isAdminRoute && url.searchParams.get('include_pending') === '1') {
      where.push("f.status IN ('ready', 'delete_requested', 'uploading', 'failed')");
    } else {
      // Strictly never list incomplete uploads to API clients
      where.push("f.status = 'ready'");
    }

    if (spaceParam) {
      const spaceSlug = slugifySpace(spaceParam);
      where.push('(s.id = ? OR s.slug = ?)');
      params.push(spaceParam, spaceSlug);
    }

    if (qParam) {
      where.push('(LOWER(f.name) LIKE ? OR LOWER(COALESCE(f.caption, \'\')) LIKE ? OR LOWER(COALESCE(f.relative_path, \'\')) LIKE ? OR LOWER(f.tags_json) LIKE ?)');
      const like = `%${qParam}%`;
      params.push(like, like, like, like);
    }

    if (tagParam) {
      where.push('LOWER(f.tags_json) LIKE ?');
      params.push(`%"${tagParam}"%`);
    }

    const sql = `
      SELECT f.*, s.slug as space_slug, s.name as space_name
      FROM files f
      JOIN spaces s ON s.id = f.space_id
      WHERE ${where.join(' AND ')}
      ORDER BY f.created_at DESC
      LIMIT ? OFFSET ?
    `;
    const rows = await env.DB.prepare(sql).bind(...params, limit, offset).all<FileRow>();
    const filtered = (rows.results || []).filter((f) =>
      isAdminRoute ? true : isSpaceAllowedForKey(apiKey, f.space_id, f.space_slug || '')
    );

    return json({ ok: true, files: filtered.map(publicFile), limit, offset });
  }

  // GET /api/v1/files/pending-deletes
  if (path === '/api/v1/files/pending-deletes' && method === 'GET' && apiKey) {
    const rows = await env.DB.prepare(
      `SELECT f.*, s.slug as space_slug, s.name as space_name
       FROM files f JOIN spaces s ON s.id = f.space_id
       WHERE f.status = 'delete_requested'
       ORDER BY f.delete_requested_at ASC
       LIMIT 50`
    ).all<FileRow>();

    const out = [];
    for (const f of rows.results || []) {
      if (!isSpaceAllowedForKey(apiKey, f.space_id, f.space_slug || '')) continue;
      const partsRes = await env.DB.prepare(
        'SELECT * FROM file_parts WHERE file_id = ? ORDER BY part_index ASC'
      )
        .bind(f.id)
        .all<PartRow>();
      out.push({
        ...publicFile(f),
        parts: (partsRes.results || []).map(publicPart),
      });
    }
    return json({ ok: true, pending_deletes: out });
  }

  // POST /api/v1/files/init
  if (path === '/api/v1/files/init' && method === 'POST' && apiKey) {
    const body = await readJson<{
      space?: string;
      name?: string;
      relative_path?: string | null;
      caption?: string | null;
      mime_type?: string | null;
      total_size?: number;
      sha256?: string;
      part_count?: number;
      max_part_bytes?: number;
      tags?: string[];
      metadata?: Record<string, unknown>;
      lease_token?: string;
      resume_file_id?: string | null;
    }>(req);

    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active slot lease required to upload.', 409);

    const spaceRef = String(body?.space ?? '').trim();
    const spaceSlug = slugifySpace(spaceRef);
    const space = await env.DB.prepare(
      "SELECT id, slug, name, tg_channel_id, status FROM spaces WHERE (id = ? OR slug = ?) AND status = 'ready' LIMIT 1"
    )
      .bind(spaceRef, spaceSlug)
      .first<{ id: string; slug: string; name: string; tg_channel_id: string; status: string }>();
    if (!space) return errorResp('SPACE_NOT_FOUND', `Ready space '${spaceRef}' not found.`, 404);

    if (!isSpaceAllowedForKey(apiKey, space.id, space.slug)) {
      return errorResp('FORBIDDEN_SPACE', 'This API key is not allowed to write to that space.', 403);
    }

    const totalSize = Math.floor(Number(body?.total_size ?? -1));
    const sha256 = String(body?.sha256 ?? '').trim().toLowerCase();
    const name = String(body?.name ?? '').trim().slice(0, 200);
    const partCount = Math.max(1, Math.floor(Number(body?.part_count ?? 1)));
    const maxPartBytes = Math.max(1, Math.floor(Number(body?.max_part_bytes ?? active.slot.max_upload_bytes)));

    if (!name) return errorResp('INVALID_NAME', 'Filename is required.', 400);
    if (!Number.isFinite(totalSize) || totalSize < 0) {
      return errorResp('INVALID_SIZE', 'total_size must be a non-negative integer.', 400);
    }
    if (!/^[a-f0-9]{64}$/.test(sha256)) {
      return errorResp('INVALID_SHA256', 'sha256 must be a 64-character lowercase hex digest.', 400);
    }

    const now = nowSec();

    // Check resume candidate (explicit resume_file_id OR matching incomplete upload in same space with same sha256 + size)
    let existing: FileRow | null = null;
    if (body?.resume_file_id) {
      existing = await env.DB.prepare(
        "SELECT * FROM files WHERE id = ? AND space_id = ? AND status = 'uploading' LIMIT 1"
      )
        .bind(String(body.resume_file_id), space.id)
        .first<FileRow>();
      if (existing && (existing.sha256 !== sha256 || Number(existing.total_size) !== totalSize)) {
        return errorResp('RESUME_MISMATCH', 'Existing upload does not match size/SHA-256.', 409);
      }
    } else {
      existing = await env.DB.prepare(
        "SELECT * FROM files WHERE space_id = ? AND sha256 = ? AND total_size = ? AND status = 'uploading' ORDER BY updated_at DESC LIMIT 1"
      )
        .bind(space.id, sha256, totalSize)
        .first<FileRow>();
    }

    if (existing) {
      await env.DB.prepare(
        'UPDATE files SET upload_lease_id = ?, updated_at = ? WHERE id = ?'
      )
        .bind(active.leaseId, now, existing.id)
        .run();
      const partsRes = await env.DB.prepare(
        'SELECT * FROM file_parts WHERE file_id = ? ORDER BY part_index ASC'
      )
        .bind(existing.id)
        .all<PartRow>();
      return json({
        ok: true,
        resumed: true,
        file: publicFile({ ...existing, space_slug: space.slug, space_name: space.name }),
        space,
        uploaded_parts: (partsRes.results || []).map(publicPart),
      });
    }

    // Enforce API key quota (best-effort index/client cap; Telegram itself does not enforce per-key quotas)
    if (apiKey.quota_bytes !== null && apiKey.quota_bytes > 0) {
      const usedRow = await env.DB.prepare(
        "SELECT COALESCE(SUM(total_size), 0) as used FROM files WHERE created_by_key_id = ? AND status IN ('ready', 'uploading', 'delete_requested')"
      )
        .bind(apiKey.id)
        .first<{ used: number }>();
      const used = Number(usedRow?.used ?? 0);
      if (used + totalSize > apiKey.quota_bytes) {
        return errorResp(
          'QUOTA_EXCEEDED',
          `API key quota exceeded (${used + totalSize} > ${apiKey.quota_bytes} bytes). Note: quotas are enforced by the index and client, not Telegram.`,
          403
        );
      }
    }

    const fileId = randomId('file');
    const tags = normalizeTags(body?.tags);
    const caption = body?.caption ? String(body.caption).slice(0, 1000) : name;
    const relPath = body?.relative_path ? String(body.relative_path).slice(0, 500) : null;
    const mimeType = body?.mime_type ? String(body.mime_type).slice(0, 128) : 'application/octet-stream';
    const metaJson = body?.metadata && typeof body.metadata === 'object' ? JSON.stringify(body.metadata).slice(0, 4000) : '{}';

    await env.DB.prepare(
      `INSERT INTO files (
         id, space_id, name, relative_path, caption, mime_type, total_size, sha256,
         part_count, max_part_bytes, tags_json, metadata_json, status,
         created_by_key_id, upload_lease_id, tg_channel_id, created_at, updated_at
       ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, 'uploading', ?, ?, ?, ?, ?)`
    )
      .bind(
        fileId,
        space.id,
        name,
        relPath,
        caption,
        mimeType,
        totalSize,
        sha256,
        partCount,
        maxPartBytes,
        JSON.stringify(tags),
        metaJson,
        apiKey.id,
        active.leaseId,
        space.tg_channel_id,
        now,
        now
      )
      .run();

    const created = await env.DB.prepare(
      'SELECT f.*, s.slug as space_slug, s.name as space_name FROM files f JOIN spaces s ON s.id = f.space_id WHERE f.id = ?'
    )
      .bind(fileId)
      .first<FileRow>();

    return json(
      {
        ok: true,
        resumed: false,
        file: created ? publicFile(created) : null,
        space,
        uploaded_parts: [],
      },
      201
    );
  }

  // POST /api/v1/files/:id/parts
  const partsMatch = path.match(/^\/api\/v1\/files\/([a-zA-Z0-9_-]+)\/parts$/);
  if (partsMatch && method === 'POST' && apiKey) {
    const fileId = partsMatch[1];
    const body = await readJson<{
      lease_token?: string;
      part_index?: number;
      byte_offset?: number;
      byte_size?: number;
      sha256?: string;
      tg_channel_id?: string | number;
      tg_message_id?: number;
      tg_file_name?: string;
    }>(req);

    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active slot lease required.', 409);

    const file = await env.DB.prepare('SELECT * FROM files WHERE id = ? LIMIT 1')
      .bind(fileId)
      .first<FileRow>();
    if (!file) return errorResp('NOT_FOUND', 'File record not found.', 404);
    if (file.status !== 'uploading') {
      return errorResp('INVALID_STATE', `Cannot attach parts while file status is '${file.status}'.`, 409);
    }

    const partIndex = Math.floor(Number(body?.part_index ?? -1));
    const byteOffset = Math.floor(Number(body?.byte_offset ?? -1));
    const byteSize = Math.floor(Number(body?.byte_size ?? -1));
    const sha256 = String(body?.sha256 ?? '').trim().toLowerCase();
    const tgChannelId = String(body?.tg_channel_id ?? file.tg_channel_id ?? '').replace(/^-100/, '').trim();
    const tgMessageId = Math.floor(Number(body?.tg_message_id ?? 0));

    if (partIndex < 0 || partIndex >= file.part_count) {
      return errorResp('INVALID_PART_INDEX', `part_index must be between 0 and ${file.part_count - 1}.`, 400);
    }
    if (byteOffset < 0 || byteSize < 0 || !/^\d+$/.test(tgChannelId) || tgMessageId <= 0) {
      return errorResp('INVALID_PART', 'Invalid byte offset/size or Telegram message ID.', 400);
    }
    if (!/^[a-f0-9]{64}$/.test(sha256)) {
      return errorResp('INVALID_SHA256', 'Part sha256 must be 64 lowercase hex chars.', 400);
    }

    const now = nowSec();
    const partId = randomId('prt');
    await env.DB.prepare(
      `INSERT INTO file_parts (id, file_id, part_index, byte_offset, byte_size, sha256, tg_channel_id, tg_message_id, tg_file_name, uploaded_at)
       VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
       ON CONFLICT(file_id, part_index) DO UPDATE SET
         byte_offset = excluded.byte_offset,
         byte_size = excluded.byte_size,
         sha256 = excluded.sha256,
         tg_channel_id = excluded.tg_channel_id,
         tg_message_id = excluded.tg_message_id,
         tg_file_name = excluded.tg_file_name,
         uploaded_at = excluded.uploaded_at`
    )
      .bind(
        partId,
        fileId,
        partIndex,
        byteOffset,
        byteSize,
        sha256,
        tgChannelId,
        tgMessageId,
        body?.tg_file_name ? String(body.tg_file_name).slice(0, 200) : file.name,
        now
      )
      .run();

    await env.DB.prepare('UPDATE files SET updated_at = ? WHERE id = ?').bind(now, fileId).run();
    return json({ ok: true, part_index: partIndex, tg_message_id: tgMessageId });
  }

  // POST /api/v1/files/:id/complete
  const completeMatch = path.match(/^\/api\/v1\/files\/([a-zA-Z0-9_-]+)\/complete$/);
  if (completeMatch && method === 'POST' && apiKey) {
    const fileId = completeMatch[1];
    const body = await readJson<{ lease_token?: string }>(req);
    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active slot lease required.', 409);

    const file = await env.DB.prepare('SELECT * FROM files WHERE id = ? LIMIT 1')
      .bind(fileId)
      .first<FileRow>();
    if (!file) return errorResp('NOT_FOUND', 'File not found.', 404);
    if (file.status === 'ready') {
      return json({ ok: true, already_ready: true, file: publicFile(file) });
    }

    const partsRes = await env.DB.prepare(
      'SELECT * FROM file_parts WHERE file_id = ? ORDER BY part_index ASC'
    )
      .bind(fileId)
      .all<PartRow>();
    const parts = partsRes.results || [];

    if (parts.length !== file.part_count) {
      return errorResp(
        'INCOMPLETE_PARTS',
        `Expected ${file.part_count} parts, found ${parts.length}.`,
        409
      );
    }

    let sumBytes = 0;
    for (let i = 0; i < parts.length; i++) {
      if (Number(parts[i].part_index) !== i) {
        return errorResp('MISSING_PART_INDEX', `Missing part index ${i}.`, 409);
      }
      sumBytes += Number(parts[i].byte_size);
    }

    if (sumBytes !== Number(file.total_size)) {
      return errorResp(
        'SIZE_MISMATCH',
        `Sum of part sizes (${sumBytes}) does not match declared total_size (${file.total_size}).`,
        409
      );
    }

    const now = nowSec();
    const firstPart = parts[0];
    await env.DB.prepare(
      `UPDATE files SET
         status = 'ready',
         tg_channel_id = ?,
         first_tg_message_id = ?,
         upload_lease_id = NULL,
         upload_resume_state_json = NULL,
         last_error = NULL,
         updated_at = ?
       WHERE id = ?`
    )
      .bind(firstPart.tg_channel_id, firstPart.tg_message_id, now, fileId)
      .run();

    const updated = await env.DB.prepare(
      'SELECT f.*, s.slug as space_slug, s.name as space_name FROM files f JOIN spaces s ON s.id = f.space_id WHERE f.id = ?'
    )
      .bind(fileId)
      .first<FileRow>();

    return json({
      ok: true,
      file: updated ? publicFile(updated) : null,
      parts: parts.map(publicPart),
    });
  }

  // POST /api/v1/files/:id/resume-state (save non-secret partial upload checkpoint metadata)
  const resumeStateMatch = path.match(/^\/api\/v1\/files\/([a-zA-Z0-9_-]+)\/resume-state$/);
  if (resumeStateMatch && method === 'POST' && apiKey) {
    const fileId = resumeStateMatch[1];
    const body = await readJson<{ lease_token?: string; state?: Record<string, unknown>; error?: string }>(req);
    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active slot lease required.', 409);

    const now = nowSec();
    const stateJson = body?.state ? JSON.stringify(body.state).slice(0, 8000) : null;
    await env.DB.prepare(
      "UPDATE files SET upload_resume_state_json = ?, last_error = COALESCE(?, last_error), updated_at = ? WHERE id = ? AND status = 'uploading'"
    )
      .bind(stateJson, body?.error ? String(body.error).slice(0, 240) : null, now, fileId)
      .run();
    return json({ ok: true });
  }

  // POST /api/v1/files/:id/confirm-delete
  const confirmDeleteMatch = path.match(/^\/api\/v1\/files\/([a-zA-Z0-9_-]+)\/confirm-delete$/);
  if (confirmDeleteMatch && method === 'POST' && apiKey) {
    const fileId = confirmDeleteMatch[1];
    const body = await readJson<{ lease_token?: string }>(req);
    const active = await verifyActiveLease(env, body?.lease_token, apiKey.id);
    if (!active) return errorResp('LEASE_LOST', 'Active slot lease required.', 409);

    const now = nowSec();
    const updated = await env.DB.prepare(
      `UPDATE files SET status = 'deleted', deleted_at = ?, updated_at = ?
       WHERE id = ? AND status IN ('delete_requested', 'ready', 'uploading', 'failed')
       RETURNING id, status, deleted_at`
    )
      .bind(now, now, fileId)
      .first();
    if (!updated) return errorResp('NOT_FOUND', 'File not found.', 404);
    return json({ ok: true, id: fileId, status: 'deleted', deleted_at: now });
  }

  // GET /api/v1/files/:id OR /api/admin/files/:id
  const singleMatch = path.match(/^\/api\/(?:v1|admin)\/files\/([a-zA-Z0-9_-]+)$/);
  if (singleMatch && method === 'GET') {
    const fileId = singleMatch[1];
    const file = await env.DB.prepare(
      'SELECT f.*, s.slug as space_slug, s.name as space_name FROM files f JOIN spaces s ON s.id = f.space_id WHERE f.id = ? LIMIT 1'
    )
      .bind(fileId)
      .first<FileRow>();
    if (!file) return errorResp('NOT_FOUND', 'File not found.', 404);
    if (!isAdminRoute && !isSpaceAllowedForKey(apiKey, file.space_id, file.space_slug || '')) {
      return errorResp('FORBIDDEN_SPACE', 'Not allowed to read this space.', 403);
    }
    const partsRes = await env.DB.prepare(
      'SELECT * FROM file_parts WHERE file_id = ? ORDER BY part_index ASC'
    )
      .bind(fileId)
      .all<PartRow>();

    return json({
      ok: true,
      file: publicFile(file),
      parts: (partsRes.results || []).map(publicPart),
    });
  }

  // DELETE /api/v1/files/:id OR /api/admin/files/:id
  if (singleMatch && method === 'DELETE') {
    const fileId = singleMatch[1];
    const file = await env.DB.prepare(
      'SELECT f.*, s.slug as space_slug, s.name as space_name FROM files f JOIN spaces s ON s.id = f.space_id WHERE f.id = ? LIMIT 1'
    )
      .bind(fileId)
      .first<FileRow>();
    if (!file) return errorResp('NOT_FOUND', 'File not found.', 404);
    if (!isAdminRoute && !isSpaceAllowedForKey(apiKey, file.space_id, file.space_slug || '')) {
      return errorResp('FORBIDDEN_SPACE', 'Not allowed to delete in this space.', 403);
    }

    const now = nowSec();
    const partsRes = await env.DB.prepare(
      'SELECT * FROM file_parts WHERE file_id = ? ORDER BY part_index ASC'
    )
      .bind(fileId)
      .all<PartRow>();

    await env.DB.prepare(
      `UPDATE files SET status = 'delete_requested', delete_requested_at = ?, delete_requested_by = ?, updated_at = ?
       WHERE id = ? AND status != 'deleted'`
    )
      .bind(now, isAdminRoute ? 'admin' : apiKey?.id ?? 'api', now, fileId)
      .run();

    return json({
      ok: true,
      id: fileId,
      status: 'delete_requested',
      delete_targets: (partsRes.results || []).map((p) => ({
        part_index: p.part_index,
        tg_channel_id: p.tg_channel_id,
        tg_message_id: p.tg_message_id,
      })),
    });
  }

  return null;
}
