# SaltVault Findings & Engineering Log (Append-Only)

## 2026-12-30T22:37:00Z — Initial Discovery & Credential Verification
- **GitHub**: Authenticated as `motionssalt` (HTTP 200). `motionssalt/saltvault` returned 404 initially; created it as a **private** repo via `POST /user/repos` (HTTP 201, `default_branch: main`).
- **GitHub Actions Secrets API**: `GET /repos/motionssalt/saltvault/actions/secrets/public-key` returned HTTP 200, confirming the fine-grained PAT can write Actions secrets.
- **Cloudflare**: Verified account subdomain `motionssalt` (`*.motionssalt.workers.dev`, HTTP 200). Listed existing D1 databases (`storyforge-db`, `salt-relay-db`). Created new D1 database `saltvault-db` (UUID `31ffcdfb-ddaa-463d-9330-373914eafaa1`, HTTP 200).
- **Environment**: Sandbox has Node `v22.24.0` (with built-in `node:sqlite`), Python `3.11.2` (with built-in `sqlite3`), `git 2.34.1`, `curl`. No `pip3`, `pynacl`, `cryptography`, `gh`, or `wrangler` preinstalled locally; installed `libsodium-wrappers` into `/tmp/sv_tools` strictly for sealing GitHub Actions secrets locally.

## 2026-12-30T22:37:30Z — Official Telegram MTProto Limits & Terms Verification
- **File size limits (MTProto Client API, user accounts)**:
  - Free accounts: **2 GB** per file (enforced via `help.getAppConfig` -> `upload_max_fileparts_default`, typically 4000 parts × 512 KB = 2,097,152,000 bytes, ~2000 MiB). Note: exact 2,000 MiB (2,097,152,000 bytes) vs 2 GiB (2,147,483,648 bytes) MUST be queried live via `upload_max_fileparts_default * 524288`!
  - Telegram Premium accounts: **4 GB** per file (`upload_max_fileparts_premium`, typically 8000 parts × 512 KB = 4,194,304,000 bytes).
  - By contrast, the cloud Bot API limits uploads to 50 MB and downloads to 20 MB (self-hosted Bot API lifts to 2 GB). SaltVault strictly uses MTProto user accounts (no bots).
- **Upload protocol**:
  - `upload.saveFilePart` for files ≤ 10 MB; `upload.saveBigFilePart` for files > 10 MB.
  - Recommended max part size: **512 KB** (`524288` bytes). Part count must fit within `upload_max_fileparts_default` / `upload_max_fileparts_premium`.
  - Files exceeding the live account limit are split into deterministic parts (`part 0..N-1`), each uploaded as a single Telegram message and indexed in D1 `file_parts`.
- **Resume limits**:
  - *Upload resume*: MTProto allows re-sending missing `file_part` indices for an in-progress `file_id` **only temporarily** (Telegram expires unreferenced uploaded parts after roughly a day / undocumented TTL, and does not provide a server query API to list which parts arrived). Therefore, SaltVault tracks completed **whole message parts** (for split files > 2 GB) in D1 `file_parts` for permanent resume, AND saves local client checkpoint state (`file_id`, completed chunk indices) for short-window single-message upload resume, automatically restarting with a fresh `file_id` if Telegram rejects stale parts.
  - *Download resume*: MTProto `upload.getFile` supports arbitrary `offset` (aligned to 4 KB / 1 MB) and `limit`, so interrupted downloads resume reliably from any verified byte offset on disk!
- **Key safety & anti-abuse errors**:
  - `AUTH_KEY_DUPLICATED`: Triggered when the same session string/auth key is used simultaneously from two IPs/processes. Can invalidate/revoke the session. SaltVault prevents this via separate login slots (3 by default), exclusive D1-enforced leases, heartbeat renewal, and a mandatory **safety cooldown** (60s default) after lease expiry before any other client may acquire the slot.
  - `FLOOD_WAIT_X`: Must sleep for `X` seconds plus safety buffer — never tight-loop retry. SaltVault also tracks `cooldown_until` on the slot in D1 when a client reports a `FLOOD_WAIT` so other jobs don't hammer Telegram immediately.
  - **Channel creation limits**: Telegram flags rapid automated channel creation. SaltVault enforces a configurable daily cap (`MAX_NEW_CHANNELS_PER_DAY`, default `5`) in D1 atomically.
  - **User account ToS**: Automated spam, scraping, or messaging violates Telegram ToS. SaltVault uses the second account **exclusively** for managing its own private storage channels and files, never messaging users or joining public groups.
- **Note on Telegram links**:
  - Private channel message links follow `https://t.me/c/<internal_channel_id>/<message_id>`, where `<internal_channel_id>` is the bare positive integer channel ID without the `-100` Bot API prefix.
