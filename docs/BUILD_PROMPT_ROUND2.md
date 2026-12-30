# SaltVault: fix round 2 (MOTIONSALT)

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

## Decisions for this round
- **One channel per tool.** Every tool creates or reuses its own channel; tools never share one. The file manager shows all SaltVault channels together as top-level folders. An API key belongs to one tool and its channel(s).
- **No file index in D1.** No file names, paths, tags or per-file rows in D1. D1 keeps only slots, encrypted sessions, leases, API keys and the channel list. Keep other writes small too (infrequent heartbeats).
- **The index lives in Telegram.** Each file is uploaded with a code name (`sv_<id>.<ext>`) and a compact machine-readable caption (id, real name, folder path, tags, size, SHA-256), within caption limits. Each channel has one `index.json` document, pinned, listing folders and files with message IDs and a revision number. Clients load it once and search locally.
- Renaming or moving updates the index (and caption) without re-uploading.
- Single-writer friendly: re-read the pinned index before saving, merge, and use the existing simple lock if cheap. Retrying must never lose entries.
- **The front end becomes an installable Android app.**

## Slot safety rule
- Preserve existing connected `slot-1` D1 session row (`tg_user_id: 8161038296`). Never drop/recreate `slots`, keep `SESSION_ENC_KEY` and `TELEGRAM_API_ID`/`TELEGRAM_API_HASH` unchanged, never log out or concurrently use `slot-1`. Back up D1 rows before any migration.

## Queue
- **R1. Index inside Telegram.** Format, atomic-enough update (upload new, pin, remove old), local cache, `rebuild-index` from captions, migrate D1 rows if any then stop writing and remove file tables, document in `docs/INDEX_FORMAT.md`.
- **R2. Per-tool channels, client and CLI.** Auto-channel on first use. `put`, `get`, `ls`, `search`, `mv`, `rm` with folder paths against the Telegram index. Checksum verification and resume. Update `docs/USING_SALTVAULT.md`.
- **R3. Android app (SaltVault).** Native Kotlin/Compose app using TDLib, Android Keystore encrypted session, direct MTProto transfers reusing EverBrowse's download manager & transfer architecture (`vjumbo264/forgebuild` `apps/everbrowse` + `engine/`). Design system in `docs/DESIGN.md`, original adaptive icon, CI unit/UI tests + dark/light screenshots, release APK with universal + per-ABI APKs.
- **R4. Retire the web library.** Remove `/library` web file-library page. Keep Worker API and keep `/connect` as fallback. Deploy and verify tools still work and `slot-1` remains connected.
