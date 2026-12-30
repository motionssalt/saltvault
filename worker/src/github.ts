import type { Env } from './types';

export interface DispatchResult {
  ok: boolean;
  status: number;
  error?: string;
}

/**
 * Triggers a GitHub Actions workflow_dispatch with ONLY the opaque job_id.
 * Never pass phone numbers, codes, passwords, or sessions in workflow inputs.
 */
export async function dispatchLoginWorkflow(env: Env, jobId: string): Promise<DispatchResult> {
  if (!env.GH_DISPATCH_TOKEN) {
    return { ok: false, status: 500, error: 'GH_DISPATCH_TOKEN secret is not configured' };
  }
  const owner = env.GITHUB_OWNER || 'motionssalt';
  const repo = env.GITHUB_REPO || 'saltvault';
  const workflow = env.LOGIN_WORKFLOW_FILE || 'telegram-login.yml';

  const url = `https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repo)}/actions/workflows/${encodeURIComponent(workflow)}/dispatches`;

  const res = await fetch(url, {
    method: 'POST',
    headers: {
      Authorization: `Bearer ${env.GH_DISPATCH_TOKEN}`,
      Accept: 'application/vnd.github+json',
      'Content-Type': 'application/json',
      'User-Agent': 'saltvault-worker',
      'X-GitHub-Api-Version': '2022-11-28',
    },
    body: JSON.stringify({
      ref: 'main',
      inputs: {
        job_id: jobId,
      },
    }),
  });

  if (res.status === 204 || res.status === 200 || res.status === 201) {
    return { ok: true, status: res.status };
  }
  const text = await res.text();
  return {
    ok: false,
    status: res.status,
    error: `GitHub dispatch failed (HTTP ${res.status}): ${text.slice(0, 240)}`,
  };
}
