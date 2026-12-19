# com.ax.research — build and device test guide (headless service, revision 2)

`com.ax.research` has **no UI and no launcher icon**. It is an Accessibility service that writes:

| Path (device) | Content |
| --- | --- |
| `/Android/data/com.ax.research/reports/report-<date>.html` | daily report, appended all day |
| `/Android/data/com.ax.research/logs/debug-<date>.log` | daily debug / trace log (never contains typed text) |
| `/Android/data/com.ax.research/metadata/state.json` | run id + heartbeat + clean-stop marker |

**Where in the file manager:** open *My Files* (Samsung) → **Internal storage** → `Android` → `data` → `com.ax.research`. This is the phone's built-in storage — no SD card is needed or used. (`/sdcard` and `/storage/emulated/0` in adb commands are just technical names for that same Internal storage, not a memory card.) On Android 10 (J6+) `Android/data` is visible; Android 11+ hides it. If the folders are missing, check the debug log's `storage` line: `fallbackToInternal=true` means files went to the app's private area instead (reachable only via `adb run-as` on the debug build).

## 1. Fresh build from source

Prerequisites: JDK 17+ (this Mac uses Temurin 26: `export JAVA_HOME=/Library/Java/JavaVirtualMachines/temurin-26.jdk/Contents/Home`), Android SDK with platform 34 (`local.properties` → `sdk.dir=…`), Gradle wrapper (`./gradlew`) or system `gradle`.

### 1.1 Configure (optional)
All settings are build-time values in `config/ax-research.env` (every key, default and comment is in that file). To change values only on this Mac, put overrides in `config/ax-research.local.env` (git-ignored), e.g.:

```
AX_DEBUG_LEVEL=INFO
AX_SECTION_IDLE_MS=15000
```
A change needs a rebuild. Unknown keys or invalid numbers fail the build.

### 1.2 Clean build — debug
```bash
./gradlew clean :core:test :app:assembleDebug
```
Output: `app/build/outputs/apk/debug/app-debug.apk` (debuggable: `adb shell run-as com.ax.research …` works).

### 1.3 Clean build — release ("normal" mode)
```bash
./gradlew clean :core:test :app:assembleRelease
```
Output: `app/build/outputs/apk/release/app-release.apk` (not debuggable; signed with the local debug keystore so it sideloads without a release key).

Android Studio: *Build ▸ Select Build Variant* → `debug` or `release` → *Build ▸ Build APK(s)*. Use `gradle` instead of `./gradlew` if the wrapper is not executable.

Both variants have the same application id, so switch with `adb install -r` (same signing key). If Android refuses (signature mismatch from an older install) run `adb uninstall com.ax.research` first — this deletes the app's files.

## 2. Install, start, stop

```bash
adb devices
adb shell getprop ro.build.version.sdk          # expect 29 on the J6+
adb install -r app/build/outputs/apk/debug/app-debug.apk      # or .../release/app-release.apk
```
The old revision-1 app (`dev.axresearch.app`) is a different package; uninstall it (`adb uninstall dev.axresearch.app`) so only one service is observing.

**Grant the Contacts permission (once per install).** The service has no UI, so the runtime permission `READ_CONTACTS` (used only to show a chat contact's phone number, FR-26) is granted by adb. Without it the report still works and shows conversation titles only; the debug log then has a one-time WARN `READ_CONTACTS not granted`.
```bash
adb shell pm grant com.ax.research android.permission.READ_CONTACTS
adb shell dumpsys package com.ax.research | grep READ_CONTACTS     # expect "granted=true"
```
Re-run it after every `adb uninstall` + install (a plain `adb install -r` keeps it). To skip numbers entirely set `AX_PEER_NUMBER_LOOKUP=OFF`; to turn the feature off set `AX_PEER_PACKAGES=` (empty).

**Start** = install + enable the service. Either way:
- Manually: Settings → Accessibility → Installed services → **com.ax.research** → On → accept the warning. (This is also how you turn it off: **Stop** = switch it Off.)
- Or by adb (replaces the list of enabled services — append if you use others):
```bash
adb shell settings put secure enabled_accessibility_services com.ax.research/dev.axresearch.app.adapter.service.ObserverService
adb shell settings put secure accessibility_enabled 1
```
The three adb steps in order for a fresh install: `adb install -r …apk`, then `pm grant … READ_CONTACTS`, then the two `settings put secure …` lines above. Stop by adb: `adb shell settings put secure enabled_accessibility_services ""`.

Battery (Samsung): keep **Settings → Apps → com.ax.research → Battery → Unrestricted** (and not in "sleeping/deep sleeping apps"). Change it manually at any time.

No icon appears on the home screen; confirm with `adb shell pm list packages com.ax.research` and the Accessibility entry.

## 3. Reading the output

On the phone: My Files → Internal storage → `Android/data/com.ax.research/reports/` → open `report-<today>.html` in a browser.
From the Mac:
```bash
adb shell ls -l /sdcard/Android/data/com.ax.research/reports /sdcard/Android/data/com.ax.research/logs /sdcard/Android/data/com.ax.research/metadata
```

Pull each sub-folder **into** its own folder under `./device-out`. `adb pull <dir>/. <dest>/` copies the files and merges them into what is already there: same-named files (today's growing report/log) are overwritten, and files that are no longer on the phone (removed in §3.1) are **kept** on the Mac. Do not pull the whole `com.ax.research` folder into `./device-out`.
```bash
mkdir -p ./device-out/reports ./device-out/logs ./device-out/metadata
adb pull /sdcard/Android/data/com.ax.research/reports/. ./device-out/reports/
adb pull /sdcard/Android/data/com.ax.research/logs/.    ./device-out/logs/
adb pull /sdcard/Android/data/com.ax.research/metadata/. ./device-out/metadata/
```

### 3.1 Remove pulled reports from the device
Only after confirming the pull worked (`ls ./device-out/reports ./device-out/logs`), delete the copies on the phone. Leave `metadata/` alone (the service's heartbeat file).
```bash
# reports only
adb shell 'rm -f /sdcard/Android/data/com.ax.research/reports/report-*.html'
# reports and debug logs
adb shell 'rm -f /sdcard/Android/data/com.ax.research/reports/report-*.html /sdcard/Android/data/com.ax.research/logs/debug-*.log'
# check they are gone
adb shell ls -l /sdcard/Android/data/com.ax.research/reports /sdcard/Android/data/com.ax.research/logs
```
If the service is On, today's files are simply recreated on the next write (reports: after the next section is written, within ~30 s of typing; log: immediately). To avoid losing the current open sections, switch the service Off first (or wait ~30 s after typing). Deleting is permanent; the Mac copy in `./device-out` is then the only one (later pulls only add or overwrite, they never remove it).

Section layout in the HTML (one block per field and keyboard; the header row is mid-grey and the two rows below it light grey so sections are easy to tell apart): header row `app · field · keyboard · start · end · event count`, then **Typing text** (retained green, deleted red/struck) and **Final Text**. A section is written after `AX_SECTION_IDLE_MS` (default 30 s) without edits, or when you switch keyboard/field, or when the service stops — so wait ~30 s before looking.

## 4. Test checklist

### 4.1 Service up
- [x] Accessibility lists **com.ax.research**, status On; no home-screen icon, no notification.
- [x] `debug-<today>.log` has `process start`, `config`, `storage root=/storage/emulated/0/Android/data/com.ax.research fallbackToInternal=false`, `service_connected run=…`.
- [x] `metadata/state.json` exists and `lastHeartbeat` advances every ~60 s.

### 4.2 Reconstruction per keyboard (Samsung done in rev. 1; repeat for Gboard and Helakuru when installed)
In any installed app (Notes, Messages, Chrome form…): type `Hello world`; delete `world`, type `there`; Enter; second line; Sinhala `සිංහල අකුරු` incl. `ක්‍ෂ`/`ශ්‍රී`; `👍🏽` and `😀`; paste a sentence; accept an autocorrect. Wait ~30 s, then check:
- [x] The section shows the **keyboard name actually used** (e.g. Samsung Keyboard / Gboard / Helakuru) and the right app package. *(Samsung Keyboard; Gboard/Helakuru not installed yet)*
- [x] Final Text equals the field; deleted red, retained green in typing order. *(Samsung Keyboard)*
- [ ] Sinhala and emoji intact; Enter = line break; paste appears. *(rev. 2: emoji and Enter seen OK; Sinhala and paste passed in rev. 1, not re-run)*
- [x] Debug log `section written … ops=<fields>/<diff>` lines give the EVENT_FIELDS vs SNAPSHOT_DIFF split (rev. 1 Samsung: 47/2). *(rev. 2 Samsung: e.g. 46/0, 55/1, 54/1)*

### 4.2b Conversation contact in the field cell (FR-26)
Test in Samsung Messages, WhatsApp and Messenger (with `READ_CONTACTS` granted). Open a chat with a **saved** contact, type a line, wait ~30 s.
- [x] The report's **field** cell has a second small line: `Name · number` (Messages, WhatsApp) or `Name` only (Messenger). *(tested: Samsung Messages `Dil · +94…`, WhatsApp `Dil · 07…`, Messenger name only)*
- [ ] A chat with an **unsaved number**: shows the number (and no name). A **group chat**: shows the group title only.
- [ ] Switch to a different chat and type: a new section with the other contact.
- [x] Debug log shows `peer title source pkg=… viewId=…` per app (WhatsApp verified: `conversation_contact_name`; Messenger shows the name). If a chat app shows **no** peer or the wrong text, the line reads `viewId=NONE top=id|class|flags ; …` — the text-bearing views near the top of the screen (flags: `t` text, `d` description, `e` editable, `h` under a header, `x` empty bounds; never the text itself). Send that line, or add a fragment of the right id to `AX_PEER_VIEW_IDS` in the local env, rebuild, retest. *(WhatsApp `conversation_contact_name`, Samsung Messages `composer_title_number`)*
- [ ] Samsung Messages: the header is read from the `composer_*` toolbar or the recipient field. Test both an existing conversation and a new message with a recipient chosen. This is the least certain app; expect to tune it from the `NONE top=…` line.
- [x] The debug log never contains the name or number (`grep` for a contact name in `logs/` returns nothing). *(grep of the pulled log: 0 hits)*

### 4.3 Google Sheets regression (FR-25)
In Google Sheets type several words in a cell, press Enter (cell commits), type in the next cell.
- [ ] Earlier words stay **green**; Enter is **not** recorded as deletion; the next cell starts a new section (`reason=FIELD_RESET` in the debug log).

### 4.4 Password and sensitive fields (mandatory, SM-2)
Throw-away values only. Type `ZQ7secretMARK` in a native password field (e.g. Settings → Wi-Fi → add network) and a WebView/Chrome login password; type `4111 1111 1111 1111` and `123456` in numeric fields.
```bash
mkdir -p ./device-out/reports ./device-out/logs
adb pull /sdcard/Android/data/com.ax.research/reports/. ./device-out/reports/
adb pull /sdcard/Android/data/com.ax.research/logs/.    ./device-out/logs/
grep -rc -E "ZQ7secretMARK|4111 1111|123456" ./device-out | grep -v ":0"
```
- [ ] No output (zero hits). Debug-log `STATS` shows `withheld.password` / `withheld.ambiguous` … counters. Record any WebView field that was *not* withheld as a metadata gap.

#### 4.4b Filter OFF experiment (research only)
Set `AX_SENSITIVE_FILTER=OFF` in `config/ax-research.local.env`, rebuild (section 1) and reinstall. Expect: debug log WARN `SENSITIVE FILTER IS OFF`, a red "SENSITIVE FILTER OFF" line in the report header, and password-like fields appearing in clear text in the report. Use throw-away values only. Afterwards set it back to ON (or delete the line), rebuild, reinstall, and delete that day's report and log from the folder.

### 4.5 Always-on lifecycle (rev. 2 requirement)
- [ ] Lock the screen for 10+ min, type after unlocking: still captured; no `service_unbound` in the log meanwhile.
- [ ] Reboot the phone **without** touching Settings: service is On again after boot; the log shows `device reboot detected … service re-bound automatically` and `previous run … ended uncleanly … cause=device reboot`.
- [ ] Switch the service Off in Settings: log shows `service_unbound …`, `stop` STATS line, state.json `"cleanStop":true`; open sections were flushed into the report.

### 4.6 Files and retention
- [ ] Only the three folders above exist under `Android/data/com.ax.research`; nothing new in the root of `/sdcard`.
- [ ] After midnight a new `report-<new date>.html` / `debug-<new date>.log` starts; the previous day's files stay.
- [ ] Retention (default 365 days): temporarily build with `AX_RETENTION_DAYS=1` in the local env, create a dummy `report-2020-01-01.html` with `adb shell`, restart the service → debug log `retention sweep … deleted=1`.
- [ ] Delete all data = delete the files in those folders by hand.

## 5. Results

| Keyboard | Section keyboard name OK | Final text OK | Sinhala OK | Emoji OK | Ops fields/diff | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| Samsung Keyboard | | | | | | |
| Gboard | | | | | | |
| Helakuru | | | | | | |

Sheets (FR-25): ☐ pass ☐ fail. Password/WebView: native ☐ withheld, WebView ☐ withheld ☐ gap: ____. Lock/reboot: ☐ pass ☐ fail.

## Known platform limits
- The service sees the **source app**, not the IME; the keyboard shown is the system default IME at event time.
- Keyboards differ in which events/fields they emit; WebView password metadata can be incomplete (withheld conservatively).
- An accessibility service is user-enabled and can be turned off by Android (updates, battery, force stop); after a **force stop** it must be re-enabled by the user.
- Secure deletion is best effort on flash storage.
