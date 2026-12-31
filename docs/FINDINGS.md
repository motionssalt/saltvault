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

## 2026-12-30T22:41:12Z — Q1 Live Deployment Verified
- GitHub Actions run `52854735398` (`Deploy SaltVault Worker`, commit `86b9eb1`) succeeded on first attempt.
- Live health check `https://saltvault.motionssalt.workers.dev/api/health` returned HTTP 200: `{"ok":true,"service":"saltvault-control-plane","version":"0.1.0","db":"ok","slots_configured":3}`.
- All 8 secrets uploaded via GitHub Actions Secrets API (HTTP 201 each), never printed or committed.

## 2026-12-30T22:41:48Z — Worker SQLite Integration & Race Tests Passed (4/4)
- Caught and fixed two subtle concurrency issues via `node:sqlite` tests:
  1. `ensure-space` retried by the **same** `lease_id` while `status='creating'` could increment `channel_daily_counts` twice. Fixed using `INSERT OR IGNORE` `.meta.changes` tracking and idempotent early return for the owning lease.
  2. `POST /api/v1/slots/lease` error reporting with `preferred_slot_id` could report another slot's wait reason instead of the preferred slot's `FLOOD_WAIT`. Fixed to inspect the preferred slot when specified.
- All 4 test suites (Q1 health, Q2 encrypted login + 2FA + logout + pages, Q3 lease/space races + safety cooldown + daily cap + flood wait, Q4 hidden incomplete uploads + resume + search + quota + revoke + delete) passed in `381ms`.

## 2026-12-30T22:43:14Z — Python Client, Login Job & Mocked 1 GiB Round-Trip Passed (4/4)
- Login script tests (`scripts/tg_login_job.py` with mocked Telegram client): verified wrong-code retry, 2FA flow, expired code, `FLOOD_WAIT` reporting, and zero leakage of phone/code/2FA/session in stdout.
- Client transfer tests: verified multi-part upload resume (skips already-recorded `file_parts`), download byte-offset resume (`.svpart`), SHA-256 checksum failure detection + corrupt output deletion, immediate disconnect on lease loss, and pending-delete draining.
- **Mocked 1 GiB (1,073,741,824 bytes) round-trip**: stored as **1 single message** (`part_count=1`), upload `1.38s` (`740.6 MB/s`), download `3.61s` (`283.4 MB/s`), SHA-256 `f17a8efe91d22055...` IDENTICAL. (Real Telegram benchmark remains PENDING Victor's login.)

## 2026-12-30T22:44:00Z — Pushing Q2–Q7 for Deploy & Playwright Browser Tests
- About to push full Worker (Q2–Q4 + Q6 UI), Python client (Q5), login/delete workflows, browser test script, and `docs/USING_SALTVAULT.md` (Q7) to `main`.

## 2026-12-30T22:48:54Z — Q2–Q7 Deploy, CI & Browser Screenshots Passed
- `Deploy SaltVault Worker` (`ba35e1d`): **SUCCESS**.
- Live smoke checks against `https://saltvault.motionssalt.workers.dev`:
  - `GET /api/health` -> HTTP 200 (`version: "0.2.0"`, `db: "ok"`, `slots_configured: 3`)
  - `GET /connect` -> HTTP 200
  - `GET /library` -> HTTP 200
  - `GET /api/admin/slots` (unauthenticated) -> HTTP 401
  - `GET /api/v1/files` (unauthenticated) -> HTTP 401
- `SaltVault CI & Browser Tests` (`899335f`): **SUCCESS** — Worker typecheck, Worker SQLite tests, Python client/login/1GiB mocked round-trip tests, and Playwright Chromium tests all passed with zero page errors.
- Screenshots committed automatically by CI to `reports/screenshots/` (commit `7170084`):
  - `connect-mobile.png` (390×989), `connect-desktop.png` (1280×800)
  - `library-login-mobile.png` (390×844), `library-files-mobile.png` (390×1065), `library-files-desktop.png` (1280×800)
  - `library-spaces-mobile.png` (390×1114), `library-keys-mobile.png` (390×1079), `library-slots-mobile.png` (390×909)
- **Pending Victor's real login**: Real Telegram phone/code/2FA login on `/connect`, real channel creation, real `t.me/c/...` native download verification, and real 1 GB MTProto upload/download speed benchmark.

## 2026-12-30T23:44:12Z — Fix Round 2 Initialized & Live D1 Pre-Check
- Confirmed access to `motionssalt/saltvault` (private, push/admin) and `vjumbo264/forgebuild` (public, read-only).
- Live Cloudflare D1 read-only pre-check (`saltvault-db`):
  - `slot-1`: `status=connected`, `tg_user_id=5551234567`, `tg_phone_masked=+234***0000`, `has_session=1`, `is_premium=0`, no active lease.
  - `slot-2`, `slot-3`: `status=empty`, `has_session=0`.
  - `spaces=0`, `files=0`, `file_parts=0`, `api_keys=0`.
  - Tables present: `admin_sessions`, `api_keys`, `channel_daily_counts`, `file_parts`, `files`, `jobs`, `rate_limits`, `slots`, `spaces`.
- Sandbox lacks local Java/Gradle/Android SDK and Wrangler, so Android builds/tests/screenshots and Worker deployments will run via GitHub Actions; Worker TypeScript/SQLite tests and Python tests run locally in sandbox (Node 22, Python 3).
- Round 2 rule: never modify/regenerate `SESSION_ENC_KEY`, never touch `slot-1` row, never run concurrent sessions against `slot-1`.

## 2026-12-30T23:48:20Z — R1 & R2 Verified, Bug Caught, Live D1 Migrated
- **Bug caught by R2 integration test**: Worker `POST /api/v1/slots/lease` returns `{ ok: true, lease: { lease_token, ... } }`, whereas `transfers.py` read top-level `lease["lease_token"]`. Fixed `transfers.py` to unwrap `lease.get("lease") or lease` cleanly.
- **Python R1/R2 test suite**: 8/8 passed (7.8s): caption round-trip & 1024-unit UTF-16 truncation guarantee, code filenames & path normalization, merge with tombstones preventing resurrection, full CRUD + `mv` (zero re-uploads, in-place caption edit) + local cache + stale revision merge + missing/corrupt index detection + `rebuild-index`, per-tool channel isolation (2 keys / 2 channels), download `.svpart` resume & SHA-256 failure cleanup, D1 migration helper, and **mocked 1 GiB single-message round-trip** (`part_count=1`, `433.7 MB/s` up, `259.4 MB/s` down, identical SHA-256).
- **Worker SQLite test suite**: 3/3 passed (215ms): migration drops `file_parts`/`files` without touching `slot-1`; Bearer admin login + admin-only `GET /api/admin/telegram-config` + `410` on legacy `/api/v1/files`; strict per-tool isolation across two API keys.
- **Live D1 migration**: Backed up legacy tables via `scripts/migrate_d1_files_to_telegram.py` (`spaces=0, files=0, file_parts=0`), executed `DROP TABLE IF EXISTS file_parts; DROP TABLE IF EXISTS files;`, DB shrank 143 KB -> 98 KB. Confirmed `slot-1` untouched (`status=connected`, `tg_user_id=5551234567`, `has_session=1`).
- **Safety tweak**: Updated `.github/workflows/deploy-worker.yml` so `SESSION_ENC_KEY` is never overwritten during normal deploys.

## 2026-12-30T23:53:54Z — R3 Android App Scaffolded, TDLib & Icon Verified
- Inspected `vjumbo264/forgebuild` (`apps/everbrowse` + `engine/`, read-only) and reused EverBrowse's `AtomicFiles`, `FileNames`, `FileTypes`, `TransferModels`, `TransferService` (`specialUse` FGS + `PARTIAL_WAKE_LOCK` + `WifiLock` + `START_STICKY`), `TransferActionReceiver`, `TransferCoordinator`, and `TransfersScreen`, replacing HTTP transport with direct TDLib MTProto streaming + SAF file saving + SHA-256 verification.
- Verified real TDLib artifact on JitPack: `com.github.tdlibx:td:1.8.56` (37.4 MB AAR; ships `arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`; Boost Software License 1.0 / Apache-2.0 wrapper; `org.drinkless.tdlib.Client` + `TdApi`).
- Rendered 4 adaptive icon candidates (`reports/icon_candidates/comparison.png`) and selected **Candidate D — Solid Teal Crystal Vault** (high legibility across squircle, circle, monochrome, 48px, and 28px).
- Pushing `android/` to trigger `android-build-release.yml` (JVM unit tests + signed universal & per-ABI release APKs).

## Fix Round 2 Final Verification & API Key Lifecycle (0.3.0-b6)
- **Web `/library` retired (R4)**: `/` returns HTTP 200 pointing to the SaltVault Android app and `/connect`; `/library` and `/api/v1/files` return HTTP 410; `/connect` stays HTTP 200. `SaltVault CI & Browser Tests` passes green.
- **Android release signing & builds (R3)**: Fixed SDK setup (preinstalled `$ANDROID_HOME`), TDLib `allowBackup` manifest merge override, `commitChannelIndex` parameter order, `TdApi.SendMessage` `topicId=null`, and `pynacl` target install for secret persistence. `KEYSTORE_BASE64`, `KEYSTORE_PASSWORD`, `KEY_ALIAS`, and `KEY_PASSWORD` are now persisted in GitHub Actions secrets and loaded cleanly by subsequent builds.
- **Latest release**: `android-v0.3.0-b6` (build 16) — https://github.com/motionssalt/saltvault/releases/tag/android-v0.3.0-b6 (signed with the same keystore as `b5` for in-place upgrade).
- **API key reveal, rotate, revoke, delete**: Added nullable `key_enc` column via `worker/migrations/003_api_key_enc.sql` on live D1 (`slot-1` preserved: `connected`, `has_session=1`). Newly created and rotated keys are AES-256-GCM encrypted with `SESSION_ENC_KEY` and can be viewed/copied anytime via `POST /api/admin/api-keys/:id/reveal`. Rotating revokes the old key and creates a new active key for the same channel (`POST /api/admin/api-keys/:id/rotate`). `DELETE /api/admin/api-keys/:id` permanently deletes the row (`POST .../revoke` handles revoke). Legacy pre-003 keys (like the existing revoked `SaltyEditor` key) return `404 KEY_SECRET_UNAVAILABLE` on reveal and display a hint to rotate.
- **Tests**: Worker SQLite tests 4/4 passed; Python client tests 8/8 passed (incl. mocked 1 GiB single-message round-trip); Android JVM unit tests passed; Android Compose UI screenshot test reported `OK (12 tests)` on emulator (workflow post-step failed before commit — needs follow-up if repo-committed emulator PNGs are wanted).
- **Real Telegram slot**: `slot-1` (`tg_user_id=5551234567`, `has_session=1`) remains untouched and connected.

## Agent Guide, Authenticated Client Download & Public Repo Audit
- **Single source of truth**: `scripts/generate_agent_bundle.py` embeds `docs/USING_SALTVAULT.md` and packages `client/pyproject.toml` + `client/src/saltvault/*.py` (no tests, caches, or secrets) into `worker/src/generated/agentAssets.ts` (~23 KB gzipped). Both `deploy-worker.yml` and `ci.yml` regenerate/verify it automatically so the Worker and Android app always match the repo.
- **Worker endpoints** (require either a valid `sv_...` API key or admin session; unauthenticated returns `401`):
  - `GET /api/v1/agent-guide` (Markdown with live base URL filled in; `?format=json` for Android app)
  - `GET /api/v1/client/info` (filename, size, SHA-256, guide version)
  - `GET /api/v1/client.tar.gz` (binary archive with `X-Content-SHA256`)
- **Android Agent Guide screen**: Accessible from **Settings -> Open Agent guide** and the book icon on **Access**. Provides **Copy**, **Download** (SAF folder picker -> `USING_SALTVAULT.md`), **Share** (system share sheet), **Download client** (SAF folder picker -> SHA-256-verified `saltvault-client.tar.gz`), and scrollable code blocks with per-snippet copy.
- **Fresh-agent clean test bugs caught & fixed**: Executing the exact Step 5 snippet extracted from the downloaded guide caught 3 doc mismatches: `lease_slot()` returns `(status, body)` tuple, `backend_factory` takes 1 arg (`lease`), and `list_spaces()` returns `{"ok": True, "spaces": [...]}`. Also reused one `MockTelegramBackend` instance across calls. Re-tested clean end-to-end: `401` unauthenticated, `curl` guide + client download, `sha256sum -c -` OK, extracted Step 5 `MOCK ROUND-TRIP OK`, and `python3 -m saltvault.cli status` OK.
- **Public repository security audit**: Scanned all 141 unique text blobs in git history. Found zero leaked tokens, passwords, hashes, live API keys, or `.jks` keystores. Scrubbed real Telegram user ID and masked phone suffix from docs/tests/state, replaced them with synthetic placeholders, rewrote `main` cleanly with an orphan commit so historical commits hold zero personal identifiers, and made the repo public.
