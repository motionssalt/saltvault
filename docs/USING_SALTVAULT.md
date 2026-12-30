# Using SaltVault (Agent & Tool Guide)

> **Copy-paste everything inside the box below into any future AI agent, script, or tool that needs to store or fetch files in MOTIONSALT's SaltVault.**

---

## COPY-PASTE INSTRUCTIONS FOR AI AGENTS & TOOLS

You have access to **SaltVault**, MOTIONSALT's permanent private file storage built on a second Telegram user account (MTProto, **no bots**).

- **Control plane URL:** `https://saltvault.motionssalt.workers.dev`
- **Library page (human browse / keys / slots):** `https://saltvault.motionssalt.workers.dev/library`
- **Connect page (Telegram login / re-login):** `https://saltvault.motionssalt.workers.dev/connect`
- **Repo (private):** `motionssalt/saltvault`

### How to get credentials
1. Ask Victor to open `https://saltvault.motionssalt.workers.dev/library` → **API Keys** tab → **Generate Key**.
2. Save that key as `SALTVAULT_API_KEY` (it starts with `sv_` and is shown **only once**).
3. Also provide `TELEGRAM_API_ID` and `TELEGRAM_API_HASH` (from secrets / Victor's environment) on the machine running the transfer.
4. **Never** commit, print, or log `SALTVAULT_API_KEY`, `TELEGRAM_API_HASH`, or Telegram session strings.

### Install the client (Termux, Colab, GitHub Actions, Linux)
The client depends only on `telethon` and Python's standard library (no Rust/C build tools needed):
```bash
pip install "git+https://github.com/motionssalt/saltvault.git#subdirectory=client"
```
(Or inside a checkout of `motionssalt/saltvault`: `pip install ./client`.)

### Environment variables
```bash
export SALTVAULT_URL="https://saltvault.motionssalt.workers.dev"
export SALTVAULT_API_KEY="sv_..."
export TELEGRAM_API_ID="your_api_id"
export TELEGRAM_API_HASH="your_api_hash"
# Optional tuning:
export SALTVAULT_PARALLEL="4"        # parallel chunks on the ONE leased MTProto session (1-16)
export SALTVAULT_LEASE_TTL="120"     # lease TTL in seconds (auto-renewed by heartbeat)
export SALTVAULT_MAX_WAIT="300"      # how long to wait if all slots are busy
```

### CLI Commands (all output JSON to stdout)
```bash
# Check slot and space status (no secrets returned)
saltvault status

# Ensure a named private channel exists (race-safe: simultaneous calls make only 1 channel)
saltvault ensure-space renders

# Attach an existing private channel or group (does not count toward daily cap)
saltvault attach-space archive 2145678901 --kind channel

# Upload a file (<= 2 GB free / <= 4 GB Premium stored as ONE Telegram message; > limit split automatically)
saltvault put ./final_cut.mp4 --space renders --tag final --tag reel --caption "Episode 1 final cut"

# List ready files (incomplete uploads are never listed)
saltvault ls --space renders --limit 50

# Search by filename, caption, path, or tag
saltvault search "episode" --space renders --tag final

# Download a file by ID (streams to disk, resumes .svpart on interruption, verifies SHA-256)
saltvault get file_abc123 ./downloaded_cut.mp4

# Request deletion and remove message(s) from Telegram
saltvault rm file_abc123

# Drain any deletions requested by Victor from the /library web page
saltvault process-deletes
```

### Python API example
```python
from saltvault import SaltVaultConfig, SaltVaultClient, SaltVaultAPI

cfg = SaltVaultConfig.from_env()
client = SaltVaultClient(cfg)
api = SaltVaultAPI(cfg.base_url, cfg.api_key)

# Upload (automatically leases a slot, runs heartbeats, ensures space, streams file, verifies SHA-256, releases slot)
result = client.put("render.mp4", "renders", tags=["v1"])
file_id = result["file"]["id"]
tg_link = result["file"]["telegram_url"]  # https://t.me/c/<channel>/<msg>

# Search & download
hits = api.search_files(q="render", space="renders")
client.get(file_id, "restored.mp4")
```

### Hard Rules & Limits
- **Do NOT stream file bytes through the Cloudflare Worker.** Transfers happen directly between your machine and Telegram over MTProto.
- **No splitting under the live account limit:** Free accounts support **2 GB** per file (queried live via `help.getAppConfig` -> `upload_max_fileparts_default * 524288`, typically `2,097,152,000` bytes). Premium accounts support **4 GB**. Larger files split automatically into ordered Telegram messages tracked in `file_parts`.
- **Single-session leasing (`AUTH_KEY_DUPLICATED` safety):** A session slot can only be held by ONE client at a time. Always keep heartbeats active and disconnect immediately if you receive `409 LEASE_LOST`. Expired leases stay locked for a 60s safety cooldown before reuse.
- **Daily new-channel cap:** Maximum `5` new spaces/channels created per UTC day by default. Attaching an existing channel bypasses this cap.
- **Per-key space limits & quotas:** Enforced by the client and Worker index, **not** by Telegram.
- **Resume behaviour:**
  - *Multi-part uploads (> account limit):* Completed message parts are permanently tracked in D1 `file_parts` and skipped on retry.
  - *Single-message uploads:* Client saves local checkpoint state for short-window MTProto `file_id` resume; if Telegram expires unreferenced chunks, re-running `put` restarts cleanly.
  - *Downloads:* Resumes reliably from verified byte offset via `.svpart` sidecar files using MTProto `upload.getFile`.
- **Account safety:** Only use the leased session for SaltVault's private storage channels. Never send DMs or join public groups.

### Common Errors & Fixes
| Code | HTTP | Meaning & Action |
|---|---|---|
| `NO_CONNECTED_SLOTS` | 503 | No Telegram slots signed in yet. Victor must sign in at `/connect`. |
| `NO_FREE_SLOT` / `COOLDOWN` | 429 | All slots are leased or cooling down. Wait `retry_after_sec` and retry. |
| `FLOOD_WAIT` | 429 | Telegram rate-limited this slot. Honour `retry_after_sec`; never tight-loop retry. |
| `LEASE_LOST` | 409 | Lease expired or was revoked. Disconnect from Telegram immediately; re-lease to resume. |
| `DAILY_CHANNEL_CAP_REACHED` | 429 | Default 5 new channels/day limit hit. Wait until next UTC day or use `attach-space`. |
| `FORBIDDEN_SPACE` / `QUOTA_EXCEEDED` | 403 | API key is restricted to specific spaces or hit its quota. |
| `CHECKSUM_MISMATCH` | client | Downloaded bytes failed SHA-256 verification. Corrupt file was removed; retry `get`. |
| `UNAUTHORIZED` | 401 | API key missing, invalid, or revoked. Generate a new key in `/library`. |

### Control Plane REST Endpoints (Bearer `SALTVAULT_API_KEY`)
- `GET  /api/health` (public)
- `GET  /api/v1/slots/status`
- `POST /api/v1/slots/lease` · `/heartbeat` · `/flood-wait` · `/release`
- `GET  /api/v1/spaces` · `POST /api/v1/spaces/ensure` · `/register` · `/fail` · `/attach`
- `POST /api/v1/files/init` · `/:id/parts` · `/:id/complete` · `/:id/resume-state` · `/:id/confirm-delete`
- `GET  /api/v1/files` · `/search` · `/:id` · `/pending-deletes`
- `DELETE /api/v1/files/:id`

---

## Quick Verification Checklist (After Setting `SALTVAULT_API_KEY`)
1. `saltvault status` returns `ok: true` and lists at least 1 connected slot.
2. `saltvault ensure-space smoke-test` returns a ready channel ID.
3. `echo "hello saltvault" > /tmp/sv.txt && saltvault put /tmp/sv.txt --space smoke-test --tag test`
4. `saltvault ls --space smoke-test` shows `sv.txt` with a valid `https://t.me/c/...` link.
5. `saltvault get <file_id> /tmp/sv_out.txt && diff /tmp/sv.txt /tmp/sv_out.txt`
6. `saltvault rm <file_id>`
