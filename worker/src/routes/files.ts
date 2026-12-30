import type { Env } from '../types';
import { errorResp } from '../http';

/**
 * Round 2 removed the D1 file index completely.
 * Files, folder paths, tags, sizes, and SHA-256 checksums now live inside each
 * Telegram channel as a pinned `index.json` document plus `SV1|` captions.
 */
export async function handleFileRoutes(
  _req: Request,
  _env: Env,
  path: string,
  _method: string
): Promise<Response | null> {
  if (path.startsWith('/api/v1/files') || path.startsWith('/api/admin/files')) {
    return errorResp(
      'FILE_INDEX_MOVED_TO_TELEGRAM',
      'File index moved out of D1 into each Telegram channel (pinned index.json v1). Use SaltVault CLI/app v0.3+.',
      410
    );
  }
  return null;
}
