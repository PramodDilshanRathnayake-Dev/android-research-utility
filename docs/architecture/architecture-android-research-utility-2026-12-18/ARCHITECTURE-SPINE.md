---
name: 'Android Accessibility Research Utility'
type: architecture-spine
purpose: build-substrate
altitude: initiative
paradigm: 'Hexagonal (ports & adapters) with a one-way, filter-first event pipeline'
scope: 'Whole v1 system: one Android app (AccessibilityService + 7-screen control UI) on a single Samsung Galaxy J6+'
status: final
created: '2026-12-18'
updated: '2026-12-18'
binds: [FR-1..FR-20, NFR-sensitive-filter]
sources: ['docs/prds/prd-android-research-utility-2026-12-18/prd.md']
companions: []
---

# Architecture Spine — Android Accessibility Research Utility

## Design Paradigm

**Hexagonal core with a pipes-and-filters ingress.** Every accessibility event flows one way: `Service adapter → Sensitive Field Filter → Router → (Passive logger | Session recorder) → Storage port`. Nothing downstream of the filter can see unfiltered text.

| Layer | Gradle module / package | May depend on |
| --- | --- | --- |
| Domain (pure Kotlin/JVM: models, filter rules, reconstruction, report rendering, session state machine) | `:core` | stdlib only |
| Adapters (Android: AccessibilityService, file storage, SAF, Settings.Secure) | `:app` `…/adapter` | `:core` |
| UI (7 screens, plain Views) | `:app` `…/ui` | `:core`, `ObserverRuntime` |

```mermaid
graph LR
  UI[ui] --> RT[ObserverRuntime]
  SVC[adapter.service] --> RT
  RT --> CORE[":core domain"]
  STORE[adapter.storage] --> CORE
  SVC --> CORE
  RT --> STORE
```

## Invariants & Rules

### AD-1 — Filter-first, type-enforced
- **Binds:** FR-6, FR-8, FR-9, FR-10, FR-12, FR-15, FR-16
- **Prevents:** any path that persists text without classification (the PRD's top NFR).
- **Rule:** Raw `CharSequence` from an `AccessibilityEvent`/`AccessibilityNodeInfo` never leaves `adapter.service`. It is converted at the boundary into `SafeText` (`Clear(text)` | `Withheld(reason)`). Every storage port, reconstruction input and report renderer accepts only `SafeText`/`ObservedEvent`, never `String` text. Withheld text has no text field to leak.

### AD-2 — Filter is fail-closed and has no off switch
- **Binds:** FR-8, FR-9, FR-10, Privacy screen
- **Prevents:** a config flag, exception path or unknown field class that persists text.
- **Rule:** Classification returns `Clear` only when positively non-sensitive (not `isPassword`, not auth/payment/OTP hints from `inputType`, hint text, label, viewId, or autofill hints, not an unclassifiable WebView node). Unknown, ambiguous, or any filter exception → `Withheld`. No setting, build flag or UI control disables or loosens the filter; Privacy screen is read-only status. Filter rules live in `:core` and are covered by golden tests.

### AD-3 — Single ingress, snapshot-then-queue
- **Binds:** FR-1, FR-3, FR-6, NFR-perf
- **Prevents:** main-thread jank, node-recycling bugs, unbounded memory, lost-event ambiguity.
- **Rule:** `onAccessibilityEvent` only reads what it needs from the event/node (synchronously, recycling nodes on API < 33), builds an immutable snapshot, and offers it to one bounded queue; a single worker thread does filtering and everything after. Queue-full drops the event and increments a persisted `droppedEvents` counter. No other code touches `AccessibilityNodeInfo`.

### AD-4 — One owner of session state
- **Binds:** FR-2, FR-11, FR-13, FR-14
- **Prevents:** two components disagreeing on whether a session is active.
- **Rule:** `SessionController` (in `:core`, driven by an injected `MonotonicClock`) is the only writer of session state: `Idle → Active(target, ttl, keyboardLabel) → Ended(Stopped | Expired)`. At most one session. TTL uses the monotonic clock, never wall time. The Router asks the controller per event; the UI only issues start/stop commands and observes state.

### AD-5 — Evidence-first reconstruction
- **Binds:** FR-12, FR-5, SM-1
- **Prevents:** a reconstruction that silently invents edits, hiding whether events were sufficient (the research question).
- **Rule:** The recorder stores per-event evidence (`fromIndex`, `addedCount`, `removedCount`, `beforeText` presence, full node text snapshot as `SafeText`, selection, composition hint) in the session raw log. The reconstructor derives `EditOp(Insert|Delete|Replace|Paste|Newline, index, text, ts, provenance)` where `provenance` is `EventFields` or `SnapshotDiff`; fields are preferred, diff is fallback, and the report shows which was used. Text is indexed and diffed in Unicode code points; display grouping is by grapheme cluster (`java.text.BreakIterator`) so Sinhala sequences and emoji are never split. Nodes are keyed by `(package, viewIdResourceName ?: windowId+className+position)`.

### AD-6 — Append-only files, one writer
- **Binds:** FR-6, FR-13, FR-18, FR-19, FR-20
- **Prevents:** concurrent writers corrupting stores; a database dependency.
- **Rule:** All persistence is UTF-8 JSONL (one record per line) in app-private storage via one `StorageGateway` (single writer thread). Layout: `diagnostics/YYYY-MM-DD.jsonl`, `sessions/<id>.raw.jsonl`, `reports/<id>.html|.txt`. Day rollover happens on write using the device's local date. Retention (default 12 months) is swept on service connect and on first write of a new day. Secure delete = overwrite with zeros, `fsync`, delete; documented as best-effort on flash storage. No Room/SQLite.

### AD-7 — Session raw data is short-lived; reports are the product
- **Binds:** FR-13, FR-15, FR-16
- **Prevents:** per-keystroke session data lingering on disk.
- **Rule:** On session end (stop or expiry) the report is generated from the raw log, then the raw log is securely deleted after the configured session-raw retention (default 0 = immediately after report). Reports and archive records may be retained per FR-19.

### AD-8 — Offline by construction
- **Binds:** all
- **Prevents:** accidental data egress.
- **Rule:** Manifest declares **no `INTERNET` permission**; `android:allowBackup="false"` and `dataExtractionRules` exclude all; only the AccessibilityService and launcher Activity are exported. No networking library, analytics or crash-reporting SDK is added. Export leaves the app only through the Storage Access Framework chosen by the owner.

### AD-9 — Keyboard identity is evidence, not assumption
- **Binds:** FR-4, FR-5
- **Prevents:** attributing events to the wrong keyboard.
- **Rule:** Every session/diagnostic record carries `keyboardLabel` (owner-supplied or `unknown`) **and** `imeHint` (current value of `Settings.Secure.DEFAULT_INPUT_METHOD` at event time, readable without permission). The two are stored side by side and never merged; statistics group by label, and flag label/hint mismatches. [ASSUMPTION: verify on device that the hint reflects the active IME for Samsung Keyboard, Gboard and Helakuru; Helakuru's component id is unknown until seen.]

### AD-10 — Immediate stop means the service stops
- **Binds:** FR-2, FR-14, FR-1
- **Prevents:** a "stop" that only hides UI.
- **Rule:** Immediate stop ends any active session (`Stopped`), sets runtime state `Stopped`, and calls `AccessibilityService.disableSelf()`; the Dashboard then shows the service as disabled and the owner re-enables it in Android Settings. A softer "pause" is not provided in v1. Dashboard status is read from the system's enabled-accessibility-services setting, not a cached flag.

### AD-11 — No out-of-app indicators
- **Binds:** FR-1, FR-11, UJ-2
- **Prevents:** scope creep into notifications or `SYSTEM_ALERT_WINDOW`.
- **Rule:** Service and session status appear only on the app's own screens (Dashboard, Service Status, Session Control). No notification, notification channel, in-app banner, or overlay window is created; the manifest requests no notification or overlay permission. [ADOPTED — owner decision.]

## Consistency Conventions

| Concern | Convention |
| --- | --- |
| Naming | Packages `…core.model|filter|session|reconstruct|report`, `…adapter.service|storage|notify|saf`, `…ui.<screen>`; classes `*Port` for interfaces owned by `:core`, `*Adapter` for Android implementations |
| Data & formats | Timestamps: epoch millis UTC (`Long`); TTL/elapsed: monotonic millis; ids: UUIDv4 strings; files UTF-8, `\n` line endings; JSON via `org.json` (platform) to avoid a dependency; unknown values are the literal `"unknown"`, never null/blank for `sourcePackage`/`keyboardLabel` |
| State & cross-cutting | Immutable models; state exposed as snapshots through `ObserverRuntime` (single in-process object, no DI framework); errors are values (`Result`) inside `:core`, logged to the diagnostics store as `lifecycle` records; no `println`/`Log` of user text, only ids and counts |
| Testing | `:core` is JVM-unit-tested; **trace replay**: a session raw log is a fixture, and the full pipeline (filter → reconstruct → report) must be reproducible from it without a device |

## Stack

<!-- SEED -->

| Name | Version |
| --- | --- |
| Device / platform | Galaxy J6+ (SM-J610F) verified via adb: Android 10, API 29, fingerprint samsung/j6primeltedd/j6primelte:10/QP1A.190711.020/J610FXXS8CVL1; default IME com.sec.android.inputmethod/.SamsungKeypad |
| minSdk | 27 (assumes Android 8.1+; raise only if device reports higher) |
| compileSdk / targetSdk | Latest stable at scaffold time (verify in Android Studio); behavior must be re-checked against API 27–29 runtime |
| Language / JDK | Kotlin (version bundled with the chosen AGP; verify at scaffold), JDK 17 |
| Android Gradle Plugin | Latest stable at scaffold; release notes list 9.5.x — [ASSUMPTION: unconfirmed, pin when creating the project] |
| Libraries | `androidx.appcompat`, `androidx.core` only; no Room, Compose, DI, networking, or JSON library |

## Structural Seed

```mermaid
graph TD
  A[AccessibilityService callback] -->|snapshot| Q[Bounded queue]
  Q --> W[Worker thread]
  W --> F[Sensitive Field Filter]
  F --> R[Router]
  R -->|no session| P[Passive logger]
  R -->|target pkg + session Active| S[Session recorder]
  P --> G[StorageGateway]
  S --> G
  S --> X[Reconstructor]
  X --> H[Report renderer HTML/TXT]
  H --> G
  G --> SAF[SAF export]
```

```text
axresearch/
  core/                      # kotlin-jvm module, no android.*
    model/                   # ObservedEvent, SafeText, EditOp, KeyboardLabel
    filter/                  # SensitiveFieldFilter + rules
    session/                 # SessionController, MonotonicClock port
    reconstruct/             # Reconstructor, grapheme utils
    report/                  # HtmlReport, TxtReport
  app/
    adapter/service/         # ObserverService, EventSnapshotter, ImeHintReader
    adapter/storage/         # StorageGateway, JsonlStore, SecureDelete, RetentionSweeper
    adapter/saf/
    runtime/                 # ObserverRuntime (wiring, StateFlow-like observers)
    ui/                      # dashboard, service, diagnostics, keyboards, session, archive, privacy
```

## Capability → Architecture Map

| Capability / Area | Lives in | Governed by |
| --- | --- | --- |
| FR-1–FR-3 service, stop, source package | `adapter/service`, `runtime` | AD-3, AD-10 |
| FR-4–FR-5 keyboard labeling/stats | `core/model`, `adapter/service/ImeHintReader` | AD-9 |
| FR-6–FR-7 passive diagnostics | Router → Passive logger → `StorageGateway` | AD-1, AD-3, AD-6 |
| FR-8–FR-10 sensitive filter | `core/filter` | AD-1, AD-2 |
| FR-11–FR-14 sessions | `core/session`, `core/reconstruct` | AD-4, AD-5, AD-7 |
| FR-15–FR-16 reports | `core/report` | AD-1, AD-5 |
| FR-17 diagnostics screen | `ui/diagnostics` | AD-6 (read via gateway) |
| FR-18–FR-20 archive/retention/SAF | `adapter/storage`, `adapter/saf` | AD-6, AD-7, AD-8 |

## Deferred

- Samsung battery/"unrestricted" setup guidance and Dashboard warning heuristics — needs on-device observation.
- Exact `AccessibilityServiceInfo` flags/event-type mask — tune during the thin slice against real events.
- Whether WebView password detection needs extra heuristics — decided after FR-10 device tests.
- Session TTL bounds/default and queue size — pick during build; must stay in config constants.
- Screen layouts and visual design — plain Views, no spec needed.
- Device-bound enrollment, notifications/overlay indicators, multi-session — out of scope for v1 (PRD §6.2).
