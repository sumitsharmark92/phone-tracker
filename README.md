# Device Guardian — consent-based anti-theft tracker (Android)

A find-my-phone style anti-theft app the **owner installs on their own phone**
and controls from their own web dashboard. Same model as Google Find Hub /
Find My iPhone. A visible, permanent "Device protection active" notification is
a core design choice — this is consented anti-theft software, **not** covert
tracking. Using this kind of software on someone else's device without their
knowledge is stalkerware and is out of scope.

What's here now:
- **Android app** (`app/`) — Phases 2–5: setup, login, device registration, the
  foreground location service, the offline Room queue, plus **real `ring`**
  (loud alarm-channel tone, stoppable, auto-timeout) and **`lock`** via Device
  Admin. `photo` / `speak` remain Phase 6–7 stubs. Device Admin is enabled
  during first-run onboarding.
- **Web dashboard** (`web/`) — Phase 9: login, live Leaflet map, and command
  buttons. Ring / Locate / Lock are live; Photo / Speak are disabled pending
  Phases 6–7.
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
antitheft-tracker/
  app/         Android app (Kotlin)
  web/         Web dashboard (HTML/JS/CSS) — Firebase Hosting
  functions/   Command relay as a Cloud Function (Blaze)
  relay/       Command relay as a standalone script (no Blaze)
  firebase.json  firestore.rules  .firebaserc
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
    CommandService.kt        Foreground service that runs commands (ring/lock/photo/speak stubs)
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
  locations/{autoId}   { lat, lng, time, accuracy }     // history trail
  media/{autoId}       { type, url, time }               // photo / voice (later)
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

## Fixes applied vs. the roadmap draft

| # | Problem in draft | Fix here |
|---|------------------|----------|
| 1 | `capturePhoto()` used a non-existent `lifecycleOwner`; camera can't run from background | Phase 7 capture gets a dedicated `camera`-type `LifecycleService` (`CommandService` runs ring/lock as `shortService`) |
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
