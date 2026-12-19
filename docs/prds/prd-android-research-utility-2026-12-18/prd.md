---
title: Android Accessibility Research Utility
status: final
created: 2026-12-18
updated: 2026-12-19
revision: 2 (headless revamp, from first on-device test results)
---

# PRD: Android Accessibility Research Utility
*Service id: `com.ax.research`*

## 0. Document Purpose

A personal, offline, **headless** Android service that observes AccessibilityService events on one dedicated Samsung Galaxy J6+ (Android 10, API 29, verified) to study how keyboards (Samsung Keyboard, Gboard, Helakuru) expose text-editing behaviour. Single reader: the owner/sole developer. Revision 2 replaces the control-UI design of revision 1 with a UI-less, always-on service configured at build time, following the first on-device test (all three revision-1 research questions answered OK for Samsung Keyboard; see §11). Inferences are tagged `[ASSUMPTION]` and indexed in §9. Android platform limits are in §4.9.

### Revision 2 change summary
| Revision 1 | Revision 2 |
| --- | --- |
| Normal app with 7 screens and launcher icon | No UI, no launcher icon; installed and run as a service (`com.ax.research`) |
| Owner starts/stops capture sessions, picks Target App + keyboard label + TTL | One always-on session from service start to service disable; all installed apps are targets; keyboard detected automatically; TTL infinite by default |
| Settings in UI (retention, TTL) | Build-time configuration env file (§4.10) |
| Passive diagnostics JSONL, session raw logs, lifecycle/counters files, HTML+TXT+archive reports, SAF export | **Only** daily HTML log report + daily debug log; optional small metadata files |
| Files in app-private internal storage | Files under `/Android/data/com.ax.research/` (external app-specific storage), never the device root |
| Edit-sequence table in report | Removed; report follows the owner's sheet layout (§4.6) |
| Stop = in-app button | Stop = disable the service in Android Accessibility Settings |

## 1. Vision

Accessibility services are the only general-purpose window onto how a user types, but keyboards differ in which events they fire and how they represent Sinhala composition, emoji and predictive replacement. This utility is a background AccessibilityService with **no user interface**: once enabled it runs continuously over every installed app, reconstructs what was typed, edited and deleted per text field, and writes one HTML log per day. It is not a keyboard, not a typing app, not a test harness; it studies real keyboards in real apps.

## 2. Target User

### 2.1 Jobs To Be Done
- As the owner, I install the service on the dedicated test phone, enable it once, and leave it running over normal use so an evidence base builds with no further action.
- As the researcher, I open the day's HTML report in the device's file manager and compare, per app/field/keyboard, the typing record (deleted red, retained green) with the final text.
- As the owner of a phone that is a test device but still handles some personal data, I need password and sensitive fields never written to disk.
- As the sole maintainer, I need the debug log to explain any failure of the service without a debugger attached.

### 2.2 Non-Users
Other people; Play Store distribution; remote management; licensing/enrollment.

### 2.3 Key User Journeys
- **UJ-1.** Owner installs the APK (adb), enables **com.ax.research** in Android Accessibility Settings (or via the documented adb command), and uses the phone normally.
- **UJ-2.** Owner types in any app with any installed keyboard; later opens `reports/report-<date>.html` and reviews sections.
- **UJ-3.** Owner switches keyboards and compares sections, whose keyboard column shows the keyboard actually used.
- **UJ-4.** Something misbehaves; the owner reads `logs/debug-<date>.log` to trace lifecycle events and counts.

## 3. Glossary
- **Service / Observer** — the single `AccessibilityService`, display name `com.ax.research`; the only component.
- **Run (Session)** — the period from service connect to service disable. One run at a time; implicit; lasts until the service is disabled (infinite TTL by default).
- **Section** — one contiguous editing episode in one text field by one keyboard in one app; the unit of the HTML report.
- **Sensitive Field Filter** — §4.4.
- **Keyboard** — the input method in use; the service resolves the system's default IME to its display name (e.g. "Samsung Keyboard") and records the component id too.
- **App data root** — `/Android/data/com.ax.research/` (external app-specific storage).
- **Log report** — the daily HTML file. **Debug log** — the daily text log.

## 4. Features

### 4.1 Headless Background Service

#### FR-1: Service activation and status
The service is enabled by the owner in Android Accessibility Settings and the status shown there (On/Off) is the status of record. The service never auto-enables itself. A documented adb procedure may enable it at install time for the owner's convenience.
- Consequence: after install there is no launcher icon, no Activity, no notification, banner or overlay. The only visible trace is the entry **com.ax.research** under Accessibility → Installed services.

#### FR-2: Stop and start
**Stop** = disable the service in Android Accessibility Settings (or uninstall). **Start** = install and enable. A run continues from start until the service is disabled. Reboots and screen lock must not end a run: the service re-binds automatically after reboot (platform behaviour when the service remained enabled) and keeps observing while the screen is locked.
- Consequence: the debug log records each service connect/unbind with its reason; an unclean end (reboot, kill) is detected and logged at the next start.

#### FR-3: Source app identification
Each event records its source package, or the literal `unknown`.

#### FR-21: No launcher presence
The APK declares no launcher Activity and no exported Activity; the application id and service name are `com.ax.research`. Owner changes the service state manually in Android Settings (§4.9 shows how Samsung's battery setting is kept as-is).

**Feature NFRs:** never block the host app; excess events are dropped and counted (reported in the debug log).

### 4.2 Keyboard Compatibility
#### FR-4: Automatic keyboard identification
There is no keyboard selection. For every event the service reads the system default input method, resolves it to the keyboard's display name, and stores name and component id side by side. Every installed keyboard is supported; the one used appears in each report section.
- Consequence: the HTML section's keyboard column shows the resolved name, falling back to the component id, then `unknown`.
- Limit: the default IME may differ from an IME that is transiently active (§4.9).

#### FR-5: Per-keyboard evidence statistics
Per keyboard the service counts event types and which fields were present (fromIndex/addedCount/removedCount/beforeText), and how many reconstructed operations came from event fields vs snapshot diff. Statistics are written as periodic `STATS` lines in the debug log (no screen).

### 4.3 Passive Observation
#### FR-6: Continuous observation
While enabled the service observes text-change events from **all** installed apps by default (an optional package allowlist and exclusion list exist in the configuration, §4.10; the service's own package is always excluded). Raw text is retained **only** in the report, per section, and only for non-sensitive fields. Nothing else persists text; the debug log never contains user text.
#### FR-7: Event counters
Counts by type, package and keyboard are kept in memory and summarized in the debug log (every `AX_STATS_INTERVAL_MS`, and on stop).

### 4.4 Sensitive Input Protection
A fail-closed filter sits between every event and storage and is **ON by default**. Revision 2 adds one deliberate, build-time-only research switch, `AX_SENSITIVE_FILTER` (ON|OFF, §4.10), so the owner can observe how password-like fields behave on the dedicated test phone. OFF is never the default, cannot change at runtime, is WARN-logged at every start and is stamped in each day's report header.
#### FR-8: Password-field detection — password nodes never persisted.
#### FR-9: Conservative classification — auth/payment/OTP hints, card numbers, short digit-only codes, ambiguous and unlabeled WebView fields are withheld.
#### FR-10: Cross-surface coverage — native and WebView fields, with documented limitations (§4.9).
First on-device test (revision 1): password protection verified OK.

### 4.5 Always-On Capture
#### FR-11: Capture scope
There is no per-session start, target selection or keyboard label. Capture is implicit for the run and covers all installed apps (default) or a configured allowlist.
#### FR-12: Editing-sequence reconstruction
Per text field, the service reconstructs insertions, deletions, replacements, newlines, bulk inserts (paste/prediction), preserving order and marking deleted vs retained characters. Sinhala and emoji survive without corruption.
#### FR-25: Field commit / reset handling
When a single event clears a field of two or more characters, or replaces its whole content with unrelated text that the event's own fields do not explain (observed in Google Sheets: Enter commits the cell and the editor is reused), the current section is **closed with its text retained (green)** and a new section starts. A commit must never turn earlier text into deleted text. (Found in revision-1 testing, where Enter was recorded as deletion and only the last word stayed green.)
#### FR-13: Lifetime and retention of captured data
Reports are retained 12 months (default); sections still open are flushed when idle (`AX_SECTION_IDLE_MS`), when the field/keyboard changes, at day rollover and when the service stops. No raw event logs are written; there is nothing else to securely delete.
#### FR-14: *(superseded by FR-2: stop = disable the service)*
#### FR-26: Conversation peer in the field cell
For messaging apps (default list in `AX_PEER_PACKAGES`: Samsung Messages, Google Messages, WhatsApp, Messenger, Telegram, Signal, Viber…), the section's **field** header cell gets a second line with the conversation's contact: `Name · number` (WhatsApp, SMS apps) or `Name` only (apps in `AX_PEER_NAME_ONLY_PACKAGES`, default Messenger). The name is read from the conversation header in the accessibility tree (best effort, §4.9). The number is looked up in the phone's Contacts by that name (needs the runtime permission `READ_CONTACTS`, granted by adb, §4.8/DEVICE-TEST) or, when the header is already a phone number, shown as is (name filled from Contacts when saved). Group chats, unsaved contacts or headers the app does not expose show the title only, or nothing. A change of peer inside one field closes the section. The peer is metadata in the report only; the debug log records only whether a peer was resolved and the view id used, never the name or number. Lookup can be disabled with `AX_PEER_NUMBER_LOOKUP=OFF`, the whole feature by emptying `AX_PEER_PACKAGES`.

### 4.6 Daily HTML Log Report
#### FR-15: HTML report format
One file per day: `reports/report-<YYYY-MM-DD>.html`, UTF-8, self-contained (inline CSS, no network). The current day's file is **appended** with each new section until midnight; a new file starts the next day. Layout follows the owner's sheet, one block per section:

| Row | Content |
| --- | --- |
| Header row | `target app package` · `field` · `keyboard` · `start date-time` · `end date-time` · `text-event count` |
| **Typing text** | the typing record: retained characters green, deleted characters red with strikethrough, in typing order |
| **Final Text** | the final retained text of the section (green) |

The editing-sequence table of revision 1 is **not** included. The file is valid HTML at all times (footer rewritten on append).
#### FR-16: *(removed — TXT export dropped; HTML is the only report format)*

### 4.7 Diagnostics Viewing
#### FR-17: *(removed — no screens)* Review is by opening files in the device's file manager at the paths in §4.8.

### 4.8 Storage, Logging, Retention
#### FR-18: Daily files and locations
All output lives under the app data root and nothing is written at the device root or any other shared location:

| Path | Content |
| --- | --- |
| `/Android/data/com.ax.research/reports/report-<date>.html` | daily report (FR-15) |
| `/Android/data/com.ax.research/logs/debug-<date>.log` | daily debug log (FR-23) |
| `/Android/data/com.ax.research/metadata/` | optional small supporting files (e.g. `state.json` heartbeat); never raw text |

(Concretely the external app-specific directory of the package, `getExternalFilesDir(null)`'s parent. On Android 10 this folder is reachable in the device file manager.) Diagnostics/session JSONL, `lifecycle.jsonl` and `counters.json` are not kept.
#### FR-19: Retention
Default 12 months (365 days, configurable only at build time). Files in `reports` and `logs` dated older than the window are deleted by a sweep at service start and once per day. **Delete all data** is done manually by deleting the files in the folders above.
#### FR-20: *(removed — SAF export dropped; files are retrieved from the folder)*
#### FR-23: Debug log
`debug-<date>.log` is appended daily (one file per date). It records: service connect/unbind/interrupt/destroy with run id; reboot/unclean-shutdown detection; configuration in effect (non-secret); section open/close/flush with counts; filter withhold counts by reason; queue drops; worker errors with exception class and stack; storage failures; retention sweeps; periodic `STATS`; stop. It never contains typed text. Failure to write one log must never break event processing.
#### FR-24: Safe storage
If the external app directory is unavailable, the service falls back to its internal files directory under the same sub-folder names and logs the fallback; it never writes to the device root.

### 4.9 Known Android Platform Limitations (documented, not solved)
- AccessibilityEvent exposes the **source app**, not the IME; keyboard identity is the system's default IME at event time, not a platform guarantee.
- Keyboards differ in fired events and in `fromIndex/addedCount/removedCount` accuracy; a measured result for Samsung Keyboard was 47 ops from event fields vs 2 from snapshot diff.
- WebView password/sensitive metadata can be incomplete; such fields are withheld conservatively.
- An AccessibilityService is user-enabled and system-bound; Android (or battery optimisation, updates) can disable it; it cannot enable itself. After reboot it re-binds only if it stayed enabled.
- Samsung battery: Settings → Apps → com.ax.research → Battery → **Unrestricted** is kept as already set, and the owner may change it manually.
- Conversation-peer detection (FR-26) depends on the chat app exposing its header title to accessibility; header layouts differ per app and version, so it is heuristic and must be verified per app. Phone numbers are never on screen; they come from Contacts and only for saved contacts.
- Editors that reuse one node for many values (spreadsheets) need the commit/reset rule (FR-25).
- Android 11+ hides `Android/data` from file managers; on this device (Android 10) it is visible.
- Secure deletion is best effort on flash; reports are plain files in app-specific storage and are removed when the app is uninstalled.

### 4.10 Configuration (build-time env file)
#### FR-22: Configuration env file
All former UI settings are code-level configuration in `config/ax-research.env` (committed, all keys with defaults and comments). An optional untracked `config/ax-research.local.env` overrides it. Values are read by Gradle at build time and compiled into the APK (`BuildConfig`); a change needs a rebuild. Keys:

| Key | Default | Meaning |
| --- | --- | --- |
| `AX_SERVICE_ID` | `com.ax.research` | application id / service display name |
| `AX_RETENTION_DAYS` | `365` | report and log retention (12 months) |
| `AX_SESSION_TTL_MS` | `0` | run length; `0` = infinite, always-on (a positive value rolls the run id and flushes sections) |
| `AX_TARGET_PACKAGES` | *(empty)* | comma list; empty = all installed apps |
| `AX_EXCLUDE_PACKAGES` | *(empty)* | comma list always skipped (own package is implicit) |
| `AX_SECTION_IDLE_MS` | `30000` | flush a field's open section after this idle time |
| `AX_QUEUE_CAPACITY` | `512` | bounded event queue |
| `AX_STATS_INTERVAL_MS` | `300000` | debug-log STATS cadence |
| `AX_HEARTBEAT_INTERVAL_MS` | `60000` | `metadata/state.json` heartbeat |
| `AX_DEBUG_LEVEL` | `DEBUG` | `ERROR` \| `WARN` \| `INFO` \| `DEBUG` |
| `AX_REPORT_DIR` / `AX_LOG_DIR` / `AX_META_DIR` | `reports` / `logs` / `metadata` | sub-folder names |
| `AX_MAX_TEXT_CODE_POINTS` | `20000` | per-event text cap |
| `AX_PEER_PACKAGES` | Samsung/Google Messages, WhatsApp(+Business), Messenger(+Lite), Telegram, Signal, Viber | apps whose conversation contact is added to the field cell; empty = feature off |
| `AX_PEER_NAME_ONLY_PACKAGES` | `com.facebook.orca,com.facebook.mlite` | apps that show the name only (no number lookup) |
| `AX_PEER_NUMBER_LOOKUP` | `ON` | resolve numbers/names through Contacts (needs `READ_CONTACTS`) |
| `AX_PEER_VIEW_IDS` | *(empty)* | extra view-id fragments that mark the conversation title (tuning aid) |
| `AX_SENSITIVE_FILTER` | `ON` | `ON` = existing behaviour; `OFF` = research only, sensitive fields stored in clear text (FR-8..10 suspended) |

## 5. Non-Goals
Not a keyboard or typing harness; no in-app text field (there is no UI at all); not multi-user/Play Store; no enrollment; no invisible-daemon claim; no defeat of password protections; no notifications/overlays; no network.

## 6. Scope
### 6.1 Delivered in revision 1 (device-verified: SM-1 partly, SM-2)
Thin slice, sensitive filter, passive diagnostics, session reports, archive/export UI.
### 6.2 Revision 2 (this release)
FR-1/2/21 headless service; FR-22 env configuration; FR-11 all-app capture; FR-4 automatic keyboard; FR-25 commit handling; FR-15 new HTML format; FR-18/19/23/24 storage, retention, debug log; documentation of fresh debug and release builds (DEVICE-TEST.md).
### 6.3 Out of scope
Device enrollment, multi-session, cloud, IMEI, in-app UI, SAF export, TXT/JSON outputs, notifications.

## 7. Success Metrics
- **SM-1:** per keyboard (Samsung, Gboard, Helakuru), at least one reviewed report section matching what was typed, incl. Sinhala and emoji. Samsung ✔ (revision 1); Gboard, Helakuru pending installation.
- **SM-2:** zero sensitive text in any file — revision 1 ✔; to be re-verified on the revision-2 files.
- **SM-3:** the report and debug-log STATS state which keyboard exposes richest data.
- **SM-4:** the service survives screen lock and a reboot without manual action beyond the initial enablement (revision 2; pending test).
- **Counter-metric SM-C1:** volume of captured text is not a target.

## 8. Open Questions
1. Lifecycle across reboot and lock — to be tested after this revamp.
2. Whether the default-IME hint is the active keyboard for Gboard/Helakuru — pending those keyboards.
3. Google Sheets behaviour after FR-25 — to be re-tested.

## 9. Assumptions Index
- §4.8 — `getExternalFilesDir(null).parentFile` is writable on Android 10 and yields `/Android/data/<pkg>`.
- §4.1 — The service re-binds after reboot because it remains enabled in system settings (to be verified).
- §4.5 — A bulk single-event clear is treated as commit/reset even if it was a user's select-all delete.
- §4.10 — A rebuild is acceptable for configuration changes.

## 10. Screens
**None.** The only UI is Android's own Accessibility Settings entry and the file manager used to open the reports. (Revision 1's seven screens are removed.)

## 11. Revision-1 on-device results (Samsung Keyboard, Galaxy J6+ / Android 10)
Final text matches field — OK. Deleted red / retained green in typing order — OK. Sinhala and emoji intact — OK. Enter = NEWLINE, paste = BLOCK_INSERT — OK. Ops by event fields/snapshot diff: 47/2. Password and sensitive-field protection — OK. Archive, retention, export — OK. **Failure:** Google Sheets cell editing recorded Enter as deletion; only the last word was retained → FR-25. Gboard/Helakuru and lifecycle: pending.
