export interface Env {
  DB: D1Database;
  ADMIN_PASSWORD: string;
  SESSION_ENC_KEY: string;
  JOB_AUTH_SECRET: string;
  GH_DISPATCH_TOKEN: string;
  TELEGRAM_API_ID?: string;
  TELEGRAM_API_HASH?: string;
  GITHUB_OWNER: string;
  GITHUB_REPO: string;
  LOGIN_WORKFLOW_FILE: string;
  MAX_NEW_CHANNELS_PER_DAY: string;
  DEFAULT_LEASE_TTL_SEC: string;
  DEFAULT_SAFETY_COOLDOWN_SEC: string;
  DEFAULT_CLEAN_RELEASE_COOLDOWN_SEC: string;
  LOGIN_JOB_TIMEOUT_SEC: string;
}

export interface ApiKeyRow {
  id: string;
  label: string;
  key_prefix: string;
  allowed_spaces_json: string | null;
  quota_bytes: number | null;
  created_at: number;
  last_used_at: number | null;
  revoked_at: number | null;
}

export interface SlotRow {
  id: string;
  label: string;
  status: string;
  session_enc: string | null;
  tg_user_id: string | null;
  tg_username: string | null;
  tg_phone_masked: string | null;
  is_premium: number;
  max_upload_bytes: number;
  last_error: string | null;
  last_login_at: number | null;
  lease_token_hash: string | null;
  lease_id: string | null;
  lease_holder_key_id: string | null;
  lease_holder_label: string | null;
  leased_at: number | null;
  lease_expires_at: number | null;
  last_released_at: number;
  cooldown_until: number;
  safety_cooldown_sec: number;
  flood_wait_until: number;
  flood_wait_reason: string | null;
  updated_at: number;
}
