# SaltVault Architecture & Engineering Decisions (Round 2)

## 1. MTProto Library: TDLib (`com.github.tdlibx:td:1.8.56`)
- **Why TDLib**: Official Telegram C++ MTProto implementation with mature session persistence, automatic DC routing, native chunked streaming upload/download directly from/to disk (never loads 1 GB files into RAM), built-in `FLOOD_WAIT` handling, automatic upload/download resume, and full `pinChatMessage`, `getChatPinnedMessage`, `editMessageCaption`, `getChatHistory`, and `createNewSupergroupChat` support.
- **License**: Official TDLib is **Boost Software License 1.0** (permissive). The JitPack Android AAR wrapper (`com.github.tdlibx:td:1.8.56`) is **Apache License 2.0**.
- **ABIs**: Prebuilt AAR ships `arm64-v8a`, `armeabi-v7a`, `x86`, and `x86_64`. We emit both a universal APK and per-ABI split APKs in GitHub Releases so Victor's phone installs a compact ~20–25 MB APK.
- **Alternative rejected**: Pure-JVM MTProto libraries (unmaintained/incomplete support for 2 GB streaming & modern layer updates); compiling TDLib from C++ source in CI (slow, burns private Actions minutes).

## 2. Secrets Handling in Android APK
- **Zero hardcoded secrets in the APK or GitHub source.**
- Admin signs in using Worker URL + `ADMIN_PASSWORD` -> receives a Bearer session token (stored encrypted with **Android Keystore AES-256-GCM**).
- After admin sign-in, the app fetches `telegram_api_id` and `telegram_api_hash` over the admin-authenticated endpoint `GET /api/admin/telegram-config` and stores them encrypted in Android Keystore. Users may also override them in Settings.
- TDLib's local database uses its own random encryption key stored in Android Keystore (`MasterKey` / Keystore-wrapped 32-byte key via `setDatabaseEncryptionKey`).

## 3. Reusing EverBrowse (`vjumbo264/forgebuild` — read-only)
Copied/adapted architecture (replacing HTTP transport with TDLib MTProto):
- `core/download/Models.kt` -> `core/transfer/TransferModels.kt` (extended with `TransferDirection.UPLOAD/DOWNLOAD`, `channelId`, `fileId`, `messageId`, `sha256`, `safTreeUri`)
- `core/download/FileNames.kt` -> `core/transfer/FileNames.kt` (reused directly for safe filename sanitization & duplicate `(1)` naming)
- `core/download/FileTypes.kt` -> `core/transfer/FileTypes.kt` (reused directly for extension/MIME mapping & sniffing)
- `core/AtomicFiles.kt` -> `core/AtomicFiles.kt` (reused directly for crash-safe queue persistence)
- `DownloadService.kt` -> `service/TransferService.kt` (reused foreground service + `PARTIAL_WAKE_LOCK` + Wi-Fi lock + `START_STICKY` + `FOREGROUND_SERVICE_TYPE_SPECIAL_USE` with required `PROPERTY_SPECIAL_USE_FGS_SUBTYPE`)
- `DownloadActionReceiver.kt` -> `service/TransferActionReceiver.kt` (reused Pause / Resume / Cancel / Pause All notification actions)
- `DownloadsScreen.kt` -> `ui/screens/TransfersScreen.kt` (reused card hierarchy, filter chips, selection/clear actions, speed/ETA formatting, refactored onto SaltVault design tokens)
- `DownloadCoordinator.kt` -> `core/transfer/TransferCoordinator.kt` (reused queue management, retry backoff, connectivity observer, notification channel & live progress updates, duplicate handling; swapped HTTP `DownloadEngine` for TDLib streaming MTProto transport + SAF output writer + SHA-256 streaming verification)
- `engine/ui/theme/*Tokens.kt` -> `ui/theme/SaltVaultTheme.kt` (adopted 4dp baseline spacing scale, tonal surface hierarchy, M3 expressive shapes; replaced dynamic-default palette with SaltVault's bespoke Obsidian Vault dark & Mineral Paper light themes)

## 4. Android SDK Levels & Foreground Service Limits
- `minSdk = 26` (Android 8.0 Oreo): Required for adaptive icons, notification channels, `java.nio` APIs, hardware-backed Android Keystore AES-256-GCM, and reliable `startForegroundService` lifecycle; covers virtually all active Android devices.
- `compileSdk = 36` / `targetSdk = 36` (wait: check whether `material3:1.4.0` vs `1.5.0-alpha28` is better on GitHub Actions runners — let's verify! Using stable **Compose BOM `2025.05.00` + Material 3 `1.3.2` + `compileSdk = 35` / `targetSdk = 35` + AGP `8.9.2` + Kotlin `2.1.20`** guarantees instant availability on standard GitHub Actions `ubuntu-latest` Android SDK images without requiring preview SDK 37!). Let's log that exact choice clearly once verified.
- **Foreground service type**: `specialUse` with `PROPERTY_SPECIAL_USE_FGS_SUBTYPE` (`user-initiated multi-gigabyte encrypted Telegram file transfers`). On Android 15+, `dataSync` foreground services are capped at 6 hours per 24h window and can terminate long transfers on slow Nigerian mobile networks; `specialUse` + `PARTIAL_WAKE_LOCK` + `WifiLock` + persisted queue + optional battery optimization prompt ensures 1 GB transfers survive screen-off and app switching.
- **Permissions**: NO `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, or `MANAGE_EXTERNAL_STORAGE`. Only `INTERNET`, `ACCESS_NETWORK_STATE`, `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE`, `WAKE_LOCK`, `POST_NOTIFICATIONS`, `RECEIVE_BOOT_COMPLETED`, and optional `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`. Files use `ACTION_OPEN_DOCUMENT` (uploads) and `ACTION_OPEN_DOCUMENT_TREE` with persisted URI permissions (downloads).

## 5. Adaptive Icon Selection
See `reports/icon_candidates/` and `docs/FINDINGS.md` for rendered comparisons of 4 original vault + salt-crystal concepts.

- **Winner: Candidate D — Solid Teal Crystal Vault** (see `reports/icon_candidates/comparison.png`).
  - Rejected A (too subtle on dark wallpapers at 28px), B (cardinal lugs read slightly like a crosshair at small sizes), C (redundant nested rounded-square border inside squircle launcher masks).
  - D uses a bold crystal-teal diagonal gradient ground, a deep obsidian hexagonal vault shield, and a stark cubic salt crystal inside (matching real NaCl crystal geometry). Crisp silhouette across circle, squircle, monochrome (Android 13+ themed icons), 48px, and 28px.
