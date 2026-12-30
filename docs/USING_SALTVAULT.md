# Using SaltVault (Round 2 Agent & Tool Guide)

SaltVault is MOTIONSALT's permanent private file storage backed by Telegram MTProto user sessions (no bots, no file splitting below Telegram's live limit: 2 GB free / 4 GB Premium).

## Architecture (Round 2)
- **Control plane**: `https://saltvault.motionssalt.workers.dev` (Cloudflare Worker + D1). Stores ONLY login slots, encrypted sessions, leases, API keys, and the channel list. **Zero file rows live in D1 and zero file bytes pass through the Worker.**
- **One channel per tool**: Every tool API key belongs to its own private Telegram channel (auto-created on first `put` or `ensure-space`). Tools cannot read each other's channels through the client.
- **Telegram-resident index**: Each channel holds a pinned `index.json` document (v1) plus compact `SV1|{...}` captions on every file message (`sv_<id>.<ext>` code filenames). See `docs/INDEX_FORMAT.md`.

## Requirements for any tool / agent
1. `SALTVAULT_URL` = `https://saltvault.motionssalt.workers.dev` (default)
2. `SALTVAULT_API_KEY` = `sv_...` (created once inside the SaltVault Android app -> API Keys, scoped to this tool)
3. `TELEGRAM_API_ID` & `TELEGRAM_API_HASH` (same account credentials as SaltVault Worker)
4. Python 3.10+ with `telethon` (`pip install telethon`) — works in Android Termux, Colab, and GitHub Actions.

Install the client from this repo:
```bash
pip install ./client
```

## CLI Commands (copy-paste ready)

```bash
export SALTVAULT_API_KEY="sv_..."
export TELEGRAM_API_ID="..."
export TELEGRAM_API_HASH="..."

# Check slots and your tool's channel
saltvault status

# Auto-create or reuse this tool's private channel
saltvault ensure-space

# Upload a file (creates channel automatically on first use; stores as 1 message <= 2 GB)
saltvault put ./render.mp4 --folder /renders/2026 --tag final --tag 4k --note "Episode 4"

# List folders and files from the pinned Telegram index.json (cached locally for 60s)
saltvault ls --folder /renders/2026
saltvault ls --recursive --refresh

# Search locally (name, path, id, note, tags)
saltvault search "episode" --tag final

# Download with SHA-256 verification and automatic .svpart byte-offset resume
saltvault get f_8f3a1c9d2e4b6a7c ./out.mp4

# Rename, move, or retag WITHOUT re-uploading bytes (edits caption + index.json)
saltvault mv f_8f3a1c9d2e4b6a7c --name episode-04-final.mp4 --folder /archive --tag shipped

# Create an empty logical folder
saltvault mkdir /raw/b-roll

# Delete from Telegram and record tombstone in index.json
saltvault rm f_8f3a1c9d2e4b6a7c

# Rebuild pinned index.json from SV1| message captions if missing or corrupted
saltvault rebuild-index
```

## Python Usage

```python
from saltvault import SaltVaultClient, SaltVaultConfig

cfg = SaltVaultConfig.from_env()
client = SaltVaultClient(cfg)

res = client.put("./clip.mp4", folder="/clips", tags=["raw"])
file_id = res["file"]["id"]

listing = client.ls(folder="/clips")
hits = client.search("clip", tag="raw")

client.mv(file_id, new_folder="/finals", new_name="clip-final.mp4")
client.get(file_id, "./downloaded.mp4")
client.rm(file_id)
```

## Key Limits & Error Codes
- `FORBIDDEN_SPACE` (403): API key is scoped to a different tool channel.
- `LEASE_LOST` (409): Slot lease expired or was revoked — client disconnects immediately to prevent `AUTH_KEY_DUPLICATED`.
- `FLOOD_WAIT` (429): Telegram requested backoff (`retry_after_sec`). Always honour it; never tight-loop.
- `DAILY_CHANNEL_CAP_REACHED` (429): Default 5 new channels/day UTC. Reuse existing channel or attach one.
- `CHECKSUM_MISMATCH`: Downloaded bytes failed SHA-256; partial/corrupt output is deleted automatically.
- `FILE_INDEX_MOVED_TO_TELEGRAM` (410): Returned by legacy `/api/v1/files/*` endpoints removed in Round 2.
- **Safety cooldown**: After a lease is released (5s) or expires (60s), another client waits briefly before leasing that slot to prevent Telegram `AUTH_KEY_DUPLICATED`.
- **Heartbeats**: Default lease TTL is 300s with 120s heartbeats to keep D1 writes minimal.
