# Device Guardian — consent-based anti-theft tracker (Android)

A find-my-phone style anti-theft app the **owner installs on their own phone**
and controls from their own web dashboard. Same model as Google Find Hub /
Find My iPhone. A visible, permanent "Device protection active" notification is
a core design choice — this is consented anti-theft software, **not** covert
tracking. Using this kind of software on someone else's device without their
knowledge is stalkerware and is out of scope.

What's here now:
- **Android app** (`app/`) — Phases 2–7: setup, login, device registration, the
  foreground location service, the offline Room queue, **real `ring`** (loud
  alarm-channel tone, stoppable, auto-timeout), **`lock`** via Device Admin,
  **`speak`** (Phase 6 — streams a recorded voice clip or speaks text aloud at
  alarm volume), and **silent `photo`** (Phase 7 — front camera, no preview, via
  a dedicated camera-type service). Device Admin is enabled during first-run
  onboarding; it also watches for repeated failed unlocks to snap a photo.
  Plus a **SIM-change alert** (best-effort, no new permission — see below).
- **Web dashboard** (`web/`) — login, live Leaflet map, and command buttons. All
  commands are live: Ring / Stop ring / Locate / Lock / **Take photo** / **Speak**
  (type a message or record a 5-second clip). The latest returned photo shows
  under the map, the current SIM carrier shows in the status row, and a
  **SIM-change banner** appears if the phone reports a different SIM.
- **Command relay** — the bridge that makes commands actually reach the phone,
  in two interchangeable forms: `functions/` (Cloud Function, needs Blaze) and
  `relay/` (standalone script, no Blaze). See "Command loop" below.

## Build

1. Open the folder in **Android Studio** (Koala / Ladybug or newer). It will
   generate the Gradle wrapper JAR on first sync.
2. Create a Firebase project, add an Android app with package
   `com.example.tracker`, and download **`google-services.json`** into `app/`.
   (`app/google-services.json.sample` shows the shape; the build fails until the
   real file is present — this is expected.)
3. In the Firebase console enable **Auth → Email/Password**, create
   **Firestore** and **Storage**, and create at least one user.
4. Run on a device/emulator (minSdk 26 / Android 8.0).

> Not yet compiled in this environment — no Android SDK here. Treat the first
> Android Studio sync as the first real build; tell me about any errors and
> I'll fix them.

## Project layout

```
phone-tracker/
  app/         Android app (Kotlin)
  web/         Web dashboard (HTML/JS/CSS) — Firebase Hosting
  functions/   Command relay as a Cloud Function (Blaze)
  relay/       Command relay as a standalone script (no Blaze)
  firebase.json  firestore.rules  storage.rules  .firebaserc
```

```
app/src/main/java/com/example/tracker/
  TrackerApp.kt              Application; creates the protection notification channel
  auth/AuthManager.kt        Firebase email/password sign-in
  consent/ConsentStore.kt    First-run consent gate (nothing runs before this)
  device/DeviceRegistrar.kt  Links phone to account, stores FCM token
  data/                      Room offline queue
    PendingLoc.kt  LocDao.kt  AppDatabase.kt
  location/
    LocationService.kt       Foreground service; periodic + on-demand fixes
    LocationUploader.kt      Drains the Room queue to Firestore (shared logic)
    LocationUploadWorker.kt  WorkManager backup drain (~15 min)
  messaging/
    TrackerMessagingService.kt  FCM receiver: parse + hand off only
  command/
    CommandService.kt        shortService FGS: ring / lock / speak (clip or TTS)
  media/
    MediaUploader.kt         Uploads a photo/clip to Storage + writes a media doc
  photo/
    PhotoCaptureService.kt   Phase 7: camera-type FGS, silent front-camera capture
  admin/AdminReceiver.kt     Device Admin: force-lock + watch-login (auto-photo)
  sim/
    SimInfo.kt               Best-effort SIM fingerprint (non-privileged fields)
    SimStateStore.kt         Trusted-SIM baseline + last-alerted bookkeeping
    SimChangeMonitor.kt      Compare + raise simAlert + trigger a location fix
  boot/BootReceiver.kt       Restart tracking after reboot (with Android 14 caveat)
  ui/
    RouterActivity.kt   ConsentActivity.kt   LoginActivity.kt   HomeActivity.kt
```

### Flow
`Router` → (first run) `Consent` → `Login` → `Home` → grant permissions in
order (foreground location → background → notifications → camera) → start
`LocationService` + schedule `LocationUploadWorker`.

### Firestore shape (unchanged from the roadmap)
```
users/{uid}/devices/{deviceId}
  name, fcmToken, lastSeen, battery, lastLocation {lat,lng,time}
  simCarrier           "<current carrier name>"          // live, shown on dashboard
  simAlert             { fromCarrier, toCarrier, changedAt } // set on a SIM change
  locations/{autoId}   { lat, lng, time, accuracy }     // history trail
  media/{autoId}       { type, url, time }               // photo / voice clip
```

## Command loop (end to end)

```
Dashboard button  ──(write command.status = "pending")──►  Firestore device doc
                                                                   │
                                   relay (Cloud Function OR relay/ script)
                                                                   │
                                   send high-priority FCM data message
                                                                   ▼
                              Phone: TrackerMessagingService.onMessageReceived
                                                                   │
                                   hands off to CommandService (ring/lock/…)
                                                                   │
        relay writes command.status = "done"  ◄── (or "failed")   │
                     │                                             │
        Dashboard onSnapshot flips the status live  ◄─────────────┘
```

- **Pick one relay.** `relay/` (no Blaze) to test today; `functions/` (Blaze)
  for the deployed project. Both write/read the same `command` field, so the
  phone and dashboard are identical either way.
- **`done` = push sent**, not phone-executed (see `functions/README.md`). For a
  true executed-ack, have Phase 5's handlers write the status back after acting.
  For `locate`, the moving map marker is your real round-trip signal.
- **High-priority FCM** (`android: { priority: "high" }`) is set in the relay,
  server-side — it's the Doze-wake knob your latency test measures.

## Phase 6 & 7 — speak and photo

**Speak (Phase 6).** The dashboard's **Speak…** panel does one of two things:
- *Send as speech* — writes `command { type:"speak", text:"…" }`. The phone speaks
  it with on-device TextToSpeech on the alarm channel.
- *Record 5s & send* — records a clip in the browser (`MediaRecorder`), uploads it
  to `"{uid}/voice/…"` in Storage, then writes `command { type:"speak", url:"…" }`.
  The phone streams and plays it. The relay now forwards both `url` and `text`.

Both play through `USAGE_ALARM` at max alarm volume, so they're heard on silent / DND.

**Photo (Phase 7).** **Take photo** writes `command { type:"photo" }`. The FCM
handler routes it to `PhotoCaptureService` (camera-type FGS, CameraX
`DEFAULT_FRONT_CAMERA`, no preview, silent), which captures to the cache, uploads
via `MediaUploader` to `"{uid}/photo/…"`, and adds a `media` doc. The dashboard's
`media` listener shows the newest photo under the map.

**Storage rules** (`storage.rules`, wired into `firebase.json`): each owner can
read/write only their own `"{uid}/**"` subtree — nobody sees anyone else's media.
Deploy with `firebase deploy --only storage` (and `--only firestore:rules` for
Firestore). Enable **Storage** in the Firebase console first.

**Honest caveats (put these in the report):**
- *Auto-photo on failed unlocks* uses Device Admin `watch-login` →
  `onPasswordFailed` (3 strikes). Starting a camera foreground service from that
  callback has **no FCM exemption**, so modern Android may suppress it — treat it
  as best-effort. The **reliable** capture path is the dashboard **Take photo**
  button, which arrives via high-priority FCM (which *does* grant the temporary
  background-FGS-start exemption).
- *Adding `watch-login`* changes the Device Admin policy set. If admin was already
  enabled from an earlier build, the owner re-confirms it once.
- *A front-camera shot* needs the screen reasonably awake and some light — a photo
  from a dark pocket is black. The capture still succeeds; it just isn't useful.
- *Offline*: an upload started with no connection completes when the phone
  reconnects (Firebase Storage/Firestore offline behavior).

## SIM-change alert

If the SIM in the phone changes, the dashboard shows a banner ("Was *X*, now
*Y*") and the phone requests an immediate location fix.

**How it works.** `SimInfo` builds a best-effort fingerprint from the SIM's
operator code (MCC+MNC) and carrier id. `SimStateStore` trusts the first SIM it
sees at setup as the baseline. `SimChangeMonitor` compares on each check and, on
a change, writes `simAlert` to the device doc and calls `LocationService.locateNow`.
Checks run: once when the location service starts (so a swap-then-reboot is caught
as the phone comes back up), and from a runtime receiver for live SIM-state
changes (a hot swap without reboot).

**Honest limitations (put these in the report — they're the interesting part):**
- The *unique* SIM identifiers (ICCID / IMSI) need `READ_PRIVILEGED_PHONE_STATE`,
  a **signature/system permission a normal app can't hold since Android 10**. So
  detection uses only the carrier-level fields a normal app may still read. It
  reliably catches a swap to a **different carrier** (the common theft case) but
  can **miss a swap to another SIM on the same carrier**.
- It reflects the **default SIM** on a dual-SIM phone.
- No alert fires while the SIM is simply **absent** (the reboot window) — only a
  *different present* SIM counts, so a normal reboot won't false-alarm.
- Deliberately adds **no new permission**: the readable fields used here need
  neither `READ_PHONE_STATE` nor a privileged grant, so the consent surface is
  unchanged (the consent screen already discloses "watch for a SIM change").
- Re-trusting a new SIM as the baseline is phone-side only right now; a dashboard
  "this SIM is mine" control is a sensible follow-up.

No Firestore/Storage rules change — `simCarrier`/`simAlert` live on the existing
device doc, already owner-only.

## Fixes applied vs. the roadmap draft

| # | Problem in draft | Fix here |
|---|------------------|----------|
| 1 | `capturePhoto()` used a non-existent `lifecycleOwner`; camera can't run from background | **Done:** `PhotoCaptureService` is a dedicated `camera`-type `LifecycleService` (CameraX front camera, no preview); `CommandService` runs ring/lock/speak as `shortService` |
| 2 | `LocationService` re-registered its callback on every (null-intent) restart | `tracking` guard; `removeLocationUpdates` in `onDestroy` |
| 3 | No permission check before `requestLocationUpdates`; Android 14 typed-FGS crash | permission gate + `ServiceCompat.startForeground(..., TYPE_LOCATION)` |
| 4 | Commands executed inside `onMessageReceived` (short window, bg limits) | FCM parses + hands off to `CommandService` |
| 5 | `ringLoud()` lost its `Ringtone` reference (GC, no stop) | held in a `MediaPlayer` field; `ringstop` command + 90s timeout stop it (done, Phase 5) |
| 6 | FCM Doze wake | documented: server must send `android: {priority:"high"}` (Cloud Function) |
| 7 | BootReceiver location FGS on Android 14 | only starts when consent+login+permission already present; documented limit |
| 8 | Manifest missing camera FGS perm + runtime notifications | `FOREGROUND_SERVICE_CAMERA` added; `POST_NOTIFICATIONS` requested at runtime |
| 9 | Single overwriting `command` field | will model commands with id+status (gives the activity-log extra) |

## FCM latency test plan (for the "real-world latency" measurement you wanted)

When the Cloud Function is in place, measure command delivery under realistic
conditions, because Doze is where push latency actually shows up:

1. **Instrument both ends.** Function logs `sentAt` (server time) when it sends;
   phone logs `receivedAt` in `onMessageReceived`. Latency = `receivedAt - sentAt`
   (clocks roughly synced via NTP; note the skew).
2. **Confirm priority.** Verify the function sends data messages with
   `android: { priority: "high" }` — this is the single biggest latency factor.
3. **Four device states**, 10 trials each, record median + worst case:
   - screen on, app foreground
   - screen off, recently used (light doze)
   - screen off, idle 30+ min (deep Doze)
   - battery saver on
4. **Expect** sub-second to a few seconds when active; high-priority messages
   are allowed to wake the app from Doze but delivery is best-effort — record the
   misses, don't hide them. This table is great material for the project report.
