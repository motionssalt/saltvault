# SaltVault Android Design System

SaltVault is a personal permanent vault for a solo developer (MOTIONSALT). The visual identity is **Architectural Vault + Crystalline Clarity**: calm, compact, high-contrast, confident surfaces inspired by brushed slate, mineral salt white, and subtle glacier cyan-teal accents — never playful, never noisy, never default template styling.

Both **Dark** (default) and **Light** themes are designed as first-class palettes with equal hierarchy and contrast (WCAG AA+ on every text/surface pair).

---

## 1. Colour Palette

### Dark Theme (Default — "Obsidian Vault")
| Token | Hex | Role |
|---|---|---|
| `background` | `#0B0E13` | App canvas |
| `surface` | `#11161E` | Top bar, navigation bar, primary ground |
| `surfaceContainerLowest` | `#090C10` | Recessed inputs / terminal chips |
| `surfaceContainerLow` | `#141A23` | Standard cards, list containers |
| `surfaceContainer` | `#19202B` | Active rows, raised cards |
| `surfaceContainerHigh` | `#1F2836` | Sheets, dialogs, menus |
| `surfaceContainerHighest` | `#273242` | Pressed tracks, subtle badges |
| `primary` | `#5EEAD4` | Crystal Teal — primary CTA, active tab, progress fill |
| `onPrimary` | `#052E2B` | High-contrast text/icon on primary |
| `primaryContainer` | `#113B38` | Selected channel/chip container |
| `onPrimaryContainer` | `#99F6E4` | Text/icon on primary container |
| `secondary` | `#93C5FD` | Ice Blue — upload indicator, secondary metadata accents |
| `onSecondary` | `#0D2545` | Text on secondary |
| `tertiary` | `#FCD34D` | Amber Salt — cooldown / retry / warning states |
| `error` | `#F87171` | Destructive actions, checksum/auth errors |
| `errorContainer` | `#3F191C` | Error banner background |
| `onSurface` | `#EDF2F7` | Primary readable ink |
| `onSurfaceVariant` | `#94A3B8` | Secondary metadata, timestamps, paths |
| `outline` | `#334155` | Focused borders, active dividers |
| `outlineVariant` | `#1E293B` | Hairline separators |

### Light Theme ("Mineral Paper")
| Token | Hex | Role |
|---|---|---|
| `background` | `#F6F8FA` | App canvas |
| `surface` | `#FFFFFF` | Top bar, navigation bar |
| `surfaceContainerLowest` | `#FFFFFF` | Clean elevated cards |
| `surfaceContainerLow` | `#F0F4F8` | Grouped lists, inactive chips |
| `surfaceContainer` | `#E8EEF5` | Active rows |
| `surfaceContainerHigh` | `#DDE6F0` | Sheets, dialogs |
| `surfaceContainerHighest` | `#CFDCEB` | Tracks, subtle badges |
| `primary` | `#0F766E` | Deep Crystal Teal |
| `onPrimary` | `#FFFFFF` | Text on primary |
| `primaryContainer` | `#CCFBF1` | Selected channel/chip container |
| `onPrimaryContainer` | `#115E59` | Text on primary container |
| `secondary` | `#1D4ED8` | Upload accent |
| `tertiary` | `#B45309` | Warning / retry / cooldown |
| `error` | `#B91C1C` | Destructive / error states |
| `errorContainer` | `#FEE2E2` | Error banner background |
| `onSurface` | `#0F172A` | Primary ink |
| `onSurfaceVariant` | `#475569` | Secondary metadata |
| `outline` | `#94A3B8` | Focused borders |
| `outlineVariant` | `#E2E8F0` | Hairline separators |

> **Dynamic colour (Material You)** is optional in Settings (OFF by default so SaltVault preserves its unmistakable vault/crystal identity out of the box, matching Victor's high-craft requirement).

---

## 2. Typography Scale

Uses Android's crisp system sans-serif (`FontFamily.SansSerif`) paired with `FontFamily.Monospace` for IDs, SHA-256 prefixes, sizes, channel numbers, speeds, and tabular numbers (`fontFeatureSettings = "tnum"`).

| Role | Size / Line Height | Weight | Tracking | Use |
|---|---|---|---|---|
| `headlineMedium` | `24sp / 30sp` | SemiBold | `-0.3sp` | Sign-in hero title, empty-state display |
| `titleLarge` | `20sp / 26sp` | SemiBold | `-0.2sp` | Screen top bar titles |
| `titleMedium` | `16sp / 22sp` | Medium | `0sp` | Sheet titles, card section headers |
| `titleSmall` | `14sp / 20sp` | Medium | `0sp` | Row primary filenames, channel titles |
| `bodyMedium` | `14sp / 20sp` | Normal | `0sp` | Dialog copy, descriptions |
| `bodySmall` | `12sp / 16sp` | Normal | `0.1sp` | Folder paths, transfer speeds, timestamps |
| `labelMedium` | `12sp / 16sp` | Medium | `0.2sp` | Buttons, tabs, filter chips |
| `labelSmall` | `11sp / 14sp` | Medium | `0.4sp` | Monospace badges, file extensions, sizes |

---

## 3. Spacing, Layout & Shape

Strict **4dp baseline grid** (`4 / 8 / 12 / 16 / 20 / 24 / 32 / 48dp`), reused from ForgeBuild `SpacingTokens`:
- Compact screen horizontal margin: `16dp`
- Minimum interactive touch target: `48dp`
- Card internal padding: `12dp` (compact lists) to `16dp` (forms/dialogs)
- Corner radii:
  - Micro badges / file-type pills: `6dp`
  - Inputs & compact cards: `12dp`
  - Primary row containers & sheets: `16dp` / `24dp` top radius
  - Progress bars: `999dp` (full capsule)
  - FAB: `16dp` (squircle, confident rather than oversized circle)

---

## 4. Elevation & Surface Hierarchy

No blurry drop shadows. Hierarchy comes from **tonal surface steps + crisp `1dp` `outlineVariant` hairline borders**:
- Level 0: `background` (`#0B0E13` dark / `#F6F8FA` light)
- Level 1: `surfaceContainerLow` with `1dp` hairline border
- Level 2: `surfaceContainer` (active transfer card, selected folder)
- Level 3: `surfaceContainerHigh` (modal sheets, confirmation dialogs, snackbars)

---

## 5. Motion & Feedback

- Tab/screen transitions: crisp `220ms` fade + `12dp` vertical settle (`FastOutSlowIn`).
- Press feedback: subtle tonal ripple + `0.98f` scale spring on primary cards and buttons.
- Transfers: smooth animated determinate progress bars with tabular numeric speed/ETA updates (throttled to ~2–4 Hz so UI never janks during 1 GB transfers).
- State transitions (`empty` → `loading` → `content` → `error`): clean animated crossfade with shimmer-like muted skeleton rows during index loads.

---

## 6. Iconography & Zero-Emoji Discipline

- **Zero emoji anywhere in UI.**
- Material vector icons (crisp `24dp` / `20dp` stroke & rounded styles matching Material Symbols geometry), bundled locally as vector drawables so zero runtime font download or network dependency is needed.
- File-type icon tiles (`40dp × 40dp`, `10dp` radius, subtle tinted container): Video, Audio, Image, Archive, Document, Code, Binary/Other, Folder, Tool Channel.

---

## 7. Information Architecture (4 Bottom Tabs)

1. **Vault** (File Manager):
   - Top level shows all SaltVault tool channels as compact cards (title, channel ID, file count & size from cached `index.json`, refresh badge).
   - Inside a channel: breadcrumb path bar (`/ > renders > 2026`), search bar, sort chips (Newest / Name / Size), folder & file rows with file-type icon tiles, contextual menu (Download, Open in Telegram, Rename, Move, Details, Delete).
   - Floating Action Button: Upload file (system picker `ACTION_OPEN_DOCUMENT`) + quick New Folder.
   - Top-bar actions: Search toggle, Refresh/Rebuild Index.
2. **Transfers** (Reused EverBrowse structure):
   - Unified Uploads + Downloads queue.
   - Filter chips: All / Active / Completed / Failed.
   - Active cards show direction badge (UP/DOWN), filename, percentage, bytes transferred / total, live speed & ETA, Retry/Pause/Resume/Cancel buttons.
   - Notification rationale banner on first transfer if `POST_NOTIFICATIONS` is not yet granted.
3. **Access** (Slots & API Keys):
   - Segmented switcher: **Slots** | **API Keys**.
   - **Slots**: Shows all Worker slots (`slot-1`, `slot-2`, `slot-3`, plus app's own local TDLib session card), live state badge (`connected`, `leased`, `cooldown`, `flood_wait`, `empty`), masked phone, Add Slot, Connect (reusing Worker `/api/connect/*` phone→code→2FA flow), Re-login, Disconnect/Logout.
   - **API Keys**: List active/revoked keys with scoped tool channel slug, prefix, last-used time; Create Key modal (one-time copyable key banner + tool channel scope); Revoke with confirmation.
4. **Settings**:
   - Appearance (Dark default / Light / System).
   - Download Folder (Storage Access Framework `ACTION_OPEN_DOCUMENT_TREE` with persisted URI display).
   - Connection & Security (Worker URL, Admin sign-out, Telegram local session status / sign-in / sign-out, optional API ID/Hash override).
   - Permissions & Reliability (Notification status, Battery optimization exemption prompt with clear explanation).
   - About (App version name, `versionCode`, minSdk, MTProto/TDLib license notice, EverBrowse attribution).
