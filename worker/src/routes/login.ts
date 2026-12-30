import type { Env, SlotRow } from '../types';
import { authenticateJobToken, isAdminAuthenticated } from '../auth';
import {
  decryptSecret,
  encryptSecret,
  hmacSha256Hex,
  maskPhone,
  nowSec,
  randomId,
  sha256Hex,
} from '../crypto';
import { dispatchLoginWorkflow } from '../github';
import { errorResp, json, readJson } from '../http';

interface JobRow {
  id: string;
  kind: string;
  slot_id: string | null;
  status: string;
  job_token_hash: string | null;
  phone_enc: string | null;
  code_enc: string | null;
  password_enc: string | null;
  error_code: string | null;
  error_message: string | null;
  detail_json: string;
  expires_at: number;
  created_at: number;
  updated_at: number;
}

const ACTIVE_STATUSES = new Set([
  'queued',
  'starting',
  'requesting_code',
  'awaiting_code',
  'verifying_code',
  'awaiting_2fa',
  'verifying_2fa',
]);

function publicJob(row: JobRow) {
  let detail: Record<string, unknown> = {};
  try {
    detail = JSON.parse(row.detail_json || '{}');
  } catch {
    detail = {};
  }
  return {
    id: row.id,
    slot_id: row.slot_id,
    status: row.status,
    error_code: row.error_code,
    error_message: row.error_message,
    detail,
    expires_at: row.expires_at,
    created_at: row.created_at,
    updated_at: row.updated_at,
  };
}

async function expireJobIfNeeded(env: Env, row: JobRow): Promise<JobRow> {
  const now = nowSec();
  if (ACTIVE_STATUSES.has(row.status) && row.expires_at <= now) {
    await env.DB.prepare(
      `UPDATE jobs SET
         status = 'expired',
         phone_enc = NULL,
         code_enc = NULL,
         password_enc = NULL,
         error_code = 'LOGIN_TIMEOUT',
         error_message = 'Login session expired before completing. Please start again.',
         updated_at = ?
       WHERE id = ?`
    )
      .bind(now, row.id)
      .run();
    if (row.slot_id) {
      await env.DB.prepare(
        `UPDATE slots SET status = CASE WHEN session_enc IS NULL THEN 'empty' ELSE 'connected' END, last_error = 'Login expired', updated_at = ? WHERE id = ? AND status = 'logging_in'`
      )
        .bind(now, row.slot_id)
        .run();
    }
    return {
      ...row,
      status: 'expired',
      phone_enc: null,
      code_enc: null,
      password_enc: null,
      error_code: 'LOGIN_TIMEOUT',
      error_message: 'Login session expired before completing. Please start again.',
      updated_at: now,
    };
  }
  return row;
}

export async function handleLoginRoutes(
  req: Request,
  env: Env,
  path: string,
  method: string
): Promise<Response | null> {
  // === Admin-facing Connect endpoints ===
  if (path.startsWith('/api/connect/')) {
    if (!(await isAdminAuthenticated(req, env))) {
      return errorResp('UNAUTHORIZED', 'Admin authentication required.', 401);
    }

    // POST /api/connect/start { slot_id, phone }
    if (path === '/api/connect/start' && method === 'POST') {
      if (!env.SESSION_ENC_KEY || !env.JOB_AUTH_SECRET) {
        return errorResp('MISCONFIGURED', 'Worker encryption secrets are not configured.', 500);
      }
      const body = await readJson<{ slot_id?: string; phone?: string; skip_dispatch?: boolean }>(req);
      const slotId = String(body?.slot_id ?? '').trim();
      const rawPhone = String(body?.phone ?? '').trim();
      const cleanPhone = rawPhone.replace(/[\s()-]/g, '');

      if (!/^\+\d{7,16}$/.test(cleanPhone)) {
        return errorResp(
          'INVALID_PHONE',
          'Enter your phone number in international format (e.g. +2348012345678).',
          400
        );
      }

      const slot = await env.DB.prepare('SELECT * FROM slots WHERE id = ? LIMIT 1')
        .bind(slotId)
        .first<SlotRow>();
      if (!slot) return errorResp('NOT_FOUND', 'Slot not found.', 404);

      const now = nowSec();
      // Check slot isn't actively leased by a tool
      if (slot.lease_token_hash && (slot.lease_expires_at ?? 0) > now) {
        return errorResp(
          'SLOT_LEASED',
          'This slot is currently leased by an active client. Release it or wait before re-logging in.',
          409
        );
      }

      // Cancel any older active login jobs for this slot and wipe ephemeral secrets
      await env.DB.prepare(
        `UPDATE jobs SET status = 'cancelled', phone_enc = NULL, code_enc = NULL, password_enc = NULL, updated_at = ?
         WHERE kind = 'login' AND slot_id = ? AND status IN ('queued','starting','requesting_code','awaiting_code','verifying_code','awaiting_2fa','verifying_2fa')`
      )
        .bind(now, slotId)
        .run();

      const jobId = randomId('login');
      const jobToken = await hmacSha256Hex(env.JOB_AUTH_SECRET, jobId);
      const jobTokenHash = await sha256Hex(jobToken);
      const phoneEnc = await encryptSecret(cleanPhone, env.SESSION_ENC_KEY);
      const timeoutSec = Math.max(60, Math.min(600, Number(env.LOGIN_JOB_TIMEOUT_SEC || 300)));
      const expiresAt = now + timeoutSec;

      await env.DB.prepare(
        `INSERT INTO jobs (id, kind, slot_id, status, job_token_hash, phone_enc, detail_json, expires_at, created_at, updated_at)
         VALUES (?, 'login', ?, 'starting', ?, ?, ?, ?, ?, ?)`
      )
        .bind(
          jobId,
          slotId,
          jobTokenHash,
          phoneEnc,
          JSON.stringify({ phone_masked: maskPhone(cleanPhone), timeout_sec: timeoutSec }),
          expiresAt,
          now,
          now
        )
        .run();

      await env.DB.prepare(
        `UPDATE slots SET status = 'logging_in', last_error = NULL, updated_at = ? WHERE id = ?`
      )
        .bind(now, slotId)
        .run();

      const dispatch = await dispatchLoginWorkflow(env, jobId);
      if (!dispatch.ok) {
        await env.DB.prepare(
          `UPDATE jobs SET status = 'failed', phone_enc = NULL, error_code = 'DISPATCH_FAILED', error_message = ?, updated_at = ? WHERE id = ?`
        )
          .bind(dispatch.error || 'Could not start login job', now, jobId)
          .run();
        await env.DB.prepare(
          `UPDATE slots SET status = CASE WHEN session_enc IS NULL THEN 'empty' ELSE 'connected' END, last_error = ?, updated_at = ? WHERE id = ?`
        )
          .bind(dispatch.error || 'Could not start login job', now, slotId)
          .run();
        return errorResp('DISPATCH_FAILED', dispatch.error || 'Failed to start GitHub Actions login job.', 502);
      }

      const created = await env.DB.prepare('SELECT * FROM jobs WHERE id = ?').bind(jobId).first<JobRow>();
      return json({ ok: true, job: created ? publicJob(created) : { id: jobId, status: 'starting' } }, 201);
    }

    // GET /api/connect/jobs/:id
    const jobGetMatch = path.match(/^\/api\/connect\/jobs\/([a-zA-Z0-9_-]+)$/);
    if (jobGetMatch && method === 'GET') {
      const row = await env.DB.prepare('SELECT * FROM jobs WHERE id = ? AND kind = ?')
        .bind(jobGetMatch[1], 'login')
        .first<JobRow>();
      if (!row) return errorResp('NOT_FOUND', 'Login job not found.', 404);
      const checked = await expireJobIfNeeded(env, row);
      return json({ ok: true, job: publicJob(checked) });
    }

    // POST /api/connect/jobs/:id/code { code }
    const jobCodeMatch = path.match(/^\/api\/connect\/jobs\/([a-zA-Z0-9_-]+)\/code$/);
    if (jobCodeMatch && method === 'POST') {
      const body = await readJson<{ code?: string }>(req);
      const code = String(body?.code ?? '').replace(/\s+/g, '');
      if (!/^\d{4,8}$/.test(code)) {
        return errorResp('INVALID_CODE_FORMAT', 'Enter the numeric verification code from Telegram.', 400);
      }
      const row = await env.DB.prepare('SELECT * FROM jobs WHERE id = ? AND kind = ?')
        .bind(jobCodeMatch[1], 'login')
        .first<JobRow>();
      if (!row) return errorResp('NOT_FOUND', 'Login job not found.', 404);
      const checked = await expireJobIfNeeded(env, row);
      if (checked.status !== 'awaiting_code') {
        return errorResp('INVALID_STATE', `Cannot submit code while job is '${checked.status}'.`, 409);
      }

      const codeEnc = await encryptSecret(code, env.SESSION_ENC_KEY);
      const now = nowSec();
      await env.DB.prepare(
        `UPDATE jobs SET code_enc = ?, status = 'verifying_code', error_code = NULL, error_message = NULL, updated_at = ? WHERE id = ?`
      )
        .bind(codeEnc, now, checked.id)
        .run();

      const updated = await env.DB.prepare('SELECT * FROM jobs WHERE id = ?').bind(checked.id).first<JobRow>();
      return json({ ok: true, job: updated ? publicJob(updated) : null });
    }

    // POST /api/connect/jobs/:id/2fa { password }
    const job2faMatch = path.match(/^\/api\/connect\/jobs\/([a-zA-Z0-9_-]+)\/2fa$/);
    if (job2faMatch && method === 'POST') {
      const body = await readJson<{ password?: string }>(req);
      const password = String(body?.password ?? '');
      if (!password) {
        return errorResp('INVALID_PASSWORD', 'Enter your Telegram 2FA cloud password.', 400);
      }
      const row = await env.DB.prepare('SELECT * FROM jobs WHERE id = ? AND kind = ?')
        .bind(job2faMatch[1], 'login')
        .first<JobRow>();
      if (!row) return errorResp('NOT_FOUND', 'Login job not found.', 404);
      const checked = await expireJobIfNeeded(env, row);
      if (checked.status !== 'awaiting_2fa') {
        return errorResp('INVALID_STATE', `Cannot submit 2FA password while job is '${checked.status}'.`, 409);
      }

      const passwordEnc = await encryptSecret(password, env.SESSION_ENC_KEY);
      const now = nowSec();
      await env.DB.prepare(
        `UPDATE jobs SET password_enc = ?, status = 'verifying_2fa', error_code = NULL, error_message = NULL, updated_at = ? WHERE id = ?`
      )
        .bind(passwordEnc, now, checked.id)
        .run();

      const updated = await env.DB.prepare('SELECT * FROM jobs WHERE id = ?').bind(checked.id).first<JobRow>();
      return json({ ok: true, job: updated ? publicJob(updated) : null });
    }

    // POST /api/connect/jobs/:id/cancel
    const jobCancelMatch = path.match(/^\/api\/connect\/jobs\/([a-zA-Z0-9_-]+)\/cancel$/);
    if (jobCancelMatch && method === 'POST') {
      const now = nowSec();
      const row = await env.DB.prepare(
        `UPDATE jobs SET status = 'cancelled', phone_enc = NULL, code_enc = NULL, password_enc = NULL, updated_at = ?
         WHERE id = ? AND kind = 'login' RETURNING *`
      )
        .bind(now, jobCancelMatch[1])
        .first<JobRow>();
      if (!row) return errorResp('NOT_FOUND', 'Login job not found.', 404);
      if (row.slot_id) {
        await env.DB.prepare(
          `UPDATE slots SET status = CASE WHEN session_enc IS NULL THEN 'empty' ELSE 'connected' END, updated_at = ? WHERE id = ? AND status = 'logging_in'`
        )
          .bind(now, row.slot_id)
          .run();
      }
      return json({ ok: true, job: publicJob(row) });
    }

    return null;
  }

  // === GitHub Actions job-to-Worker authenticated callbacks ===
  const jobApiMatch = path.match(/^\/api\/jobs\/login\/([a-zA-Z0-9_-]+)\/(claim|status|input|complete|fail)$/);
  if (!jobApiMatch) return null;

  const jobId = jobApiMatch[1];
  const action = jobApiMatch[2];

  if (!(await authenticateJobToken(req, env, jobId))) {
    return errorResp('UNAUTHORIZED', 'Invalid or missing job token.', 401);
  }

  const row = await env.DB.prepare('SELECT * FROM jobs WHERE id = ? AND kind = ?')
    .bind(jobId, 'login')
    .first<JobRow>();
  if (!row) return errorResp('NOT_FOUND', 'Login job not found.', 404);
  const checked = await expireJobIfNeeded(env, row);

  if (checked.status === 'expired' || checked.status === 'cancelled') {
    return json({ ok: false, aborted: true, status: checked.status, error: checked.error_code || checked.status }, 410);
  }

  // POST /api/jobs/login/:id/claim -> decrypts phone once and wipes phone_enc
  if (action === 'claim' && method === 'POST') {
    if (!checked.phone_enc) {
      return errorResp('ALREADY_CLAIMED', 'Phone number already claimed or wiped.', 409);
    }
    const phone = await decryptSecret(checked.phone_enc, env.SESSION_ENC_KEY);
    const now = nowSec();
    await env.DB.prepare(
      `UPDATE jobs SET phone_enc = NULL, status = 'requesting_code', updated_at = ? WHERE id = ?`
    )
      .bind(now, jobId)
      .run();
    return json({ ok: true, job_id: jobId, slot_id: checked.slot_id, phone, expires_at: checked.expires_at });
  }

  // POST /api/jobs/login/:id/status -> updates waiting state or retryable error message
  if (action === 'status' && method === 'POST') {
    const body = await readJson<{
      status?: string;
      error_code?: string | null;
      error_message?: string | null;
      detail?: Record<string, unknown>;
    }>(req);
    const allowed = new Set(['requesting_code', 'awaiting_code', 'awaiting_2fa']);
    const nextStatus = String(body?.status ?? '');
    if (!allowed.has(nextStatus)) {
      return errorResp('INVALID_STATUS', 'Unsupported intermediate status.', 400);
    }
    let existingDetail: Record<string, unknown> = {};
    try {
      existingDetail = JSON.parse(checked.detail_json || '{}');
    } catch {
      existingDetail = {};
    }
    const mergedDetail = { ...existingDetail, ...(body?.detail || {}) };
    const now = nowSec();
    await env.DB.prepare(
      `UPDATE jobs SET status = ?, error_code = ?, error_message = ?, detail_json = ?, updated_at = ? WHERE id = ?`
    )
      .bind(
        nextStatus,
        body?.error_code ?? null,
        body?.error_message ?? null,
        JSON.stringify(mergedDetail),
        now,
        jobId
      )
      .run();
    return json({ ok: true, status: nextStatus });
  }

  // GET /api/jobs/login/:id/input -> returns and IMMEDIATELY WIPES encrypted code or 2FA password
  if (action === 'input' && method === 'GET') {
    const now = nowSec();
    if (checked.code_enc) {
      const code = await decryptSecret(checked.code_enc, env.SESSION_ENC_KEY);
      await env.DB.prepare('UPDATE jobs SET code_enc = NULL, updated_at = ? WHERE id = ?')
        .bind(now, jobId)
        .run();
      return json({ ok: true, kind: 'code', value: code, status: checked.status });
    }
    if (checked.password_enc) {
      const password = await decryptSecret(checked.password_enc, env.SESSION_ENC_KEY);
      await env.DB.prepare('UPDATE jobs SET password_enc = NULL, updated_at = ? WHERE id = ?')
        .bind(now, jobId)
        .run();
      return json({ ok: true, kind: '2fa', value: password, status: checked.status });
    }
    return json({ ok: true, kind: 'none', status: checked.status });
  }

  // POST /api/jobs/login/:id/complete -> encrypts and stores Telegram session string in D1, wipes job secrets
  if (action === 'complete' && method === 'POST') {
    const body = await readJson<{
      session_string?: string;
      tg_user_id?: string | number;
      tg_username?: string | null;
      is_premium?: boolean;
      max_upload_bytes?: number;
      phone_masked?: string;
    }>(req);

    const sessionString = String(body?.session_string ?? '').trim();
    if (sessionString.length < 20) {
      return errorResp('INVALID_SESSION', 'Session string appears invalid or empty.', 400);
    }

    const sessionEnc = await encryptSecret(sessionString, env.SESSION_ENC_KEY);
    const now = nowSec();
    const maxBytes = Math.max(
      100 * 1024 * 1024,
      Number(body?.max_upload_bytes || (body?.is_premium ? 4194304000 : 2097152000))
    );

    let detail: Record<string, unknown> = {};
    try {
      detail = JSON.parse(checked.detail_json || '{}');
    } catch {
      detail = {};
    }
    const phoneMasked = String(body?.phone_masked || detail.phone_masked || '***');

    await env.DB.batch([
      env.DB.prepare(
        `UPDATE slots SET
           status = 'connected',
           session_enc = ?,
           tg_user_id = ?,
           tg_username = ?,
           tg_phone_masked = ?,
           is_premium = ?,
           max_upload_bytes = ?,
           last_error = NULL,
           last_login_at = ?,
           lease_token_hash = NULL,
           lease_id = NULL,
           lease_holder_key_id = NULL,
           lease_holder_label = NULL,
           leased_at = NULL,
           lease_expires_at = NULL,
           updated_at = ?
         WHERE id = ?`
      ).bind(
        sessionEnc,
        body?.tg_user_id !== undefined ? String(body.tg_user_id) : null,
        body?.tg_username ? String(body.tg_username).replace(/^@/, '') : null,
        phoneMasked,
        body?.is_premium ? 1 : 0,
        maxBytes,
        now,
        now,
        checked.slot_id
      ),
      env.DB.prepare(
        `UPDATE jobs SET
           status = 'completed',
           phone_enc = NULL,
           code_enc = NULL,
           password_enc = NULL,
           error_code = NULL,
           error_message = NULL,
           detail_json = ?,
           updated_at = ?
         WHERE id = ?`
      ).bind(
        JSON.stringify({
          ...detail,
          tg_user_id: body?.tg_user_id !== undefined ? String(body.tg_user_id) : null,
          tg_username: body?.tg_username ? String(body.tg_username).replace(/^@/, '') : null,
          is_premium: Boolean(body?.is_premium),
          max_upload_bytes: maxBytes,
        }),
        now,
        jobId
      ),
    ]);

    return json({ ok: true, slot_id: checked.slot_id, status: 'completed' });
  }

  // POST /api/jobs/login/:id/fail -> records clean error & wipes all ephemeral secrets
  if (action === 'fail' && method === 'POST') {
    const body = await readJson<{ error_code?: string; error_message?: string; flood_wait_sec?: number }>(req);
    const now = nowSec();
    const errCode = String(body?.error_code || 'LOGIN_FAILED').slice(0, 64);
    const errMsg = String(body?.error_message || 'Telegram login failed.').slice(0, 300);

    await env.DB.prepare(
      `UPDATE jobs SET
         status = 'failed',
         phone_enc = NULL,
         code_enc = NULL,
         password_enc = NULL,
         error_code = ?,
         error_message = ?,
         updated_at = ?
       WHERE id = ?`
    )
      .bind(errCode, errMsg, now, jobId)
      .run();

    if (checked.slot_id) {
      const floodUntil =
        body?.flood_wait_sec && Number(body.flood_wait_sec) > 0
          ? now + Math.ceil(Number(body.flood_wait_sec)) + 5
          : 0;
      await env.DB.prepare(
        `UPDATE slots SET
           status = CASE WHEN session_enc IS NULL THEN 'error' ELSE 'connected' END,
           last_error = ?,
           flood_wait_until = CASE WHEN ? > flood_wait_until THEN ? ELSE flood_wait_until END,
           flood_wait_reason = CASE WHEN ? > 0 THEN ? ELSE flood_wait_reason END,
           updated_at = ?
         WHERE id = ?`
      )
        .bind(errMsg, floodUntil, floodUntil, floodUntil, errCode, now, checked.slot_id)
        .run();
    }

    return json({ ok: true, status: 'failed', error_code: errCode });
  }

  return null;
}
