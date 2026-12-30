-- SaltVault D1 Schema (SQLite / Cloudflare D1)
-- Never store plaintext sessions, login codes, 2FA passwords, API keys, or admin passwords.

CREATE TABLE IF NOT EXISTS slots (
  id TEXT PRIMARY KEY,                      -- e.g., slot-1, slot-2, slot-3
  label TEXT NOT NULL,                      -- human label shown on /connect & /library
  status TEXT NOT NULL DEFAULT 'empty',     -- empty | logging_in | connected | error | logged_out
  session_enc TEXT,                         -- AES-256-GCM encrypted Telethon StringSession
  tg_user_id TEXT,                          -- Telegram user id (non-secret metadata)
  tg_username TEXT,                         -- optional @username
  tg_phone_masked TEXT,                     -- e.g., +234***7890
  is_premium INTEGER NOT NULL DEFAULT 0,    -- 0 free (2GB limit), 1 premium (4GB limit)
  max_upload_bytes INTEGER NOT NULL DEFAULT 2097152000,
  last_error TEXT,
  last_login_at INTEGER,
  -- Lease fields (strict single-holder guarantee)
  lease_token_hash TEXT,                    -- SHA-256(lease_token)
  lease_id TEXT,                            -- opaque id for safe referencing in spaces
  lease_holder_key_id TEXT,                 -- api_keys.id or 'job:<id>'
  lease_holder_label TEXT,                  -- friendly tool label
  leased_at INTEGER,
  lease_expires_at INTEGER,
  last_released_at INTEGER NOT NULL DEFAULT 0,
  cooldown_until INTEGER NOT NULL DEFAULT 0,
  safety_cooldown_sec INTEGER NOT NULL DEFAULT 60,
  flood_wait_until INTEGER NOT NULL DEFAULT 0,
  flood_wait_reason TEXT,
  updated_at INTEGER NOT NULL
);

-- Seed 3 default slots idempotently
INSERT OR IGNORE INTO slots (id, label, status, safety_cooldown_sec, updated_at) VALUES
  ('slot-1', 'Slot 1 (Primary)', 'empty', 60, strftime('%s','now')),
  ('slot-2', 'Slot 2 (Parallel)', 'empty', 60, strftime('%s','now')),
  ('slot-3', 'Slot 3 (Backup)', 'empty', 60, strftime('%s','now'));

CREATE TABLE IF NOT EXISTS spaces (
  id TEXT PRIMARY KEY,
  slug TEXT NOT NULL UNIQUE,                -- normalized lowercase slug e.g. 'renders'
  name TEXT NOT NULL,                       -- display name
  status TEXT NOT NULL DEFAULT 'creating',  -- creating | ready | error
  tg_channel_id TEXT UNIQUE,                -- bare positive internal channel id (for t.me/c/<id>/<msg>)
  tg_access_hash TEXT,                      -- optional MTProto access hash metadata
  tg_title TEXT,                            -- Telegram channel title
  tg_kind TEXT NOT NULL DEFAULT 'channel',  -- channel | supergroup | group
  creating_lease_id TEXT,
  creating_expires_at INTEGER,
  last_error TEXT,
  created_by_key_id TEXT,
  attached_existing INTEGER NOT NULL DEFAULT 0,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS channel_daily_counts (
  day_utc TEXT PRIMARY KEY,                 -- YYYY-MM-DD
  created_count INTEGER NOT NULL DEFAULT 0,
  updated_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS files (
  id TEXT PRIMARY KEY,
  space_id TEXT NOT NULL,
  name TEXT NOT NULL,                       -- readable filename
  relative_path TEXT,                       -- optional logical path within space
  caption TEXT,                             -- readable caption posted in Telegram
  mime_type TEXT,
  total_size INTEGER NOT NULL,
  sha256 TEXT NOT NULL,                     -- lowercase hex SHA-256 of whole file
  part_count INTEGER NOT NULL DEFAULT 1,
  max_part_bytes INTEGER NOT NULL,
  tags_json TEXT NOT NULL DEFAULT '[]',     -- JSON array of normalized tags
  metadata_json TEXT NOT NULL DEFAULT '{}', -- arbitrary client metadata
  status TEXT NOT NULL DEFAULT 'uploading', -- uploading | ready | delete_requested | deleted | failed
  created_by_key_id TEXT,
  upload_lease_id TEXT,
  upload_resume_state_json TEXT,            -- non-secret metadata for resume coordination
  tg_channel_id TEXT,                       -- denormalized for fast t.me/c link rendering
  first_tg_message_id INTEGER,              -- message id of part 0 (primary t.me/c link)
  delete_requested_at INTEGER,
  delete_requested_by TEXT,
  deleted_at INTEGER,
  last_error TEXT,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL,
  FOREIGN KEY (space_id) REFERENCES spaces(id)
);

CREATE INDEX IF NOT EXISTS idx_files_space_status ON files(space_id, status);
CREATE INDEX IF NOT EXISTS idx_files_status_created ON files(status, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_files_name ON files(name);
CREATE INDEX IF NOT EXISTS idx_files_sha256 ON files(sha256);

CREATE TABLE IF NOT EXISTS file_parts (
  id TEXT PRIMARY KEY,
  file_id TEXT NOT NULL,
  part_index INTEGER NOT NULL,              -- 0..N-1
  byte_offset INTEGER NOT NULL,
  byte_size INTEGER NOT NULL,
  sha256 TEXT NOT NULL,
  tg_channel_id TEXT NOT NULL,
  tg_message_id INTEGER NOT NULL,
  tg_file_name TEXT,
  uploaded_at INTEGER NOT NULL,
  UNIQUE(file_id, part_index),
  FOREIGN KEY (file_id) REFERENCES files(id) ON DELETE CASCADE
);

CREATE INDEX IF NOT EXISTS idx_file_parts_file ON file_parts(file_id, part_index);

CREATE TABLE IF NOT EXISTS api_keys (
  id TEXT PRIMARY KEY,
  label TEXT NOT NULL,
  key_prefix TEXT NOT NULL,                 -- safe display prefix e.g. sv_ab12cd34
  key_hash TEXT NOT NULL UNIQUE,            -- SHA-256(raw_key)
  allowed_spaces_json TEXT,                 -- NULL = all spaces; JSON array of slugs/ids
  quota_bytes INTEGER,                      -- NULL = unlimited (enforced by client + index)
  created_at INTEGER NOT NULL,
  last_used_at INTEGER,
  revoked_at INTEGER
);

CREATE TABLE IF NOT EXISTS admin_sessions (
  token_hash TEXT PRIMARY KEY,
  created_at INTEGER NOT NULL,
  expires_at INTEGER NOT NULL
);

CREATE TABLE IF NOT EXISTS jobs (
  id TEXT PRIMARY KEY,
  kind TEXT NOT NULL,                       -- login | delete | test
  slot_id TEXT,
  status TEXT NOT NULL,                     -- queued | starting | requesting_code | awaiting_code | verifying_code | awaiting_2fa | verifying_2fa | completed | failed | expired | cancelled
  job_token_hash TEXT,                      -- SHA-256(HMAC(JOB_AUTH_SECRET, job_id))
  gh_run_id TEXT,
  -- Encrypted ephemeral credentials (WIPED immediately once consumed/finished/expired)
  phone_enc TEXT,
  code_enc TEXT,
  password_enc TEXT,
  -- Non-secret state metadata
  error_code TEXT,
  error_message TEXT,
  detail_json TEXT NOT NULL DEFAULT '{}',
  expires_at INTEGER NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_jobs_kind_slot ON jobs(kind, slot_id, created_at DESC);
CREATE INDEX IF NOT EXISTS idx_jobs_status ON jobs(status, expires_at);

CREATE TABLE IF NOT EXISTS rate_limits (
  bucket_key TEXT PRIMARY KEY,
  hits INTEGER NOT NULL DEFAULT 0,
  window_start INTEGER NOT NULL
);
