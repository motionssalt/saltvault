# SaltVault Telegram Index Format (v1)

Starting in Round 2, **no file index lives in Cloudflare D1**. Each tool's private Telegram channel is completely self-contained and self-describing via two structures stored inside Telegram itself:

1. **Per-file compact machine-readable captions** (`SV1|{...}`) on every uploaded file message — enabling `rebuild-index` to reconstruct the entire channel index from scratch without D1.
2. **One pinned `index.json` document** per channel (`SVIDX1|{...}`) — loaded once by clients and searched locally with zero per-file D1 reads or writes.

---

## 1. File Naming in Telegram

Every uploaded file uses a deterministic code filename (never exposing long/awkward paths inside Telegram document names):

- **Single-message file** (`size <= max_upload_bytes`, 2 GB free / 4 GB Premium):
  - `sv_<short_id>.<ext>` (e.g. `sv_8f3a1c9d2e.mp4`)
  - If the file has no extension: `sv_<short_id>`
- **Split file** (`size > max_upload_bytes`):
  - `sv_<short_id>.p001of002.<ext>` (1-based zero-padded part numbers)

Where `<id>` is `f_<16 hex chars>` and `<short_id>` is the hex suffix without `f_`.

---

## 2. File Message Caption Format (`SV1|`)

Every uploaded file message carries a caption starting with `SV1|` followed by compact JSON (no extra whitespace), guaranteed to stay within **Telegram's 1024-character caption limit**.

### Schema

| Field | Type | Required | Meaning |
|---|---|---|---|
| `id` | string | yes | Unique file ID (`f_<hex>`) |
| `n` | string | yes | Real display filename (e.g. `"final-cut.mp4"`) |
| `p` | string | yes | Normalized logical folder path inside the channel (e.g. `"/renders/2026"`, root is `"/"`) |
| `t` | string[] | no | Normalized lowercase tags (omitted if empty) |
| `s` | integer | yes | Total file size in bytes |
| `h` | string | yes | Lowercase 64-char hex SHA-256 of the **whole** file |
| `pt` | array | no | Split-file info only: `[part_index, part_count, byte_offset, byte_size, part_sha256]`. Omitted for single-message files. |
| `m` | integer | yes | Unix timestamp (seconds) of last metadata update |
| `mt` | string | no | MIME type (omitted if generic `application/octet-stream`) |
| `note` | string | no | Optional user note/caption (truncated if needed) |

### Example (single-message file)

```text
SV1|{"id":"f_8f3a1c9d2e4b6a7c","n":"episode-04.mp4","p":"/renders/2026","t":["final","4k"],"s":1073741824,"h":"e3b0c442...","m":1735590000,"mt":"video/mp4"}
```

### Truncation Guarantee

If a filename, path, tags, or note would cause `len(caption) > 1024` (measured conservatively in UTF-16 code units, matching Telegram limits):
1. `note` is shortened first, then dropped.
2. Trailing tags in `t` are dropped.
3. `p` is kept intact where possible; if extreme, truncated safely.
4. `n` is middle/end-truncated while preserving its file extension.
5. Output is always valid JSON prefixed with `SV1|`, and never exceeds 1024 units.

Rename and move operations edit the message caption in place (`edit_message_caption`) and update `index.json` **without re-uploading file bytes**.

---

## 3. Pinned `index.json` Document Format

Each channel stores **one pinned document** named `index.json` (`application/json`).

### Caption

```text
SVIDX1|{"rev":12,"ch":"2045678912","tool":"clip-tool","u":1735590000}
```

### Body Schema (`v = 1`)

```json
{
  "v": 1,
  "rev": 12,
  "channel_id": "2045678912",
  "tool": "clip-tool",
  "updated_at": 1735590000,
  "folders": ["/renders", "/renders/2026", "/raw"],
  "files": {
    "f_8f3a1c9d2e4b6a7c": {
      "id": "f_8f3a1c9d2e4b6a7c",
      "name": "episode-04.mp4",
      "path": "/renders/2026",
      "tg_name": "sv_8f3a1c9d2e4b6a7c.mp4",
      "size": 1073741824,
      "sha256": "e3b0c442...",
      "mime": "video/mp4",
      "tags": ["final", "4k"],
      "note": "",
      "part_count": 1,
      "parts": [
        {
          "idx": 0,
          "msg_id": 42,
          "off": 0,
          "size": 1073741824,
          "sha256": "e3b0c442..."
        }
      ],
      "created_at": 1735589000,
      "updated_at": 1735590000
    }
  },
  "tombstones": {
    "f_old0001": 1735589500
  }
}
```

### Field Notes
- `rev`: Strictly increasing integer revision number. On conflict/merge, the next revision is `max(remote.rev, local.rev) + 1`.
- `folders`: Sorted list of normalized folder paths (always includes parent folders when nested; `"/"` is implicit root).
- `files`: Map keyed by `file_id`. Only complete, ready files appear here.
- `tombstones`: Map of `deleted_file_id -> deleted_at_unix`. Prevents stale revisions or retries from resurrecting deleted files during merge. Tombstones older than 30 days may be pruned safely once all clients refresh.

---

## 4. Atomic-Enough Update Protocol

Because Telegram does not support atomic compare-and-swap on pinned messages, SaltVault uses a safe **upload → pin → delete old** sequence:

1. Re-read the currently pinned `index.json` message (if multiple index messages exist due to an interrupted prior run, choose the highest `rev`, breaking ties by highest `msg_id`).
2. Apply pending mutation operation(s) (`put`, `rename`, `move`, `delete`, `mkdir`, `rmdir`) on top of the freshest remote index.
   - Tombstones prevent deleted files from being resurrected by stale snapshots.
   - Adding a file merges cleanly with unrelated additions from another revision.
3. Increment `rev = max(remote.rev, expected_rev) + 1`, set `updated_at = now`.
4. **Upload** the new `index.json` document to the channel → `new_msg_id`.
5. **Pin** `new_msg_id` silently (`notify=False`).
6. **Delete** the previous `index.json` message ID(s) only **after** step 5 succeeds.
7. Write the new index and `{msg_id, rev}` atomically (temp file + `fsync` + `rename`) to the local cache.

If a retry happens after a crash between steps 4 and 6, the newest pinned message (or highest `rev`) wins cleanly and no file entry is lost.

---

## 5. Local Cache

Default cache location (configurable via `SALTVAULT_STATE_DIR`):
`~/.cache/saltvault/index_<tg_channel_id>.json`

Stored wrapper:
```json
{
  "msg_id": 105,
  "fetched_at": 1735590010,
  "index": { ... }
}
```

Read behavior:
- `ls`, `search`, and `get` load the index once from Telegram (or use the local cache if fresh within `cache_ttl_sec`, default 60s, or on explicit `--refresh`).
- Any mutating command (`put`, `mv`, `rm`, `mkdir`, `rebuild-index`) always re-reads the remote pinned index before writing and updates the local cache on commit.

---

## 6. Missing or Corrupt Index & `rebuild-index`

- **Missing index** (brand-new channel): treated as empty v1 index (`rev: 0`, `folders: []`, `files: {}`, `tombstones: {}`).
- **Corrupt index** (invalid JSON, wrong `v`, missing `files` map): raises `IndexCorruptError` on read (unless `auto_rebuild=True`).
- **`saltvault rebuild-index --space <tool>`**:
  1. Scans all messages in the channel.
  2. Parses every `SV1|{...}` caption (skips unrelated or malformed messages safely and reports skipped count).
  3. Groups parts by `file.id`, sorts by `part_index`, and keeps only complete files (`len(parts) == part_count`).
  4. Infers all folder paths and parent folders.
  5. Sets `rev = max_seen_index_rev + 1` so clients always prefer the rebuilt index over any stale snapshot.
  6. Uploads, pins, cleans up old `index.json` message(s), and updates local cache.

---

## 7. Security & Compatibility

- Telegram `index.json` and `SV1|` captions contain **no secrets** (no API keys, no sessions, no admin passwords).
- Both the Python CLI (`saltvault`) and the SaltVault Android app read and write this exact `v = 1` format and `SV1|` caption format.
