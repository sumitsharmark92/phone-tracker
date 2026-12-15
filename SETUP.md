# Bring-up guide — running Device Guardian on your own Firebase

A complete, do-it-yourself checklist to take this repo from code to a working
demo on a real Android phone. Work top to bottom. Nothing here was done for you;
all of it needs your own Firebase project, your own machine, and a test phone.

**Rough time:** one focused afternoon (~2–4 hrs), most of it one-time Firebase
setup and the first Android Studio Gradle sync.

> Reminder on what this app is: an anti-theft tracker the **owner installs on
> their own phone**. The permanent "Device protection active" notification is
> intentional. Don't install it on anyone else's device.

---

## 0. Install the tools you need

| Tool | Why | Get it |
|---|---|---|
| **Android Studio** (Koala/Ladybug or newer) | build + install the app | developer.android.com/studio |
| **Node.js 18+** | dashboard deploy + the relay | nodejs.org |
| **Firebase CLI** | deploy rules/hosting/functions | `npm install -g firebase-tools` |
| **A real Android phone** (Android 8.0 / API 26+) | the app needs real sensors, Doze, Device Admin | — |

A physical phone is strongly preferred over an emulator — an emulator can't
really demonstrate Doze wake, SIM changes, or a camera shot.

---

## 1. Create the Firebase project

1. Go to <https://console.firebase.google.com> → **Add project**. Give it a name
   (e.g. `device-guardian`). Analytics is optional — you can skip it.
2. When it's created, note your **Project ID** (shown under the name, e.g.
   `device-guardian-ab12c`). You'll use it in two files below.

---

## 2. Enable the four Firebase services this app uses

In the left sidebar of the console:

### a) Authentication
**Build → Authentication → Get started → Sign-in method →** enable
**Email/Password** → Save.

### b) Firestore Database
**Build → Firestore Database → Create database →** choose a location (pick one
near you) → start in **production mode** (the included `firestore.rules` already
locks it down to the owner, so production mode is correct — do **not** use test
mode).

### c) Storage
**Build → Storage → Get started.** Accept the default bucket.
> ⚠️ **Heads-up:** newer Firebase projects may require upgrading to the **Blaze**
> (pay-as-you-go) plan to enable Cloud Storage at all. If it forces Blaze here,
> see §6 — you may as well use the Cloud Function relay too. Blaze has a free
> tier; realistic cost for a demo is ~$0, but it needs a card on file.

### d) Cloud Messaging (FCM)
No separate step — FCM is enabled for the project automatically once you add the
Android app in §3. (This is the piece that wakes the phone for every command;
there is no substitute for it on Android.)

---

## 3. Register your apps and get the config files

### a) Android app → `google-services.json`
**Project settings** (gear icon, top-left) **→ General → Your apps → Add app →
Android.**
- **Package name:** `com.example.tracker`  ← must be exactly this
- Nickname/SHA-1: optional, skip
- Click **Register app**, then **Download `google-services.json`**.
- Put that file at: **`app/google-services.json`** in this repo.
  - `app/google-services.json.sample` shows the expected shape.
  - It's gitignored on purpose — **never commit it**.
  - The Android build **fails until this file is present** — that's expected.

### b) Web app → `firebaseConfig`
Still in **Your apps → Add app → Web** (`</>`):
- Nickname e.g. `dashboard`; you do **not** need Firebase Hosting checkbox here.
- Copy the `firebaseConfig` object it shows you.
- Paste the values into **`web/app.js`** (lines ~11–17). Replace every
  `REPLACE_ME` / `your-project-id` / zeros with your real values:
  ```js
  const firebaseConfig = {
    apiKey: "…",              // the web apiKey is NOT a secret; it ships to browsers
    authDomain: "…",
    projectId: "…",
    storageBucket: "…",       // ⚠ copy EXACTLY — newer projects use
                              //   "<id>.firebasestorage.app", not ".appspot.com"
    messagingSenderId: "…",
    appId: "…"
  };
  ```
  > Copy `storageBucket` verbatim from your own config — the suffix differs
  > between old and new projects, and a wrong bucket breaks photo/clip uploads.

### c) Create your login user
**Authentication → Users → Add user.** Enter an email + password you'll remember
— this is what you log into both the phone app and the dashboard with. (There's
no public sign-up; you create the owner account by hand.)

---

## 4. Point the project files at your project

Edit **`.firebaserc`** — replace `your-project-id` with your real Project ID:
```json
{ "projects": { "default": "device-guardian-ab12c" } }
```

Then sign the CLI in and confirm the project:
```bash
firebase login
firebase use default      # or: firebase use device-guardian-ab12c
```

---

## 5. Deploy the security rules and the dashboard

From the repo root:
```bash
# Security rules (owner-only access to each user's own data + media)
firebase deploy --only firestore:rules,storage

# The web dashboard (served from web/ as Firebase Hosting)
firebase deploy --only hosting
```
The hosting deploy prints a **Hosting URL** (e.g.
`https://device-guardian-ab12c.web.app`). That's your dashboard.

> You can also just open `web/index.html` locally for a quick test, but hosting
> gives you a real URL and HTTPS (needed for the mic recording in "Speak").

---

## 6. Set up the command relay (pick ONE)

The relay is the bridge that turns a dashboard tap into a push the phone
receives. Both options do the exact same thing; the phone and dashboard don't
care which you run.

### Option A — `relay/` standalone script (free, no card) ← start here
1. **Project settings → Service accounts → Generate new private key.** Save the
   downloaded file as **`relay/serviceAccountKey.json`**.
   - This key grants **admin access to your whole project**. It's gitignored.
     **Never** commit it, never put it in the app or the website.
2. Run it:
   ```bash
   cd relay
   npm install
   npm start
   ```
3. Leave it running while you test. You'll see it log each command it sends.

### Option B — `functions/` Cloud Function (needs Blaze, always-on)
1. Upgrade the project to the **Blaze** plan (console bottom-left).
2. Deploy:
   ```bash
   cd functions
   npm install
   firebase deploy --only functions
   ```
3. No key file needed — the function uses built-in credentials.

> Use A to get going today; switch to B when you want the relay to stay up
> without your laptop running.

---

## 7. Build and install the Android app

1. In **Android Studio: File → Open →** select the `app/`'s parent (this repo
   root). Let Gradle **sync** — the first sync downloads a lot and generates the
   Gradle wrapper JAR.
   > This project has **never been compiled** in an automated environment, so
   > the first sync is the first real build. If it throws errors, paste them to
   > me and I'll fix them.
2. Plug in your phone (USB debugging on) → press **Run ▶**.
3. On the phone, onboard in order:
   - **Consent** screen → agree (nothing runs before this).
   - **Login** with the user you made in §3c.
   - Grant permissions **in the order asked**: foreground location → background
     location → notifications → camera.
   - **Enable Device Admin** when prompted (needed for remote lock + the
     failed-unlock auto-photo).
4. You should now see the permanent **"Device protection active"** notification.

---

## 8. Test the full command loop

1. Open your **dashboard URL**, log in as the same user.
2. You should see your device: live **map**, battery, and **SIM carrier**.
3. Try each button and watch the **activity log** flip `pending → sent → done`:
   - **Locate** — the map marker moves to the current position.
   - **Ring / Stop** — loud alarm-channel tone (works on silent/DND), stoppable.
   - **Lock** — the phone screen locks.
   - **Take photo** — a front-camera shot appears under the map (needs some
     light + screen reasonably awake).
   - **Speak** — type a message (on-device TTS) or record a 5-sec clip; it plays
     at alarm volume.
4. **SIM-change check:** power off, swap to a different-carrier SIM, boot — the
   dashboard should raise a "Was X, now Y" banner. (Same-carrier swaps may not be
   detectable — that's a documented limitation.)

---

## 9. Run the latency measurement (for the report)

The dashboard already shows per-command latency and a median/worst **round-trip**
summary. To produce a proper table:

1. Confirm the relay sends high-priority pushes (it does — `android:{priority:
   "high"}`). This is the single biggest factor in Doze delivery.
2. Run each command ~10 times in each of four phone states, and read median +
   worst off the summary line:
   - screen on, app foreground
   - screen off, recently used (light doze)
   - screen off, idle 30+ min (deep Doze)
   - battery saver on
3. Cross-check the phone side with: `adb logcat -s FcmLatency`
4. **Quote the round-trip number** — `doneAt − createdAt`, both Firestore server
   timestamps, so it's skew-free. The `push ~` leg crosses two clocks; treat it
   as indicative. Record the misses honestly — Doze delivery is best-effort.

---

## 10. Troubleshooting

| Symptom | Likely cause / fix |
|---|---|
| Android build fails mentioning `google-services` | `app/google-services.json` missing or wrong package — must be `com.example.tracker` (§3a). |
| Dashboard shows a "replace firebaseConfig" message | `web/app.js` still has `REPLACE_ME` — finish §3b, redeploy hosting. |
| Login fails | Email/Password not enabled (§2a) or user not created (§3c). |
| Buttons go to `sent` but never `done` | Relay not running (§6), or phone offline / app force-stopped. `done` is the phone's ack. |
| Buttons never even reach `sent` | Relay not running, or its service-account key is for a different project. |
| Photo/clip upload fails | Wrong `storageBucket` in `web/app.js`, or Storage not enabled (§2c). |
| Commands slow/undelivered when screen off | Doze — confirm high-priority sends; some OEMs (Xiaomi, etc.) need the app whitelisted from battery optimization. |
| Can't enable Storage without Blaze | Newer-project requirement — upgrade to Blaze (then you can also use the §6B function relay). |

---

## 11. Security checklist (keep these true)

- [ ] `app/google-services.json` — **never committed** (gitignored).
- [ ] `relay/serviceAccountKey.json` — **never committed**, server-side only.
- [ ] `node_modules/` in `functions/` and `relay/` — not committed.
- [ ] The web `apiKey` is fine in the browser (it's not a secret); the
      **service-account key is** — keep it off the app and the website.
- [ ] Firestore + Storage rules deployed (§5) so each owner sees only their own
      data.

---

### Quick command recap
```bash
# one-time
npm install -g firebase-tools
firebase login

# edit .firebaserc (project id) and web/app.js (firebaseConfig), then:
firebase use default
firebase deploy --only firestore:rules,storage
firebase deploy --only hosting

# relay (free option) — after saving relay/serviceAccountKey.json
cd relay && npm install && npm start

# Android: open in Android Studio, sync, Run ▶ on a real phone
```
