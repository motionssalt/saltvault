import type { Env } from './types';
import { verifySameOriginForMutation } from './auth';
import { nowSec } from './crypto';
import { errorResp, html, json } from './http';
import { handleAdminRoutes } from './routes/admin';
import { handleLoginRoutes } from './routes/login';
import { handleSlotRoutes } from './routes/slots';
import { handleSpaceRoutes } from './routes/spaces';
import { handleFileRoutes } from './routes/files';
import { handleAgentRoutes } from './routes/agent';
import { renderConnectPage, renderHomePage } from './ui/pages';

export async function handleRequest(req: Request, env: Env): Promise<Response> {
  const url = new URL(req.url);
  const path = url.pathname.replace(/\/+$/, '') || '/';
  const method = req.method.toUpperCase();

  // CSRF Origin protection on cookie-authenticated mutations
  if (!verifySameOriginForMutation(req)) {
    return errorResp('FORBIDDEN_ORIGIN', 'Cross-origin mutation rejected.', 403);
  }

  // Health endpoint (public, zero secrets)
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
    return json(
      {
        ok: dbOk,
        service: 'saltvault-control-plane',
        version: '0.3.0',
        db: dbOk ? 'ok' : 'error',
        slots_configured: slotCount,
        timestamp: nowSec(),
      },
      dbOk ? 200 : 503
    );
  }

  // HTML pages
  if (path === '/' && method === 'GET') {
    return html(renderHomePage(false), 200);
  }
  if (path === '/library' && method === 'GET') {
    return html(renderHomePage(true), 410);
  }
  if ((path === '/connect' || path === '/login') && method === 'GET') {
    return html(renderConnectPage());
  }

  // API routers
  const adminRes = await handleAdminRoutes(req, env, path, method);
  if (adminRes) return adminRes;

  const loginRes = await handleLoginRoutes(req, env, path, method);
  if (loginRes) return loginRes;

  const slotRes = await handleSlotRoutes(req, env, path, method);
  if (slotRes) return slotRes;

  const spaceRes = await handleSpaceRoutes(req, env, path, method);
  if (spaceRes) return spaceRes;

  const fileRes = await handleFileRoutes(req, env, path, method);
  if (fileRes) return fileRes;

  const agentRes = await handleAgentRoutes(req, env, path, method);
  if (agentRes) return agentRes;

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
