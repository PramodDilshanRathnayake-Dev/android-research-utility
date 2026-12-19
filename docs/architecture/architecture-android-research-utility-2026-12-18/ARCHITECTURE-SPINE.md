---
name: 'Android Accessibility Research Utility'
type: architecture-spine
purpose: build-substrate
altitude: initiative
paradigm: 'Hexagonal (ports & adapters) with a one-way, filter-first event pipeline; headless service'
scope: 'Whole system: one UI-less Android AccessibilityService app (com.ax.research) on a single Samsung Galaxy J6+'
status: final
created: '2026-12-18'
updated: '2026-12-19'
revision: 2
binds: [FR-1..FR-25, NFR-sensitive-filter]
sources: ['docs/prds/prd-android-research-utility-2026-12-18/prd.md']
companions: []
---

# Architecture Spine — Android Accessibility Research Utility (rev. 2, headless)

## Design Paradigm

**Hexagonal core with a pipes-and-filters ingress.** Every accessibility event flows one way: `Service adapter → Sensitive Field Filter → Router → SectionTracker → Report writer`. Nothing downstream of the filter can see unfiltered text. There is no UI layer.

| Layer | Module / package | May depend on |
| --- | --- | --- |
| Domain (pure Kotlin/JVM: models, filter, section tracking/reconstruction, HTML rendering, config model) | `:core` | stdlib only |
| Adapters (AccessibilityService, external-storage writers, IME resolver) | `:app` `…/adapter` | `:core` |
| Runtime (wiring, worker thread, timers) | `:app` `…/runtime` | `:core`, adapters |

```mermaid
graph LR
  SVC[adapter.service] --> RT[ObserverRuntime]
  RT --> CORE[":core domain"]
  FILES[adapter.storage] --> CORE
  RT --> FILES
  CFG[BuildConfig from config/ax-research.env] --> RT
```

## Invariants & Rules

### AD-1 — Filter-first, type-enforced  *(unchanged)*
- **Binds:** FR-6, FR-8, FR-9, FR-10, FR-12, FR-15
- **Rule:** Raw `CharSequence` never leaves `adapter.service`; it becomes `SafeText` (`Clear` | `Withheld`) at the boundary. Reconstruction and rendering accept only `SafeText`/`ObservedEvent`.

### AD-2 — Filter is fail-closed; the only off switch is a build-time research flag
- **Binds:** FR-8, FR-9, FR-10
- **Rule:** `Clear` only when positively non-sensitive; unknown/ambiguous/exception → `Withheld`. Default ON. The single exception is `AX_SENSITIVE_FILTER=OFF` (compiled into `BuildConfig`, no runtime control): it skips `classifyUnsafe`, is WARN-logged at every start and shown in the report header. No other key loosens the filter. Filter rules live in `:core` with golden tests.

### AD-3 — Single ingress, snapshot-then-queue  *(unchanged)*
- **Binds:** FR-1, FR-3, FR-6
- **Rule:** `onAccessibilityEvent` snapshots and offers to one bounded queue (`AX_QUEUE_CAPACITY`); one worker thread does everything after. Queue-full → drop and count; drops are logged in STATS.

### AD-4 — One run, one owner
- **Binds:** FR-2, FR-11, FR-13
- **Prevents:** two components disagreeing on what "the session" is.
- **Rule:** The *run* is implicit: it starts at `onServiceConnected` and ends at unbind/disable (or when `AX_SESSION_TTL_MS` > 0 elapses, which rolls to a new run id and flushes sections). `ObserverRuntime` is the only owner of run state. No start/stop/target/label commands exist. Run ids are UUIDv4; TTL uses the monotonic clock.

### AD-5 — Evidence-first reconstruction, field-scoped sections
- **Binds:** FR-12, FR-5, FR-25, SM-1
- **Rule:** `SectionTracker` keeps one open section per `(package, field node)`. A section closes when the field is idle (`AX_SECTION_IDLE_MS`), the keyboard changes, the field is *committed/reset*, or the service stops; a section is filed under the local date of its end time. Within a section, event fields (`fromIndex/addedCount/removedCount`) are preferred and a code-point snapshot diff is the fallback; provenance is counted. **Commit/reset rule (FR-25):** a single event that clears ≥2 code points, or replaces the whole text with content not explained by the event's own fields, closes the section with its text retained and starts a new one seeded from the new text; it is never recorded as deletion. Sections with no operations are discarded. Text is indexed in code points; grouping is by code-point runs of equal status so combining marks are not split.

### AD-6 — Files: one HTML per day, one log per day, one writer
- **Binds:** FR-15, FR-18, FR-19, FR-23, FR-24
- **Prevents:** scattered stores, files at the device root, corrupted appends.
- **Rule:** `StorageGateway` is the only writer (synchronized). Root = `getExternalFilesDir(null).parentFile` (= `/Android/data/com.ax.research`), falling back to `filesDir` (logged); never any shared/root path. Layout: `reports/report-<date>.html`, `logs/debug-<date>.log`, `metadata/*.json` (small, no text). The daily HTML (`core/report/ReportFile`) is created with header and a constant footer; each new section is appended by truncating the footer, writing rows and re-writing the footer, so the file is always valid HTML. Dates use the device's local date; day rollover happens on write. Retention (`AX_RETENTION_DAYS`, default 365) deletes dated files in `reports` and `logs`, at service start and once per day. No JSONL stores, no Room/SQLite, no TXT/JSON report formats.

### AD-7 — Reports are the only place text is kept
- **Binds:** FR-6, FR-13, FR-15
- **Rule:** User text is written only inside the daily HTML report. The debug log, metadata files and counters contain ids, counts, class names and reasons — never text. Report generation is incremental per section, so there is no raw intermediate log to delete.

### AD-8 — Offline by construction  *(unchanged)*
- **Rule:** No `INTERNET` permission (the only permission is runtime `READ_CONTACTS`, AD-14), `allowBackup=false`, no networking/analytics library, no SAF export. Data leaves the device only by the owner copying files.

### AD-9 — Keyboard identity is evidence, not assumption
- **Binds:** FR-4, FR-5
- **Rule:** There is no owner label. For each event the adapter reads `Settings.Secure.DEFAULT_INPUT_METHOD` (cached ≤1 s), resolves its package's display label via `PackageManager`, and stores `keyboardLabel` (display name, else component id, else `unknown`) and `imeHint` (component id) side by side. Statistics group by label and appear in STATS lines. [ASSUMPTION: the default IME is the active IME; verify with Gboard/Helakuru.]

### AD-10 — Stop means the service is disabled
- **Binds:** FR-2, FR-1
- **Rule:** There is no in-app stop. The owner disables the service in Android Settings (or uninstalls). On `onUnbind`/`onDestroy` the runtime flushes all open sections, writes final STATS and a clean-stop marker to `metadata/state.json`, and logs the event. At the next start, a state file without a clean-stop marker is logged as an unclean end (reboot/kill) with the last heartbeat time.

### AD-11 — No out-of-app indicators and no UI
- **Binds:** FR-1, FR-21
- **Rule:** The manifest declares no launcher Activity, no Activity at all, no notification/overlay permission. The only component is `ObserverService` (label `com.ax.research`). Status is Android's own Accessibility Settings.

### AD-12 — Configuration is compiled in
- **Binds:** FR-22
- **Prevents:** a hidden runtime settings surface; undocumented knobs.
- **Rule:** `config/ax-research.env` (committed, every key present with default and comment) plus optional untracked `config/ax-research.local.env` override are read by Gradle (`app/build.gradle.kts`) and emitted as `BuildConfig` constants and the `applicationId`. `ObserverConfig` (in `:app`) is the only reader of `BuildConfig`; `:core` receives values as constructor arguments. Unknown keys fail the build; invalid numbers fail the build. `AX_SENSITIVE_FILTER` is the only key that touches the filter (AD-2).

### AD-13 — Debug log is the failure trace
- **Binds:** FR-23
- **Rule:** `DebugLog` writes `[time] LEVEL tag message` lines to `logs/debug-<date>.log` through the gateway, never throws, and never logs user text. Every lifecycle transition, section open/close/flush (counts and reasons), filter withhold counts, drops, worker exceptions (class + stack), storage fallbacks/failures, sweeps, heartbeat gaps and STATS are logged. A failure to log is counted and ignored so event processing continues.

### AD-14 — Conversation peer is adapter metadata, resolved off the callback thread
- **Binds:** FR-26
- **Rule:** In the callback, `PeerReader` (adapter.service) reads at most the conversation-header title string (cached ≤2 s per package; bounded tree walk; only for text events in `AX_PEER_PACKAGES`) and puts it in `RawEvent.peerTitle`. On the worker, `PeerResolver` (Contacts lookup via `ContactsContract`, cached) turns it into the display string stored in `ObservedEvent.peer`; `Section.peer` carries it to the report's field cell. The peer is contact metadata, not typed text: it is exempt from `SafeText` but is written only to the HTML report, never to the debug log. The sole added permission is runtime `READ_CONTACTS`, granted by `adb pm grant` (the app has no UI to ask); without it only titles are shown and a WARN is logged once. A peer change closes the section (AD-5).

## Consistency Conventions

| Concern | Convention |
| --- | --- |
| Naming | `…core.model|filter|reconstruct|report|store|config`, `…adapter.service|storage|ime`, `…runtime` |
| Data & formats | Epoch millis UTC internally; reports/logs show device-local time `yyyy-MM-dd HH:mm:ss.SSS`; UTF-8, `\n`; `sourcePackage`/`keyboardLabel` never blank (`unknown`) |
| State & errors | Immutable models; errors are logged values; no `Log.*`/`println` of user text |
| Testing | `:core` JVM unit tests: filter goldens, section tracker (incl. Sinhala, emoji, Sheets commit/reset), HTML renderer, report-file append (`ReportFile`), retention, queue; the env parser is validated by the Gradle build itself (unknown key / invalid number fail the build) |

## Stack

| Name | Version |
| --- | --- |
| Device / platform | Galaxy J6+ (SM-J610F) verified via adb: Android 10, API 29, fingerprint samsung/j6primeltedd/j6primelte:10/QP1A.190711.020/J610FXXS8CVL1; default IME com.sec.android.inputmethod/.SamsungKeypad |
| minSdk / compile/target | 27 / 34 / 34 |
| Build | Gradle 9.6.1, AGP 9.2.1, Kotlin 2.4.0 (`:core`), JDK 17 target (built with Temurin 26) |
| Libraries | none required at runtime beyond `androidx.core` (no appcompat: no Activities) |
| Application id / service | `com.ax.research` (from `AX_SERVICE_ID`); Kotlin namespace stays `dev.axresearch.app` |
| Build variants | `debug` (debuggable, `.debug` suffix **not** used so the id stays `com.ax.research`) and `release` (minified off, signed with the debug keystore for sideloading) |

## Structural Seed

```text
axresearch/
  config/ax-research.env          # all keys, defaults, comments
  core/                           # kotlin-jvm, no android.*
    model/ filter/ reconstruct/ (SectionTracker, NodeState) report/ (DailyHtml) store/ (DropQueue, Counters, Retention) config/
  app/
    adapter/service/              # ObserverService, EventSnapshotter
    adapter/storage/              # StorageGateway (reports, logs, meta, sweep)
    adapter/ime/                  # ImeResolver
    runtime/                      # ObserverRuntime, ObserverConfig, DebugLog
```

## Capability → Architecture Map

| Capability | Lives in | Governed by |
| --- | --- | --- |
| FR-1/2/21 headless service, stop | manifest, `adapter/service`, `runtime` | AD-4, AD-10, AD-11 |
| FR-3 source, FR-6/7 observation | `adapter/service`, runtime router | AD-1, AD-3 |
| FR-4/5 keyboard | `adapter/ime`, `core/store/Counters` | AD-9 |
| FR-8–10 filter | `core/filter` | AD-1, AD-2 |
| FR-11/12/25 capture & reconstruction | `core/reconstruct` | AD-4, AD-5 |
| FR-15 report | `core/report`, `adapter/storage` | AD-6, AD-7 |
| FR-18/19/24 storage & retention | `adapter/storage` | AD-6 |
| FR-22 configuration | `config/`, `app/build.gradle.kts`, `runtime/ObserverConfig` | AD-12 |
| FR-23 debug log | `runtime/DebugLog` | AD-13 |

## Deferred
- Verifying reboot re-bind and lock-screen continuity (on-device; revision-2 test).
- Whether `getExternalFilesDir(null).parentFile` is writable on all Samsung builds (fallback exists and is logged).
- Android 11+ visibility of `Android/data` (not relevant to the J6+ on Android 10).
- Gboard/Helakuru IME id values (observed later in reports/debug log).
