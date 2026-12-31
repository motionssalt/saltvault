# Using SaltVault (Agent & Tool Guide)

- Live base URL: `{{SALTVAULT_URL}}`
- Guide version: `{{GUIDE_VERSION}}`
- Client bundle SHA-256: `{{CLIENT_SHA256}}`

SaltVault is MOTIONSALT's permanent private file storage backed by Telegram MTProto user sessions (no bots; each file up to Telegram's live limit — 2 GB free / 4 GB Premium — stays ONE Telegram message).

## How SaltVault Works

- **Control plane (`{{SALTVAULT_URL}}`)**: Cloudflare Worker + D1. Stores ONLY login slots, encrypted Telegram sessions, single-holder leases, API keys, and the channel list. **Zero file rows live in D1 and zero file bytes pass through the Worker.**
- **One channel per tool**: Every tool API key is scoped to its own private Telegram channel (created automatically on first `put` or `ensure-space`). A key cannot access another tool's channel.
- **Telegram-resident index (v1)**:
  - Each uploaded file uses a code filename (`sv_<id>.<ext>`) and a compact machine-readable caption `SV1|{...}` (within Telegram's 1024 UTF-16 code unit limit) holding id, real name, logical folder path, tags, size, SHA-256, and optional note.
  - Each channel keeps one pinned `index.json` document (caption `SVIDX1|{...}`) listing folders, files, Telegram message IDs, tombstones, and a monotonic revision number.
  - Clients cache `index.json` locally (default 60s) and search locally without hitting D1.
  - Renaming, moving, or retagging updates `index.json` and edits the message caption in place without re-uploading bytes.
  - If `index.json` is missing or damaged, `saltvault rebuild-index` reconstructs it by scanning `SV1|` captions in the channel.
- **Single-holder slot leases**: Only one client uses a Telegram session at a time (default lease TTL 300s, heartbeat every 120s, 5s clean-release cooldown, 60s expiry safety cooldown) to prevent `AUTH_KEY_DUPLICATED`.

## Requirements

1. **`SALTVAULT_URL`**: `{{SALTVAULT_URL}}`
2. **`SALTVAULT_API_KEY`**: Tool-scoped key (`sv_...`) generated in the SaltVault Android app (**Access -> API Keys**). Keep it in an environment variable or secret store — never commit or log it.
3. **`TELEGRAM_API_ID` & `TELEGRAM_API_HASH`**: Your Telegram app credentials from the same account used in SaltVault (needed for live MTProto transfers; not needed when running in mocked dry-run mode).
4. **Python 3.9+** with `curl` and `tar` (works on Linux, macOS, Android Termux, Google Colab, and GitHub Actions).

## Step 1: Download This Guide & the Client (Authenticated)

No repo access is required. Set your live base URL and API key, then download directly from the Worker:

```bash
export SALTVAULT_URL="{{SALTVAULT_URL}}"
export SALTVAULT_API_KEY="REPLACE_WITH_YOUR_TOOL_KEY"

# Optional: fetch the latest copy of this guide with the live base URL filled in
curl -fsSL -H "Authorization: Bearer ${SALTVAULT_API_KEY}" \
  "${SALTVAULT_URL}/api/v1/agent-guide" \
  -o USING_SALTVAULT.md

# Download the Python client archive (authenticated; returns 401 without a valid key or admin session)
curl -fsSL -D client.headers \
  -H "Authorization: Bearer ${SALTVAULT_API_KEY}" \
  "${SALTVAULT_URL}/api/v1/client.tar.gz" \
  -o saltvault-client.tar.gz

# Verify SHA-256 against the guide or the X-Content-SHA256 response header
EXPECTED_SHA="$(awk -F': ' 'tolower($1)=="x-content-sha256"{gsub(/\r/,"",$2); print $2}' client.headers)"
echo "${EXPECTED_SHA}  saltvault-client.tar.gz" | sha256sum -c -

# Extract and install into your Python environment (includes telethon dependency)
tar -xzf saltvault-client.tar.gz
python3 -m pip install ./saltvault-client
```

For quick metadata without downloading the archive:

```bash
curl -fsSL -H "Authorization: Bearer ${SALTVAULT_API_KEY}" \
  "${SALTVAULT_URL}/api/v1/client/info"
```

Note: The client package also ships `saltvault.mock_telegram.MockTelegramBackend` for offline or CI tests with zero real Telegram access.

## Step 2: Configure Environment Variables

Required for live Telegram transfers:

```bash
export SALTVAULT_URL="{{SALTVAULT_URL}}"
export SALTVAULT_API_KEY="REPLACE_WITH_YOUR_TOOL_KEY"
export TELEGRAM_API_ID="REPLACE_WITH_TELEGRAM_API_ID"
export TELEGRAM_API_HASH="REPLACE_WITH_TELEGRAM_API_HASH"
```

Optional overrides (or store in `~/.config/saltvault/config.json`):

- `SALTVAULT_SPACE`: default channel slug (automatically inferred from the API key when omitted).
- `SALTVAULT_STATE_DIR`: directory for cached `index.json` files (default `~/.cache/saltvault`).
- `SALTVAULT_INDEX_CACHE_TTL`: seconds to cache `index.json` locally (default `60`).
- `SALTVAULT_LEASE_TTL`: lease TTL in seconds, `60..600` (default `300`).
- `SALTVAULT_HEARTBEAT_SEC`: lease heartbeat interval in seconds, `30..240` (default `120`).
- `SALTVAULT_MAX_WAIT`: max seconds to wait when all slots are busy (default `300`).
- `SALTVAULT_PARALLEL`: parallel transfer chunk setting, `1..16` (default `4`).

## Step 3: CLI Commands (Copy-Paste Ready)

All CLI commands print structured JSON to stdout and return non-zero on error.

```bash
# Check non-secret slot status and your tool's channel
saltvault status

# Auto-create or reuse this tool's private Telegram channel
saltvault ensure-space

# Upload a file (auto-creates channel on first use; 1 Telegram message <= 2 GB)
saltvault put ./render.mp4 --folder /renders/2026 --tag final --tag 4k --note "Episode 4"

# List folders and files from the pinned Telegram index.json (cached locally 60s)
saltvault ls --folder /renders/2026
saltvault ls --recursive --refresh

# Search locally (matches name, path, id, note, and tags)
saltvault search "episode" --tag final

# Download with SHA-256 verification and automatic .svpart byte-offset resume
saltvault get FILE_ID ./out.mp4

# Rename, move, or retag WITHOUT re-uploading bytes (edits caption + index.json)
saltvault mv FILE_ID --name episode-04-final.mp4 --folder /archive --tag shipped

# Create an empty logical folder inside index.json
saltvault mkdir /raw/b-roll

# Delete file message(s) from Telegram and record a tombstone in index.json
saltvault rm FILE_ID

# Rebuild pinned index.json from SV1| captions if missing or corrupted
saltvault rebuild-index
```

To attach an existing Telegram channel/group manually instead of creating a new one:

```bash
saltvault attach-space my-tool-slug 2045678912 --kind channel
```

## Step 4: Python SDK Usage

```python
from saltvault import SaltVaultClient, SaltVaultConfig

cfg = SaltVaultConfig.from_env()
client = SaltVaultClient(cfg)

# Upload
res = client.put("./clip.mp4", folder="/clips", tags=["raw"], note="Take 1")
file_id = res["file"]["id"]

# Browse & search
listing = client.ls(folder="/clips")
hits = client.search("clip", tag="raw")

# Move / rename / retag in place (no re-upload)
client.mv(file_id, new_folder="/finals", new_name="clip-final.mp4", new_tags=["final"])

# Download with SHA-256 verification & .svpart resume
client.get(file_id, "./downloaded.mp4")

# Delete from Telegram and update index.json tombstone
client.rm(file_id)
```

## Step 5: Safe Offline / Mocked Test (Zero Real Telegram Traffic)

To verify your integration without touching any live Telegram slot:

```python
import tempfile
from pathlib import Path
from saltvault import SaltVaultClient, SaltVaultConfig
from saltvault.mock_telegram import MockTelegramBackend

class FakeAPI:
    def __init__(self):
        self.space = {"id": "spc_demo", "slug": "demo-tool", "name": "Demo Tool", "status": "ready", "tg_channel_id": "2000000099", "tg_kind": "channel"}
    def list_spaces(self): return {"ok": True, "spaces": [self.space]}
    def ensure_space(self, name=None, lease_token=None): return {"action": "existing", "space": self.space}
    def lease_slot(self, **kw): return 200, {"ok": True, "lease": {"lease_token": "mock-lease", "slot_id": "slot-1", "session_string": "mock", "max_upload_bytes": 2097152000, "ttl_sec": 300}}
    def heartbeat(self, tok): return 200, {"ok": True}
    def release_slot(self, tok, **kw): return 200, {"ok": True}

with tempfile.TemporaryDirectory() as td:
    tmp = Path(td)
    src = tmp / "sample.bin"
    src.write_bytes(b"saltvault-self-test-bytes")
    cfg = SaltVaultConfig(base_url="http://mock", api_key="mock", state_dir=tmp / "state")
    mock_tg = MockTelegramBackend(tmp / "tg")
    client = SaltVaultClient(cfg, api=FakeAPI(), backend_factory=lambda lease: mock_tg)
    up = client.put(str(src), folder="/tests", tags=["smoke"])
    fid = up["file"]["id"]
    out = tmp / "out.bin"
    client.get(fid, str(out))
    assert out.read_bytes() == src.read_bytes()
    client.mv(fid, new_name="renamed.bin", new_folder="/done")
    assert client.search("renamed")["files"][0]["id"] == fid
    client.rm(fid)
    print("MOCK ROUND-TRIP OK")
```

## Error Codes & Rules

- `UNAUTHORIZED` (401): Missing, invalid, or revoked API key (or admin session).
- `FORBIDDEN_SPACE` (403): API key is scoped to a different tool channel.
- `LEASE_REQUIRED` / `LEASE_LOST` (409): Lease expired or revoked — disconnect immediately to avoid `AUTH_KEY_DUPLICATED`.
- `FLOOD_WAIT` (429): Telegram requested backoff (`retry_after_sec`). Always honour it; never tight-loop.
- `DAILY_CHANNEL_CAP_REACHED` (429): Default 5 new channels/day UTC. Reuse your existing channel.
- `CHECKSUM_MISMATCH`: Downloaded bytes failed SHA-256; corrupt output is removed automatically.
- `FILE_INDEX_MOVED_TO_TELEGRAM` (410): Returned by legacy Round 1 `/api/v1/files/*` endpoints.
- **Security**: Never commit `SALTVAULT_API_KEY`, `TELEGRAM_API_HASH`, or session strings to git, logs, or docs. Never use the same Telegram session concurrently from two tools.
