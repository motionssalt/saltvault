# SaltVault: build prompt (MOTIONSALT)

## STEP 0: CREDENTIALS (redacted in repository)
```
GITHUB_OWNER          = motionssalt
GITHUB_PAT            = <REDACTED_IN_SECRETS>
CLOUDFLARE_API_TOKEN  = <REDACTED_IN_SECRETS>
CLOUDFLARE_ACCOUNT_ID = <REDACTED_IN_SECRETS>
TELEGRAM_API_ID       = <REDACTED_IN_SECRETS>
TELEGRAM_API_HASH     = <REDACTED_IN_SECRETS>
ADMIN_PASSWORD        = <REDACTED_IN_SECRETS>
```
Authorization: credentials belong to Victor and are stored exclusively as GitHub Actions / Cloudflare Worker secrets. Never committed, logged, or placed in BUILD_STATE.json.

## Summary of Requirements & Queue
- Repo: `motionssalt/saltvault` (private).
- Host frontend placeholder: `host-frontend/index.html`.
- Architecture: MTProto user account (second Telegram account), NO bots, no splitting files ≤ live account limit (2 GB free / 4 GB Premium). Cloudflare Worker + D1 control plane only (file bytes never pass through Worker). Client (Telethon) transfers directly over MTProto with parallel chunk transfer on one session. Session slots (start with 3) stored encrypted in D1, leased exclusively with heartbeat + expiry cooldown delay. GitHub Actions runs interactive login job and tests.
- **Q1. Scaffold and deploy**: Repo, BUILD_STATE.json, docs, D1 schema, Worker deployed from GitHub Actions. Done when live `/api/health` responds.
- **Q2. Connect page and Telegram login**: Admin-password protected, mobile-first. Pick slot, enter phone, Worker triggers GHA job that requests code and waits with timeout, enter code and optional 2FA password on same page, job signs in and stores encrypted session in D1. No code/password/session in logs, commits, artifacts, or workflow inputs. Per-slot status, re-login, logout.
- **Q3. Slots and spaces**: Lease, heartbeat, release, expiry + cooldown. `ensure-space <name>` (race-safe: two simultaneous requests make one channel) and attach existing channel/group. Honour `FLOOD_WAIT`. Cap new channels per day (default 5).
- **Q4. File index and transfer**: Upload, list, search (name, tags, space), metadata, download, delete. Message ID(s), size, SHA-256. Resume where Telegram allows. File listed only when complete. Verify checksums. Stream from disk. Per-tool hashed, revocable API keys.
- **Q5. Client and CLI**: `ensure-space`, `put`, `get`, `ls`, `search`, `rm` as small Python package for Termux, GHA, Colab. Mocked 1 GB round-trip test before login; real 1 GB benchmark pending Victor's login.
- **Q6. Library page**: Admin-protected, mobile-first. Browse, search, sizes, tags, delete requests, API keys, slots. Do NOT stream files through Worker. "Open in Telegram" link (`t.me/c/...`) for native phone download. Browser tests with screenshots saved in repo.
- **Q7. Agent guide**: `docs/USING_SALTVAULT.md` copy-paste guide for any future AI or tool.
