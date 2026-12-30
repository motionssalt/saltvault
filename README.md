# SaltVault (MOTIONSALT)

Permanent private file storage backed by Telegram MTProto user sessions (no bots; single Telegram message per file up to 2 GB free / 4 GB Premium).

## Architecture (Round 2)
- **Control plane (`worker/`)**: Cloudflare Worker + D1 (`https://saltvault.motionssalt.workers.dev`). Stores **only** login slots, encrypted sessions, leases, API keys, and the channel list. **Zero file rows in D1; zero file bytes pass through the Worker.**
- **Telegram-resident index (`docs/INDEX_FORMAT.md`)**: Every tool owns its own private Telegram channel containing a pinned `index.json` (v1) document and compact `SV1|{...}` captions on `sv_<id>.<ext>` files.
- **Python client & CLI (`client/`)**: Per-tool channel isolation, `put`, `get`, `ls`, `search`, `mv`, `mkdir`, `rm`, `rebuild-index`. See `docs/USING_SALTVAULT.md`.
- **Android app (`android/`)**: Native Kotlin/Compose app (`com.motionssalt.saltvault`) powered by TDLib MTProto, Android Keystore encrypted sessions, and EverBrowse-derived background transfer engine/service/notifications. Design system in `docs/DESIGN.md`.
- **Web Connect fallback**: `/connect` remains live for emergency phone login. The legacy web file library (`/library`) is retired in favor of the Android app.
