---
title: Android Accessibility Research Utility
status: final
created: 2026-12-18
updated: 2026-12-18
---

# PRD: Android Accessibility Research Utility
*Working title — confirm.*

## 0. Document Purpose

This PRD defines a personal, offline, background-first Android research utility that observes AccessibilityService events on one device (a Samsung Galaxy J6+) to study how different keyboards expose text-editing behaviour to accessibility consumers. It is written for a single reader who is both the product owner and the sole developer, so it favors testable requirements over process. Features are grouped, Functional Requirements (FR-N) are numbered globally and stable across reorganization, and every place this document infers rather than confirms is tagged `[ASSUMPTION]` and indexed in §9. Known Android platform limitations that bound what any implementation can promise are captured in §4.9 and referenced from the relevant features. There is no prior UX spec, architecture doc, or brief — this PRD is the first planning artifact.

## 1. Vision

Android accessibility services are the only general-purpose, cross-app window onto how a user is typing — but "general-purpose" does not mean "uniform." Samsung Keyboard, Gboard, and Helakuru each have their own ideas about which AccessibilityEvents to fire, how they represent Sinhala Unicode composition, how they batch predictive-text replacements, and how much of that they even expose. Nobody has mapped that behaviour rigorously, on this device, for this trio of keyboards.

This utility is a background AccessibilityService with a minimal control UI, built to answer that question directly: for a given keyboard, on this device, can the text-change events accessibility exposes be reconstructed into an accurate account of what was typed, edited, and deleted? It runs continuously once enabled, logs what it sees, and — only when the owner explicitly starts a time-boxed capture session against one named app — reconstructs and reports the full editing sequence for that session. It is deliberately not a typing app, not a keyboard, and not a test harness with its own text field: it studies real keyboards typing into real, already-installed apps, because anything else would not answer the question it exists to answer.

The payoff is a concrete, evidence-based map of accessibility-event fidelity across three keyboards and two scripts (Latin and Sinhala, plus emoji) on one real device — useful for anyone building accessibility-based tooling, and a foundation the owner can extend later if the research holds up.

## 2. Target User

### 2.1 Jobs To Be Done

- As the device owner and sole user, I want to turn on background accessibility observation and see, continuously, what AccessibilityEvents are firing across the apps I use — so I can build an evidence base about keyboard behaviour without writing throwaway logging code every time.
- As the researcher, when I want a precise answer for one app and one keyboard, I want to start a bounded, visible capture session, type naturally, stop it, and get back a report that shows exactly what was typed, edited, and deleted, and in what order — so I can judge whether accessibility events are reconstructable at all.
- As the person who will reuse this device for everyday things (e-mail, chat, banking) between research sessions, I want an absolute guarantee that password and other sensitive fields are never written to disk, in any mode — so flipping the service on does not turn my own phone into a keylogger of my own credentials.
- As the only maintainer, I want the service's status, enrollment (if any), and active sessions to be visibly obvious at all times, with an immediate stop control — so I never lose track of whether the device is being observed.

### 2.2 Non-Users (v1)

- Other people. This is a single-owner tool on a single, personally-owned device; it is not built, reviewed, or intended for distribution, multi-user deployment, or use on a device the owner does not physically control.
- Anyone needing Play Store distribution, remote management, or a licensing/enrollment system — explicitly out of scope (§6.2).

### 2.3 Key User Journeys

*Single-operator personal tool — journeys are kept to one-sentence JTBD restatements rather than full numbered UJ narratives, per the project's scope.*

- **UJ-1.** The owner enables the Accessibility Service once via Android Settings, confirms on the Dashboard that it is running, and leaves it running in the background while using the phone normally; passive diagnostics accumulate with no further action.
- **UJ-2.** The owner opens an installed app (e.g. a notes app, a messaging app, a browser form), starts a capture session against that app's package from the Background Capture Session Control screen, types a mixed Sinhala/English/emoji passage using Helakuru, stops the session, and opens the generated HTML report to see red (deleted) and green (retained) characters against the original keystroke sequence.
- **UJ-3.** The owner repeats UJ-2 with Samsung Keyboard and then Gboard on the same target app and passage, and compares the three reports and the Keyboard Compatibility Summary screen to judge which keyboard's events reconstruct most faithfully.

## 3. Glossary

- **Accessibility Service** — The single Android `AccessibilityService` this utility implements; the primary operating mode. Runs independently of the app's visible Activity.
- **Passive Diagnostics** — The default, always-on background mode. While the Accessibility Service is enabled, it continuously logs event metadata **and raw event text** for monitored apps, subject to the Sensitive Field Filter (§4.4). Distinct from a Capture Session.
- **Capture Session** — An explicit, owner-started, time-limited, single-target data-collection window (§4.6) during which the service additionally reconstructs the full edit sequence for one allowlisted Target App and produces a Session Report on stop or expiry.
- **Target App** — The single app package a Capture Session is bound to for its duration. May be any app installed on the Test Device (§3, Test Device) — there is no restriction to apps the owner authored. Selected explicitly per session; never inferred.
- **Test Device** — The Samsung Galaxy J6+ the owner personally owns and uses for this research. "Apps you control" throughout this PRD means "apps installed on the Test Device," not "apps the owner authored."
- **Sensitive Field Filter** — The privacy layer (§4.4) that detects password/authentication/payment/ambiguous input fields and guarantees their text is never persisted, in either Passive Diagnostics or a Capture Session.
- **Keyboard** — One of the three IMEs under study: Samsung Keyboard, Gboard, Helakuru. The Accessibility Service generally cannot identify which IME is active (§4.9); keyboard identity is inferred from observable signals or labeled by the owner at the start of a session.
- **Session Report** — The HTML and plain-TXT output of a completed Capture Session: deleted characters in red, final retained characters in green, the original editing sequence preserved, and the final reconstructed text shown separately.
- **Diagnostic Archive** — A daily, timestamped, UTF-8 bundle of Passive Diagnostics and Session Reports, retained per a configurable policy and securely deletable.

## 4. Features

### 4.1 Background Accessibility Service

**Description:** The utility's only operating mode is a native `AccessibilityService`. It is activated by the owner through Android's own Accessibility Settings (this app never auto-enables itself), runs independently of any visible Activity, survives normal lifecycle events including device restarts (re-registering, not auto-launching, after reboot per platform rules — see §4.9), and exposes its status and an immediate stop control on the Dashboard. There are no notifications, banners, or overlays — status is only shown inside the app's own screens. It never replaces, modifies, or overlays the existing keyboard UI, and the utility itself contains no text-entry field of any kind — not even for testing (§4.9, §6.2).

**Functional Requirements:**

#### FR-1: Service activation and status
The owner can enable the Accessibility Service via Android Settings, and the app surfaces live status (running / stopped / permission revoked) on the Dashboard and Accessibility Service Status screen. Realizes UJ-1.

**Consequences (testable):**
- Dashboard reflects actual `AccessibilityServiceInfo` enablement state within 2 seconds of a settings change, verified by polling or callback, not just a cached flag.
- If Android disables the service (user action, OS policy, crash), the Dashboard shows "stopped" and the owner is not told anything is running when it is not.

#### FR-2: Immediate stop
The owner can stop all accessibility observation — passive diagnostics and any active Capture Session — from a single, always-reachable control, with no confirmation dialog delay beyond a single tap.

**Consequences (testable):**
- Stop halts new event processing within 1 second and ends any active Capture Session, marking it "stopped early" rather than "expired" in its metadata.

#### FR-3: Source app identification
For each AccessibilityEvent, the service records the source package name where the platform exposes it, and records "unknown" rather than guessing when it does not.

**Consequences (testable):**
- Every stored diagnostic record has a non-null `sourcePackage` field that is either a real package name or the literal "unknown" — never blank, never fabricated.

**Feature-specific NFRs:**
- Must not crash or hang the host app when accessibility events arrive faster than they can be processed; excess events are dropped with a counted "dropped events" diagnostic rather than blocking.

### 4.2 Keyboard Compatibility Diagnostics

**Description:** Investigates, for Samsung Keyboard, Gboard, and Helakuru, which AccessibilityEvent types and fields are actually available: text-change events, composition events, Unicode/Sinhala character sequences, emoji representation, multiline editing, and predictive-text/autocorrection behaviour. Because the Accessibility Service generally cannot read which IME is currently active (§4.9), keyboard identity for any given observation is either inferred from observable signals (e.g. event shape, timing patterns) or explicitly labeled by the owner when starting a Capture Session. This feature's output accumulates as structured statistics rather than a one-off report, so compatibility knowledge builds across many sessions.

**Functional Requirements:**

#### FR-4: Keyboard labeling at session start
When starting a Capture Session, the owner can optionally label which keyboard they are about to use; the label is stored with the session and used to tag all events collected during it.

**Consequences (testable):**
- An unlabeled session stores `keyboard: unknown` rather than guessing.
- A labeled session's Session Report and diagnostic record both show the owner-supplied label.

#### FR-5: Per-keyboard event-availability statistics
The utility aggregates, per labeled keyboard, counts of which AccessibilityEvent types and fields were observed (e.g. `TYPE_WINDOW_CONTENT_CHANGED` with `getText()` populated vs. empty, presence/absence of composition spans) across all sessions.

**Consequences (testable):**
- The Keyboard Compatibility Summary screen can show, for each of the three keyboards (once each has at least one labeled session), a count of sessions and a breakdown of which event types/fields were present vs. absent.

**Notes:** `[NOTE FOR PM]` This feature's statistical value depends entirely on the owner actually running sessions against all three keyboards over time — it is not a one-shot test.

### 4.3 Passive Diagnostics (background, all monitored apps)

**Description:** Outside of an explicit Capture Session, the service runs continuously and persists diagnostic records for events from monitored apps — event type, source package, timestamp, view class, and raw event text (not metadata-only). This is a deliberate, confirmed widening of scope from the source master prompt's original metadata-only default, accepted because the Test Device (§3) is dedicated to this research and is not used for the owner's ordinary daily accounts or communications — so the privacy trade-off that would matter on a daily-driver phone does not apply here. The Sensitive Field Filter (§4.4) still applies identically and without exception: password/authentication/payment/ambiguous fields are never persisted, in Passive Diagnostics exactly as in a Capture Session.

**Functional Requirements:**

#### FR-6: Continuous diagnostic logging
While the Accessibility Service is enabled and no Capture Session is active, the service logs event type, source package, timestamp, view class (where available), and redacted/raw text for each qualifying event, subject to FR-9's sensitive-field exclusion.

**Consequences (testable):**
- A password field on screen during Passive Diagnostics produces a diagnostic record with `text: null` and `sensitive: true` — never the actual characters typed.
- A non-sensitive field's record contains the actual observed text, timestamped and package-tagged.

#### FR-7: Event frequency statistics
The utility maintains running counts of events by type and by source package, viewable on the Application Event Diagnostics screen.

**Consequences (testable):**
- Counts persist across app restarts and are not reset except by an explicit owner action (e.g. clearing an archive).

**Feature-specific NFRs:**
- Passive logging must not noticeably degrade typing responsiveness in other apps; event processing happens off the main/UI thread of the host app and never blocks the source app's input pipeline (accessibility services run out-of-process from the target app regardless, but internal processing must still not back up).

### 4.4 Sensitive Input Protection

**Description:** A mandatory, always-on privacy filter that sits between every accessibility event and persistent storage, in both Passive Diagnostics and Capture Sessions, with no configuration path to disable it. It detects password-flagged nodes, excludes other authentication-related fields it can identify, redacts values it cannot confidently classify, and documents where Android simply does not expose enough metadata to classify reliably (native fields vs. WebView fields differ here — §4.9).

**Functional Requirements:**

#### FR-8: Password-field detection
The service checks `AccessibilityNodeInfo.isPassword()` (and the equivalent signal for WebView-rendered fields where exposed) for every text-bearing node before any text from that node is processed for storage.

**Consequences (testable):**
- Any node where `isPassword()` is true never has its text written to a diagnostic record, a Session Report, or a TXT export, under any mode.

#### FR-9: Conservative classification of ambiguous fields
Fields the service cannot confidently classify as non-sensitive (e.g. a numeric field near text like "code," "OTP," "CVV," "PIN" in nearby labels, or an unlabeled WebView input) are treated as sensitive by default and excluded from persistence.

**Consequences (testable):**
- A field with ambiguous signals produces a record with `text: null, sensitive: true, classification: "ambiguous"` rather than persisting a guess.

#### FR-10: Cross-surface coverage
Sensitive-field detection is tested against both native Android input fields and WebView-rendered fields, with documented limitations where WebView exposes insufficient metadata (§4.9).

**Consequences (testable):**
- A test pass against at least one native password field and one WebView-rendered password field (in an app the owner controls on the Test Device) confirms neither is persisted, and the WebView limitation (if any) is written down, not silently accepted.

**Feature-specific NFRs:**
- This filter's correctness is the single highest-priority NFR in the whole product — a regression here is treated as a release blocker, not a bug to triage later.

### 4.5 Background Capture Sessions

**Description:** The owner-controlled, bounded mechanism for deep, single-app research. A session is explicitly started by the owner, bound to one Target App (any app installed on the Test Device — §3), and time-limited with a TTL. Active state and remaining TTL are shown on the Background Capture Session Control screen only — no notification, banner, or overlay indicator (owner decision). During the session, the service transiently processes accessibility text events to reconstruct character insertion, deletion, replacement, composition (where exposed), copy/paste, and Enter-key line breaks for that Target App only — Sinhala Unicode and emoji handled without corruption. Raw text may be persisted for the session's non-sensitive fields only; the Sensitive Field Filter (§4.4) applies without exception. The session expires automatically at its TTL if not stopped first, and session data is securely deleted once its report has been generated and any retention window (§4.8) has elapsed.

**Functional Requirements:**

#### FR-11: Session start, target, and TTL
The owner starts a session from the Background Capture Session Control screen, selecting a Target App package (any app on the Test Device) and a TTL (sensible default, owner-adjustable within a bounded range).

**Consequences (testable):**
- A session cannot be started without an explicit Target App selection — there is no "capture everything" session mode.
- The Background Capture Session Control screen shows the session's active status and remaining TTL while it is open.

#### FR-12: Editing-sequence reconstruction
For the active Target App, the service infers insertions, deletions, replacements, and (where the keyboard exposes them) composition-span updates, copy/paste events, and Enter-key line breaks, preserving the order they occurred in.

**Consequences (testable):**
- A test passage typed, partially deleted, and corrected during a session reconstructs to a sequence that a human reviewer agrees matches what was actually done, for at least one keyboard (the thin slice in §6.1).
- Sinhala conjunct/vowel-sign sequences and at least one multi-codepoint emoji survive reconstruction without character corruption.

#### FR-13: Automatic expiry and secure deletion
A session that reaches its TTL without being stopped ends automatically, is marked "expired" (not "stopped early"), generates its report from whatever was captured, and its raw underlying event data is securely deleted after the report is generated and any configured retention period elapses.

**Consequences (testable):**
- No raw per-keystroke session data exists on disk past its retention window; only the generated Session Report (and/or TXT export) and summary metadata remain.

#### FR-14: Immediate session stop
The owner can stop an active session immediately from the same screen that started it; a stopped session still generates a report from data captured up to that point.

**Consequences (testable):**
- Stopping mid-passage still produces a valid, openable Session Report reflecting only what was captured before the stop.

**Out of Scope:**
- Multiple simultaneous sessions against different Target Apps. One session at a time. `[NON-GOAL for MVP]`

### 4.6 Session Reporting (HTML / TXT)

**Description:** Every completed Capture Session produces a human-readable report in two formats: an HTML report with deleted characters shown in red, final retained characters in green, the original editing sequence preserved in reading order, and the final reconstructed text displayed separately; and a plain-TXT export of the final text (and, for research value, the sequence) for easy diffing or storage outside the app.

**Functional Requirements:**

#### FR-15: HTML report generation
On session stop or expiry, the utility generates an HTML report per session showing color-coded deleted (red) and retained (green) characters against the full original editing sequence, plus the final text in its own section.

**Consequences (testable):**
- Opening the HTML report in any standards-compliant browser renders correctly with no external network dependency (fully offline, inline styles/assets).

#### FR-16: Plain-TXT export
The same session also produces a plain-TXT file containing, at minimum, the final reconstructed text, UTF-8 encoded.

**Consequences (testable):**
- The TXT file opens correctly in a plain text editor and round-trips Sinhala and emoji characters without mojibake.

### 4.7 Diagnostics and Keyboard Summary Viewing

**Description:** Screens for reviewing what Passive Diagnostics and Capture Sessions have produced: raw-ish event diagnostics (type, source, timestamp, view class, frequency) and the aggregated Keyboard Compatibility Summary (§4.2). Not a configuration surface — read-only review.

**Functional Requirements:**

#### FR-17: Application Event Diagnostics screen
Shows recent and aggregate event diagnostics, filterable by source package and event type.

**Consequences (testable):**
- Filtering by a specific package shows only that package's records, verified against the underlying stored count.

### 4.8 Logging, Archival, and Retention

**Description:** Daily diagnostic archives with timestamped filenames, covering Passive Diagnostics and Session Reports, stored in application-private storage, UTF-8 encoded, with owner-configurable retention and secure deletion, plus export via Android's Storage Access Framework so the owner can pull archives out to inspect or back up elsewhere.

**Functional Requirements:**

#### FR-18: Daily archive creation
At a daily boundary, the utility bundles the day's Passive Diagnostics and any Session Reports into a timestamped archive (e.g. `YYYY-MM-DD.archive`) in application-private storage.

**Consequences (testable):**
- An archive for a given day exists, is named per the convention, and contains that day's records — verified by inspecting its contents after a day boundary in testing (simulated clock acceptable for dev testing).

#### FR-19: Configurable retention and secure deletion
The owner can set a retention period, defaulting to 12 months; archives older than the retention window are securely deleted automatically, and the owner can trigger secure deletion of any archive manually from the Log Archive Viewer.

**Consequences (testable):**
- An archive past its retention window is gone (file overwritten/removed, not just unlinked-and-recoverable, to the extent Android's filesystem allows) on the next scheduled check.

#### FR-20: SAF export
The owner can export any archive (HTML, TXT, or both) via Android's Storage Access Framework to a destination of their choosing.

**Consequences (testable):**
- A SAF export produces a file at the owner-chosen destination with content identical to the in-app archive.

### 4.9 Known Android Platform Limitations (documented, not solved)

**Description:** These are not bugs to fix; they are facts about the platform this PRD requires the eventual implementation to document plainly rather than paper over, because they bound what the research (§4.2) can honestly claim.

- AccessibilityEvent generally exposes the **source app's** package, not the **active IME's** package — keyboard identity (§4.2) is inference or owner-labeling, never a platform guarantee.
- Samsung Keyboard, Gboard, and Helakuru are not guaranteed to fire identical text or composition events for equivalent user actions; the Keyboard Compatibility Summary exists precisely because this cannot be assumed.
- WebView password/sensitive-field metadata can be incomplete, which is why FR-9's conservative default exists and why FR-10 requires explicit WebView testing.
- An AccessibilityService is system-bound and user-enabled — it is not an invisible background daemon; it can be disabled by the OS, by the user, or by battery optimization without the app's cooperation, which is why FR-1's status display must reflect reality, not an assumed state.
- Samsung's battery optimization may suspend or throttle the service; the eventual implementation must document the exact user-facing settings (e.g. "unrestricted battery usage" for this app) required for reliable background operation, and the Dashboard should surface when those settings look wrong.
- Background execution restrictions (Doze, App Standby) apply like any other app; transparent status and the immediate-stop control (FR-1, FR-2) exist partly to make these restrictions visible rather than silently-degrading.

## 5. Non-Goals (Explicit)

- This is not a keyboard, an input method, or a replacement for any keyboard UI.
- This is not an in-app typing or text-entry test harness of any kind — there is no text field anywhere in this utility for the owner to type into for testing purposes. All typing under study happens in real, already-installed apps on the Test Device.
- This is not a multi-user, multi-device, Play-Store-distributed, or remotely managed product.
- This is not a licensing or device-enrollment system — see §6.2.
- This does not claim to be an invisible or unkillable background service; §4.9 documents why that is not how AccessibilityServices work.
- This does not attempt to defeat or work around any app's legitimate password/secure-field protections — the opposite is a mandatory requirement (§4.4).

## 6. MVP Scope

### 6.1 In Scope — sequenced around the riskiest assumption

The single assumption this entire research tool depends on is: *accessibility events carry enough text-change data to reconstruct edit sequences, across Samsung Keyboard, Gboard, and Helakuru, including Sinhala composition.* Everything is sequenced so that assumption is tested first, cheaply, before any investment in archival, reporting polish, or broader diagnostics.

1. **Thin vertical slice (validate the assumption):** Accessibility Service (FR-1–FR-3) + a single hardcoded/allowlisted Target App + minimal event logging + a manual reconstruction check (even console/log output, no polished UI) on the physical Galaxy J6+, with one keyboard first. **Go/no-go point:** if this keyboard's events cannot be reconstructed with reasonable fidelity, the whole capture-session design (§4.5) needs rethinking before more is built.
2. Extend the slice to all three keyboards (FR-4, FR-12) and to Sinhala + emoji passages, still on the J6+, still minimally.
3. Sensitive Input Protection (§4.4, FR-8–FR-10) — mandatory before any broader passive logging, since §4.3 persists raw text by default.
4. Passive Diagnostics (§4.3, FR-6–FR-7) and Keyboard Compatibility statistics (FR-5).
5. Full Capture Session lifecycle (FR-11, FR-13, FR-14) and Session Reporting (§4.6).
6. Archival, retention, secure deletion, SAF export (§4.8) — required for v1 per the owner, but correctly sequenced after the research pipeline works, not before.
7. Minimal UI across the 7 screens (§10, below) wrapping the above.

### 6.2 Out of Scope for MVP

- **Device-bound enrollment** (Android ID read, installation-specific Keystore key, signed enrollment record, startup validation, owner reset flow) — explicitly removed from this PRD's scope at the owner's direction. It defended against multi-device/unauthorized-copy scenarios that don't apply to a single personally-owned device running a private APK. `[NOTE FOR PM]` Revisit only if this utility is ever shared with or run by someone other than the owner.
- A separate debug-only test APK — the owner chose real, already-installed apps on the Test Device as the test surface instead (§4.5, §4.9/Section 14 reasoning in the source material).
- Simultaneous multi-session capture.
- Any cloud dependency, license server, or remote management — offline-only, confirmed from the source material.
- IMEI or restricted hardware-serial identifiers — never used, consistent with dropping device enrollment entirely.

## 7. Success Metrics

This is a single-owner research tool; success is evidentiary, not usage-scale.

**Primary**
- **SM-1:** For each of the three keyboards, there exists at least one completed, owner-reviewed Capture Session whose Session Report the owner judges to accurately reflect what was actually typed (including at least one Sinhala passage and one emoji). Validates FR-12, FR-15.
- **SM-2:** The Sensitive Field Filter has been explicitly tested against at least one native password field and one WebView password field on the Test Device, with zero instances of sensitive text found in any diagnostic record, archive, or report. Validates FR-8, FR-9, FR-10.

**Secondary**
- **SM-3:** The Keyboard Compatibility Summary screen can state, in plain language, which of the three keyboards exposes the richest accessibility event data and which exposes the least — the actual research answer this project exists to produce. Validates FR-5.

**Counter-metrics (do not optimize)**
- **SM-C1:** Number of apps monitored, or volume of Passive Diagnostics text persisted, is not a target to maximize — Passive Diagnostics capturing raw text by default (§4.3) is a scope decision specific to a dedicated test device, not a feature to expand further or carry over to any future daily-driver deployment. Counterbalances SM-1/SM-3 so "more data" is never treated as inherently better than "correct, minimal data."

## 8. Open Questions

All items originally raised here have been resolved for v1; none are blocking implementation. Retained as a log of calls made, not as open blockers:

1. ~~Passive Diagnostics text-capture scope~~ — **Resolved:** confirmed as-is (§4.3). The Test Device is dedicated to this research, not used for the owner's daily accounts, so the wider default is accepted without further scoping.
2. Device restart behaviour: Android does not let apps silently self-enable accessibility services (§4.9), so after reboot the Dashboard shows the service needs re-enabling; no notification, no blocking modal. `[ASSUMPTION]` — low-stakes UX call, revisit only if it proves annoying in practice.
3. ~~Retention default~~ — **Resolved:** 12 months (FR-19).
4. Keyboard Compatibility Summary screen: kept as its own screen (§10) rather than folded into Diagnostics, since the two serve different questions (raw event review vs. cross-keyboard comparison). `[ASSUMPTION]` — cheap to merge later if it turns out to be redundant.

## 9. Assumptions Index

- §2.3 — User journeys kept to one-sentence JTBD restatements rather than full numbered narratives, given single-operator scope.
- §4.3, §7 (SM-C1), §8.1 — Passive Diagnostics persists raw text by default for all monitored apps; confirmed by the owner given the Test Device is dedicated to this research.
- §6.1, step order — Milestones re-sequenced so the reconstruction-fidelity question is tested before archival/reporting/UI investment, per the owner's explicit risk-first instruction.
- §6.2 — Device-bound enrollment fully removed rather than deferred to "v2," since the owner called it optional/removable rather than "not yet."
- §8.2 — Reboot behaviour resolved as Dashboard status only, no notification or blocking prompt; not independently confirmed by the owner, revisit if it annoys in practice.
- §8.4, §10 — Screens finalized as the original 8 minus Device Enrollment (= 7), with Keyboard Compatibility Summary kept as its own screen; not independently confirmed by the owner, cheap to merge later.
- §8.3, FR-19 — Retention default set to 12 months per the owner's explicit answer.

## 10. Minimal UI — Screens

*Information-architecture note, not a full IA section — single-operator control surface, not a consumer app.*

1. **Dashboard** — service status, device/session summary at a glance.
2. **Accessibility Service Status** — detailed enable/disable state, battery-optimization warnings (§4.9).
3. **Application Event Diagnostics** — FR-17.
4. **Keyboard Compatibility Summary** — FR-5 (pending confirmation it stays separate, §8.4).
5. **Background Capture Session Control** — start/stop, Target App selection, TTL/status, redaction-status display, report trigger, immediate stop. Scope strictly bounded to these controls, per the source material — no text-entry field here either.
6. **Log Archive Viewer** — §4.8.
7. **Privacy and Security Settings** — Sensitive Field Filter status/behaviour visibility (not a way to weaken it — FR-8–FR-10 have no disable switch).

*(Device Enrollment screen removed per §6.2.)*
