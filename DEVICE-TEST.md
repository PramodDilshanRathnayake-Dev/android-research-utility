# Device test checklist — AX Research on Galaxy J6+

APK: `app/build/outputs/apk/debug/app-debug.apk` (debug build, debuggable, so `run-as` works for verification).
Rebuild: `gradle :app:assembleDebug` (JDK 17+; this Mac uses Temurin 26) or Android Studio → Build.

## 0. Record the device (answers the open API-level question)

```bash
adb devices
adb shell getprop ro.build.version.release
adb shell getprop ro.build.version.sdk
adb shell getprop ro.build.fingerprint
adb shell settings get secure default_input_method
```

Expect Android 8.1–10 (API 27–29). If SDK < 27 the app will not install.

## 1. Install and enable

```bash
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

1. Open **AX Research**. Dashboard shows `Service enabled: NO`.
2. Tap *Open Android Accessibility Settings* → Installed services → **AX Research Observer** → On → accept the system warning.
3. Dashboard: `enabled YES`, `connected YES`.
4. Battery (Samsung): Settings → Apps → AX Research → Battery → **Unrestricted**; Device care → Battery → Background usage limits → remove AX Research from sleeping/deep-sleeping apps. Dashboard line `Battery: unrestricted`.

## 2. Passive diagnostics (FR-6, FR-7, FR-17)

- Use the phone normally for a minute (switch apps, type somewhere).
- Diagnostics screen: counts by type/package grow; recent records show text for ordinary fields.
- Filter by package and by type work.

## 3. Capture session per keyboard (FR-4, FR-11, FR-12, FR-15, FR-16)

Pick any non-sensitive app with a plain text field (Samsung Notes, Keep, Messages draft). For **each** keyboard (Samsung Keyboard, Gboard, Helakuru) — switch it in Settings → General management → Keyboard list and default.

1. Session screen: target = the notes app, keyboard label = the keyboard you are about to use, TTL 5 min → **START**.
2. Open the notes app and type exactly:
   1. `Hello world` (Latin)
   2. delete `world` with backspace, type `there`
   3. press Enter, type a second line
   4. Sinhala: `සිංහල අකුරු` (and a conjunct such as `ක්‍ෂ`/`ශ්‍රී`)
   5. an emoji `👍🏽` and `😀`
   6. paste a copied sentence
   7. type a misspelling and accept an autocorrect / prediction
3. Return to AX Research → **STOP NOW**.
4. Log Archive Viewer → today → open the new `.html` report (View) and `.txt`.

Check per keyboard and note the result in the table at the end:

- [ ] Final text equals what is in the field.
- [ ] Deleted characters red, retained green; the original sequence reads in typing order.
- [ ] Sinhala vowel signs / conjuncts and the emoji are not split or garbled.
- [ ] Enter shows as NEWLINE; paste shows as BLOCK_INSERT.
- [ ] Source column: how many ops are `EVENT_FIELDS` vs `SNAPSHOT_DIFF` (this is the research answer).
- [ ] Keyboard Compatibility Summary shows this keyboard; IME hint equals the keyboard you used (verifies AD-9).

Also test: **TTL expiry** (5 min session left idle → report appears, status `EXPIRED`); **Generate report now** during a session; **STOP ALL** on the Dashboard (service switches off, must be re-enabled in Settings).

## 4. Password and sensitive-field protection (FR-8..FR-10, SM-2) — mandatory

Use throw-away values only, with a unique marker, e.g. `ZQ7secretMARK`.

1. Native: open any app's login/password field (or Settings → Wi-Fi → add network password) and type `ZQ7secretMARK`.
2. WebView: open a page with a password field inside an in-app WebView (e.g. an app's login page); also try a plain Chrome login form.
3. Also type a fake card number `4111 1111 1111 1111` and a 6-digit code `123456` in numeric fields.
4. Verify nothing leaked (the app is debuggable, so this works without root):

```bash
adb shell run-as dev.axresearch.app ls files/diagnostics files/sessions files/reports
adb exec-out run-as dev.axresearch.app sh -c 'cat files/diagnostics/*.jsonl files/reports/* files/lifecycle.jsonl' | grep -c -E "ZQ7secretMARK|4111 1111|123456"
```

Expected: `0`. Records for those fields show `"cl":"password"` / `"auth_hint"` / `"payment_pattern"` / `"numeric_code"` / `"ambiguous"` and no `"tx"` key. Write down any WebView field that was **not** classified as withheld — that is a documented metadata gap, not a pass.

## 5. Archive, retention, export (FR-18..FR-20)

- Log Archive Viewer: today's diagnostics and reports are listed with timestamped names.
- *Export TXT / HTML / raw JSONL*: Android file picker opens; the saved file opens correctly on a computer with Sinhala/emoji intact (UTF-8).
- Privacy screen: set retention (default 365 days = 12 months); *Run retention sweep now*; *Securely delete ALL data* wipes archives and counters.
- Simulate expiry quickly (optional): `adb shell date` is not needed — files named with a date older than the retention window are removed by the sweep.

## 6. Lifecycle

- Reboot the phone: the service may need re-enabling; Dashboard must show the true state, no notification is shown.
- Leave the service on for an hour with the screen locked; Service Status → lifecycle log shows no unexpected `service_unbound`.

## 7. Results

| Keyboard | Final text OK | Sinhala OK | Emoji OK | Ops EVENT_FIELDS / SNAPSHOT_DIFF | IME hint matches | Notes |
| --- | --- | --- | --- | --- | --- | --- |
| Samsung Keyboard | | | | | | |
| Gboard | | | | | | |
| Helakuru | | | | | | |

Password/WebView result: native ☐ withheld  WebView ☐ withheld ☐ gap (describe): ____

## Known platform limits to keep in mind

- The service sees the **source app**, not the IME; keyboard identity = your label + the system default-IME hint.
- Keyboards differ in which text/composition events they emit and in `fromIndex/addedCount/removedCount` accuracy.
- WebView password/sensitive metadata can be incomplete; such fields are withheld conservatively (ambiguous), which can hide legitimate WebView text too.
- An accessibility service is user-enabled and can be turned off by Android (battery, updates, reboot); it is not an invisible daemon.
- Secure deletion is best effort on flash storage.
