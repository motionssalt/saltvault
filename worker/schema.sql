-- SaltVault D1 Schema (Round 2 — zero file index in D1!)
-- D1 keeps ONLY slots, encrypted sessions, leases, API keys, channel list, jobs, and rate limits.
-- File names, paths, tags, sizes, and SHA-256 live inside each Telegram channel's pinned index.json + SV1| captions.
-- SAFE: Uses CREATE TABLE IF NOT EXISTS / INSERT OR IGNORE; never drops existing slot session rows.

CREATE TABLE IF NOT EXISTS slots (
  id TEXT PRIMARY KEY,                      -- e.g., slot-1, slot-2, slot-3
  label TEXT NOT NULL,                      -- human label shown on /connect & Android app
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

INSERT OR IGNORE INTO slots (id, label, status, safety_cooldown_sec, updated_at) VALUES
  ('slot-1', 'Slot 1 (Primary)', 'empty', 60, strftime('%s','now')),
  ('slot-2', 'Slot 2 (Parallel)', 'empty', 60, strftime('%s','now')),
  ('slot-3', 'Slot 3 (Backup)', 'empty', 60, strftime('%s','now'));

CREATE TABLE IF NOT EXISTS spaces (
  id TEXT PRIMARY KEY,
  slug TEXT NOT NULL UNIQUE,                -- normalized lowercase tool slug e.g. 'clip-tool'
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

CREATE TABLE IF NOT EXISTS api_keys (
  id TEXT PRIMARY KEY,
  label TEXT NOT NULL,
  key_prefix TEXT NOT NULL,                 -- safe display prefix e.g. sv_ab12cd34
  key_hash TEXT NOT NULL UNIQUE,            -- SHA-256(raw_key)
  key_enc TEXT,                             -- AES-256-GCM encrypted raw key (admin reveal)
  allowed_spaces_json TEXT,                 -- JSON array of allowed tool channel slugs (1 tool per key by default)
  quota_bytes INTEGER,                      -- optional advisory quota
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
  kind TEXT NOT NULL,                       -- login | test
  slot_id TEXT,
  status TEXT NOT NULL,
  job_token_hash TEXT,
  gh_run_id TEXT,
  phone_enc TEXT,
  code_enc TEXT,
  password_enc TEXT,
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
