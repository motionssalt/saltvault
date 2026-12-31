-- SaltVault Round 2 Migration: remove file index tables from D1.
-- File index now lives inside each Telegram channel (pinned index.json + SV1| captions).
-- SAFE: Does NOT touch slots, admin_sessions, api_keys, spaces, channel_daily_counts, jobs, or rate_limits.
DROP TABLE IF EXISTS file_parts;
DROP TABLE IF EXISTS files;
