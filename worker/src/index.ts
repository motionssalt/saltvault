import type { Env } from './types';
import { json, errorResp } from './http';
import { nowSec } from './crypto';

export async function handleRequest(req: Request, env: Env): Promise<Response> {
  const url = new URL(req.url);
  const path = url.pathname;
  const method = req.method.toUpperCase();

  if (path === '/api/health' && method === 'GET') {
    let dbOk = false;
    let slotCount = 0;
    try {
      const row = await env.DB.prepare('SELECT COUNT(*) as c FROM slots').first<{ c: number }>();
      dbOk = true;
      slotCount = Number(row?.c ?? 0);
    } catch {
      dbOk = false;
    }
    return json({
      ok: dbOk,
      service: 'saltvault-control-plane',
      version: '0.1.0',
      db: dbOk ? 'ok' : 'error',
      slots_configured: slotCount,
      timestamp: nowSec(),
    }, dbOk ? 200 : 503);
  }

  return errorResp('NOT_FOUND', `Route not found: ${method} ${path}`, 404);
}

export default {
  async fetch(req: Request, env: Env): Promise<Response> {
    try {
      return await handleRequest(req, env);
    } catch (err) {
      const msg = err instanceof Error ? err.message : 'Internal server error';
      return errorResp('INTERNAL_ERROR', msg, 500);
    }
  },
};
