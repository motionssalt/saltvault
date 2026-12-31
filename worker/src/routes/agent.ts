import type { Env } from '../types';
import { authenticateApiKey, isAdminAuthenticated } from '../auth';
import { base64Decode } from '../crypto';
import { errorResp, json } from '../http';
import {
  AGENT_GUIDE_FILENAME,
  AGENT_GUIDE_TEMPLATE,
  AGENT_GUIDE_VERSION,
  CLIENT_ARCHIVE_BASE64,
  CLIENT_ARCHIVE_FILENAME,
  CLIENT_ARCHIVE_SHA256,
  CLIENT_ARCHIVE_SIZE,
} from '../generated/agentAssets';

async function isApiKeyOrAdmin(req: Request, env: Env): Promise<boolean> {
  if (await isAdminAuthenticated(req, env)) return true;
  const key = await authenticateApiKey(req, env);
  return Boolean(key);
}

function renderAgentGuide(baseUrl: string): string {
  return AGENT_GUIDE_TEMPLATE
    .replaceAll('{{SALTVAULT_URL}}', baseUrl.replace(/\/+$/, ''))
    .replaceAll('{{GUIDE_VERSION}}', AGENT_GUIDE_VERSION)
    .replaceAll('{{CLIENT_SHA256}}', CLIENT_ARCHIVE_SHA256);
}

export async function handleAgentRoutes(
  req: Request,
  env: Env,
  path: string,
  method: string
): Promise<Response | null> {
  if (
    path !== '/api/v1/agent-guide' &&
    path !== '/api/v1/client/info' &&
    path !== '/api/v1/client.tar.gz'
  ) {
    return null;
  }

  if (method !== 'GET') {
    return errorResp('METHOD_NOT_ALLOWED', 'Only GET is allowed on this endpoint.', 405);
  }

  const allowed = await isApiKeyOrAdmin(req, env);
  if (!allowed) {
    return errorResp(
      'UNAUTHORIZED',
      'Provide a valid SaltVault API key (Authorization: Bearer sv_...) or admin session.',
      401
    );
  }

  const url = new URL(req.url);
  const baseUrl = url.origin;

  if (path === '/api/v1/client/info') {
    return json({
      ok: true,
      filename: CLIENT_ARCHIVE_FILENAME,
      size_bytes: CLIENT_ARCHIVE_SIZE,
      sha256: CLIENT_ARCHIVE_SHA256,
      guide_version: AGENT_GUIDE_VERSION,
      download_path: '/api/v1/client.tar.gz',
    });
  }

  if (path === '/api/v1/agent-guide') {
    const markdown = renderAgentGuide(baseUrl);
    if (url.searchParams.get('format') === 'json') {
      return json({
        ok: true,
        base_url: baseUrl,
        guide_version: AGENT_GUIDE_VERSION,
        filename: AGENT_GUIDE_FILENAME,
        markdown,
        client: {
          filename: CLIENT_ARCHIVE_FILENAME,
          size_bytes: CLIENT_ARCHIVE_SIZE,
          sha256: CLIENT_ARCHIVE_SHA256,
          download_path: '/api/v1/client.tar.gz',
        },
      });
    }
    return new Response(markdown, {
      status: 200,
      headers: {
        'content-type': 'text/markdown; charset=utf-8',
        'content-disposition': `attachment; filename="${AGENT_GUIDE_FILENAME}"`,
        'cache-control': 'no-store',
        'x-content-type-options': 'nosniff',
        'x-saltvault-guide-version': AGENT_GUIDE_VERSION,
      },
    });
  }

  // GET /api/v1/client.tar.gz
  const bytes = base64Decode(CLIENT_ARCHIVE_BASE64);
  return new Response(bytes, {
    status: 200,
    headers: {
      'content-type': 'application/gzip',
      'content-disposition': `attachment; filename="${CLIENT_ARCHIVE_FILENAME}"`,
      'content-length': String(bytes.byteLength),
      'cache-control': 'no-store',
      'x-content-type-options': 'nosniff',
      'x-content-sha256': CLIENT_ARCHIVE_SHA256,
      'x-saltvault-guide-version': AGENT_GUIDE_VERSION,
    },
  });
}
