import type { ApiKeyRow, Env } from './types';
import { parseBearer, parseCookie } from './http';
import { nowSec, sha256Hex, timingSafeEqualStr } from './crypto';

export const ADMIN_COOKIE_NAME = 'sv_admin_session';
export const ADMIN_SESSION_TTL_SEC = 60 * 60 * 24; // 24 hours

export function extractAdminToken(req: Request): string | null {
  return parseCookie(req, ADMIN_COOKIE_NAME) || parseBearer(req);
}

export async function isAdminAuthenticated(req: Request, env: Env): Promise<boolean> {
  const token = extractAdminToken(req);
  if (!token || token.length < 16) return false;
  const tokenHash = await sha256Hex(token);
  const row = await env.DB.prepare(
    'SELECT token_hash, expires_at FROM admin_sessions WHERE token_hash = ? LIMIT 1'
  )
    .bind(tokenHash)
    .first<{ token_hash: string; expires_at: number }>();
  if (!row) return false;
  if (row.expires_at <= nowSec()) {
    await env.DB.prepare('DELETE FROM admin_sessions WHERE token_hash = ?').bind(tokenHash).run();
    return false;
  }
  return true;
}

export function verifySameOriginForMutation(req: Request): boolean {
  const method = req.method.toUpperCase();
  if (method === 'GET' || method === 'HEAD' || method === 'OPTIONS') return true;
  if (req.headers.get('authorization')) return true;
  const origin = req.headers.get('origin');
  if (!origin) return true;
  try {
    const reqUrl = new URL(req.url);
    const originUrl = new URL(origin);
    return originUrl.host === reqUrl.host;
  } catch {
    return false;
  }
}

export async function verifyAdminPassword(candidate: string, env: Env): Promise<boolean> {
  if (!env.ADMIN_PASSWORD || !candidate) return false;
  return timingSafeEqualStr(candidate, env.ADMIN_PASSWORD);
}

export async function checkRateLimit(
  env: Env,
  bucketKey: string,
  maxHits: number,
  windowSec: number
): Promise<{ allowed: boolean; retryAfterSec: number }> {
  const now = nowSec();
  const row = await env.DB.prepare(
    'SELECT hits, window_start FROM rate_limits WHERE bucket_key = ? LIMIT 1'
  )
    .bind(bucketKey)
    .first<{ hits: number; window_start: number }>();

  if (!row || now - row.window_start >= windowSec) {
    await env.DB.prepare(
      'INSERT INTO rate_limits (bucket_key, hits, window_start) VALUES (?, 1, ?) ON CONFLICT(bucket_key) DO UPDATE SET hits = 1, window_start = excluded.window_start'
    )
      .bind(bucketKey, now)
      .run();
    return { allowed: true, retryAfterSec: 0 };
  }

  if (row.hits >= maxHits) {
    return { allowed: false, retryAfterSec: Math.max(1, windowSec - (now - row.window_start)) };
  }

  await env.DB.prepare('UPDATE rate_limits SET hits = hits + 1 WHERE bucket_key = ?')
    .bind(bucketKey)
    .run();
  return { allowed: true, retryAfterSec: 0 };
}

export async function authenticateApiKey(req: Request, env: Env): Promise<ApiKeyRow | null> {
  const rawKey = parseBearer(req) || req.headers.get('x-api-key');
  if (!rawKey || !rawKey.startsWith('sv_')) return null;
  const keyHash = await sha256Hex(rawKey.trim());
  const row = await env.DB.prepare(
    'SELECT id, label, key_prefix, allowed_spaces_json, quota_bytes, created_at, last_used_at, revoked_at FROM api_keys WHERE key_hash = ? LIMIT 1'
  )
    .bind(keyHash)
    .first<ApiKeyRow>();
  if (!row || row.revoked_at !== null) return null;

  await env.DB.prepare('UPDATE api_keys SET last_used_at = ? WHERE id = ?')
    .bind(nowSec(), row.id)
    .run();
  return row;
}

export function isSpaceAllowedForKey(key: ApiKeyRow | null, spaceId: string, spaceSlug: string): boolean {
  if (!key || !key.allowed_spaces_json) return true;
  try {
    const allowed = JSON.parse(key.allowed_spaces_json) as string[];
    if (!Array.isArray(allowed) || allowed.length === 0) return true;
    const norm = allowed.map((s) => String(s).trim().toLowerCase());
    return norm.includes(spaceId.toLowerCase()) || norm.includes(spaceSlug.toLowerCase());
  } catch {
    return false;
  }
}

export async function authenticateJobToken(
  req: Request,
  env: Env,
  jobId: string
): Promise<boolean> {
  const token = parseBearer(req);
  if (!token || token.length < 32) return false;
  const tokenHash = await sha256Hex(token);
  const row = await env.DB.prepare(
    'SELECT id, job_token_hash, expires_at FROM jobs WHERE id = ? LIMIT 1'
  )
    .bind(jobId)
    .first<{ id: string; job_token_hash: string | null; expires_at: number }>();
  if (!row || !row.job_token_hash) return false;
  return timingSafeEqualStr(tokenHash, row.job_token_hash);
}
