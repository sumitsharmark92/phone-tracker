/* ============================================================================
 *  Device Guardian — web dashboard
 *
 *  ⚠️  REPLACE THE firebaseConfig BELOW WITH YOUR OWN.
 *      Firebase console → Project settings → Your apps → Web app →
 *      "SDK setup and configuration" → Config. These are placeholders; the
 *      dashboard cannot connect to your project until you swap them in.
 *      (The web apiKey is not a secret — it ships to every browser — but keep
 *      these placeholder values out of version control habits all the same.)
 * ========================================================================== */
const firebaseConfig = {
  apiKey: "REPLACE_ME",
  authDomain: "your-project-id.firebaseapp.com",
  projectId: "your-project-id",
  storageBucket: "your-project-id.appspot.com",
  messagingSenderId: "000000000000",
  appId: "1:000000000000:web:0000000000000000000000"
};
/* ========================================================================== */

firebase.initializeApp(firebaseConfig);
const auth = firebase.auth();
const db = firebase.firestore();
const storage = firebase.storage();

// Shared state
let uid = null;
let deviceId = null;
let map = null;
let marker = null;
let unsubscribe = null;
let unsubMedia = null;
let mediaDeviceId = null;
let unsubCommands = null;
let cmdDeviceId = null;
let lastSeenDate = null;
let mediaRecorder = null;
let currentSimAlertMs = null;   // changedAt (ms) of the alert currently shown
let simAlertDismissedAt = null; // changedAt (ms) up to which the user dismissed

// --- Elements ---------------------------------------------------------------
const el = (id) => document.getElementById(id);
const loginView = el("login");
const appView = el("app");

// --- Login ------------------------------------------------------------------
el("loginForm").addEventListener("submit", (e) => {
  e.preventDefault();
  const btn = el("signInBtn");
  const errBox = el("loginError");
  errBox.hidden = true;

  if (firebaseConfig.apiKey === "REPLACE_ME") {
    errBox.textContent = "Add your Firebase config to app.js before signing in.";
    errBox.hidden = false;
    return;
  }

  btn.disabled = true;
  auth.signInWithEmailAndPassword(el("email").value, el("password").value)
    .catch((err) => {
      errBox.textContent = err.message;
      errBox.hidden = false;
    })
    .finally(() => { btn.disabled = false; });
});

el("signOutBtn").addEventListener("click", () => auth.signOut());

// --- Auth state -------------------------------------------------------------
auth.onAuthStateChanged((user) => {
  if (!user) {
    uid = null;
    if (unsubscribe) { unsubscribe(); unsubscribe = null; }
    if (unsubMedia) { unsubMedia(); unsubMedia = null; }
    if (unsubCommands) { unsubCommands(); unsubCommands = null; }
    mediaDeviceId = null;
    cmdDeviceId = null;
    currentSimAlertMs = null;
    simAlertDismissedAt = null;
    el("lastPhoto").hidden = true;
    el("simAlert").hidden = true;
    el("speakPanel").hidden = true;
    el("speakToggle").setAttribute("aria-expanded", "false");
    appView.hidden = true;
    loginView.hidden = false;
    return;
  }
  uid = user.uid;
  loginView.hidden = true;
  appView.hidden = false;
  initMap();
  watchDevice();
});

// --- Map --------------------------------------------------------------------
function initMap() {
  if (map) return;
  map = L.map("map").setView([20.59, 78.96], 4); // default: wide view until first fix
  L.tileLayer("https://{s}.tile.openstreetmap.org/{z}/{x}/{y}.png", {
    maxZoom: 19,
    attribution: "&copy; OpenStreetMap contributors"
  }).addTo(map);
}

// --- Live device listener ---------------------------------------------------
// One onSnapshot drives the marker, last-seen, battery, and last-command UI.
// Everything below updates in real time as the phone reports in.
function watchDevice() {
  if (unsubscribe) unsubscribe();
  unsubscribe = db.collection("users").doc(uid).collection("devices")
    .onSnapshot((snap) => {
      const doc = snap.docs[0]; // first registered device (roadmap scope: one phone)
      if (!doc) {
        el("deviceName").textContent = "No device registered yet";
        setCommandsEnabled(false);
        return;
      }
      deviceId = doc.id;
      const d = doc.data();
      setCommandsEnabled(true);
      watchMedia(deviceId);
      watchCommands(deviceId);

      el("deviceName").textContent = d.name || "My phone";
      renderBattery(d.battery);
      renderSimCarrier(d.simCarrier);
      renderSimAlert(d.simAlert);

      // Last seen
      lastSeenDate = d.lastSeen && d.lastSeen.toDate ? d.lastSeen.toDate() : null;
      renderLastSeen();

      // Marker + recenter
      const loc = d.lastLocation;
      if (loc && typeof loc.lat === "number" && typeof loc.lng === "number") {
        const p = [loc.lat, loc.lng];
        if (!marker) {
          marker = L.marker(p).addTo(map);
          map.setView(p, 16);
        } else {
          marker.setLatLng(p);
          map.panTo(p);
        }
        el("connDot").className = "dot dot-live";
        el("connDot").title = "Receiving location";
      }
    }, (err) => {
      showToast("Listener error: " + err.message);
    });
}

// --- Latest photo listener (Phase 7) ----------------------------------------
// Orders the device's media by time (single-field index, always available) and
// shows the most recent photo. No composite index needed.
function watchMedia(id) {
  if (mediaDeviceId === id && unsubMedia) return;
  if (unsubMedia) { unsubMedia(); unsubMedia = null; }
  mediaDeviceId = id;
  unsubMedia = db.collection("users").doc(uid)
    .collection("devices").doc(id)
    .collection("media")
    .orderBy("time", "desc")
    .limit(10)
    .onSnapshot((snap) => {
      const photo = snap.docs
        .map((m) => m.data())
        .find((m) => m.type === "photo" && m.url);
      if (!photo) return;
      el("lastPhotoImg").src = photo.url;
      const when = photo.time && photo.time.toDate
        ? relativeTime(photo.time.toDate()) : "";
      el("lastPhotoCap").textContent = when ? `Photo · ${when}` : "Photo";
      el("lastPhoto").hidden = false;
    }, (err) => {
      showToast("Photo listener: " + err.message);
    });
}

function renderBattery(battery) {
  const known = typeof battery === "number" && battery >= 0;
  const pct = known ? Math.max(0, Math.min(100, battery)) : 0;
  el("batteryFill").style.width = pct + "%";
  el("batteryFill").style.background =
    pct <= 15 ? "var(--danger)" : pct <= 35 ? "#e0a300" : "var(--ok)";
  el("batteryText").textContent = known ? pct + "%" : "—";
}

// --- Command activity log (fix #9) ------------------------------------------
// Each command is its own doc under devices/{id}/commands, so we keep history.
// Ordered newest-first; drives both the "Last command" stat and the log list.
const CMD_LABEL = {
  ring: "🔔 Ring", ringstop: "🔕 Stop ring", locate: "📍 Locate",
  lock: "🔒 Lock", photo: "📷 Photo", speak: "🗣️ Speak",
};

function esc(s) {
  return String(s).replace(/[&<>"']/g, (c) =>
    ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
}

// Derive a display status resilient to the relay("sent") vs phone("done") race:
// the phone stamps doneAt whenever it finishes, so doneAt wins.
function displayStatus(cmd) {
  if (cmd.status === "failed") return "failed";
  if (cmd.doneAt) return "done";
  if (cmd.status === "sent" || cmd.sentAt) return "sent";
  return cmd.status || "pending";
}

function watchCommands(id) {
  if (cmdDeviceId === id && unsubCommands) return;
  if (unsubCommands) { unsubCommands(); unsubCommands = null; }
  cmdDeviceId = id;
  unsubCommands = db.collection("users").doc(uid)
    .collection("devices").doc(id)
    .collection("commands")
    .orderBy("createdAt", "desc")
    .limit(15)
    .onSnapshot((snap) => {
      // "estimate" gives a just-created command a local time so it sorts/shows
      // immediately instead of a null pending serverTimestamp.
      const cmds = snap.docs.map((d) => d.data({ serverTimestamps: "estimate" }));
      renderCommandLog(cmds);
    }, (err) => {
      showToast("Command log error: " + err.message);
    });
}

// --- FCM latency (README "latency test plan") -------------------------------
// Firestore server timestamps (createdAt/sentAt/doneAt) share one clock, so
// deltas between them are skew-free. receivedAt (device) and fcmSentTime (FCM)
// are different clocks, so the "push" leg is marked ~ and hidden if it comes out
// negative (clock skew) rather than showing a misleading number.
function tsToMs(v) {
  if (v == null) return null;
  if (typeof v === "number") return v;
  if (typeof v.toMillis === "function") return v.toMillis();
  if (typeof v.toDate === "function") return v.toDate().getTime();
  return null;
}

function fmtDur(ms) {
  if (ms == null || ms < 0) return null;
  return ms < 1000 ? `${Math.round(ms)}ms` : `${(ms / 1000).toFixed(1)}s`;
}

// Skew-free end-to-end latency: both stamps are Firestore server time.
function roundTripMs(c) {
  const created = tsToMs(c.createdAt), done = tsToMs(c.doneAt);
  return created != null && done != null ? done - created : null;
}

function latencyParts(c) {
  const created = tsToMs(c.createdAt), sent = tsToMs(c.sentAt),
    recv = tsToMs(c.receivedAt), done = tsToMs(c.doneAt);
  const parts = [];
  let d;
  if (created != null && sent != null && (d = fmtDur(sent - created))) parts.push(`relay ${d}`);
  if (sent != null && recv != null && (d = fmtDur(recv - sent))) parts.push(`push ~${d}`);
  if (created != null && done != null && (d = fmtDur(done - created))) parts.push(`round-trip ${d}`);
  return parts;
}

function renderLatencySummary(cmds) {
  const rts = cmds.map(roundTripMs).filter((v) => v != null && v >= 0).sort((a, b) => a - b);
  const box = el("latencySummary");
  if (!rts.length) { box.hidden = true; return; }
  const median = rts[Math.floor((rts.length - 1) / 2)];
  const worst = rts[rts.length - 1];
  box.textContent =
    `Round-trip latency (last ${rts.length}, skew-free): median ${fmtDur(median)}, worst ${fmtDur(worst)}`;
  box.hidden = false;
}

function renderCommandLog(cmds) {
  if (!cmds.length) {
    el("lastCommand").textContent = "—";
    el("cmdLog").innerHTML = `<li class="cmd-log-empty muted small">No commands yet.</li>`;
    el("latencySummary").hidden = true;
    return;
  }
  const newest = cmds[0];
  el("lastCommand").textContent = `${esc(newest.type || "?")} · ${displayStatus(newest)}`;
  el("cmdLog").innerHTML = cmds.map((c) => {
    const label = CMD_LABEL[c.type] || esc(c.type || "command");
    const st = displayStatus(c);
    const when = c.createdAt && c.createdAt.toDate ? relativeTime(c.createdAt.toDate()) : "";
    const err = st === "failed" && c.error ? ` · ${esc(c.error)}` : "";
    const lat = latencyParts(c);
    const latLine = lat.length
      ? `<div class="cmd-log-lat muted small">${esc(lat.join(" · "))}</div>` : "";
    return `<li class="cmd-log-row">
      <div class="cmd-log-main">
        <span class="cmd-log-type">${label}</span>
        <span class="cmd-log-status status-${st}">${st}</span>
        <span class="cmd-log-time muted small">${when}${err}</span>
      </div>
      ${latLine}
    </li>`;
  }).join("");
  renderLatencySummary(cmds);
}

function renderLastSeen() {
  if (!lastSeenDate) { el("lastSeen").textContent = "—"; return; }
  el("lastSeen").textContent = relativeTime(lastSeenDate);
}

function renderSimCarrier(carrier) {
  el("simCarrier").textContent = carrier || "—";
}

// Show the SIM-change banner unless the owner has dismissed this exact change.
function renderSimAlert(alert) {
  const banner = el("simAlert");
  if (!alert || !alert.changedAt || !alert.changedAt.toDate) {
    banner.hidden = true;
    currentSimAlertMs = null;
    return;
  }
  const when = alert.changedAt.toDate();
  currentSimAlertMs = when.getTime();
  if (simAlertDismissedAt && currentSimAlertMs <= simAlertDismissedAt) {
    banner.hidden = true;
    return;
  }
  const from = alert.fromCarrier || "the original SIM";
  const to = alert.toCarrier || "a different SIM";
  el("simAlertText").textContent = `Was “${from}”, now “${to}” · ${relativeTime(when)}`;
  banner.hidden = false;
}

el("simAlertDismiss").addEventListener("click", () => {
  if (currentSimAlertMs) simAlertDismissedAt = currentSimAlertMs;
  el("simAlert").hidden = true;
});

// Keep "x min ago" fresh even without a new snapshot.
setInterval(renderLastSeen, 30_000);

function relativeTime(date) {
  const secs = Math.round((Date.now() - date.getTime()) / 1000);
  if (secs < 45) return "just now";
  const mins = Math.round(secs / 60);
  if (mins < 60) return `${mins} min ago`;
  const hrs = Math.round(mins / 60);
  if (hrs < 24) return `${hrs} hr ago`;
  const days = Math.round(hrs / 24);
  return `${days} day${days > 1 ? "s" : ""} ago`;
}

// --- Commands ---------------------------------------------------------------
document.querySelectorAll(".cmd[data-cmd]").forEach((btn) => {
  btn.addEventListener("click", () => sendCommand(btn.dataset.cmd));
});

function sendCommand(type, extra = {}) {
  if (!uid || !deviceId) { showToast("No device to command yet."); return; }
  // Each command is its own document (fix #9) — full history, per-command status.
  db.collection("users").doc(uid).collection("devices").doc(deviceId)
    .collection("commands")
    .add(Object.assign(
      {
        type,
        status: "pending",
        createdAt: firebase.firestore.FieldValue.serverTimestamp()
      },
      extra
    ))
    .then(() => showToast(`"${type}" sent — waiting for the phone to act.`))
    .catch((err) => showToast("Couldn't send: " + err.message));
}

function setCommandsEnabled(enabled) {
  document.querySelectorAll(".cmd[data-cmd]").forEach((b) => { b.disabled = !enabled; });
  ["speakToggle", "speakTextBtn", "speakRecordBtn"].forEach((id) => {
    const b = el(id);
    if (b) b.disabled = !enabled;
  });
}

// --- Speak (Phase 6) --------------------------------------------------------
el("speakToggle").addEventListener("click", () => {
  const panel = el("speakPanel");
  const open = panel.hidden; // about to open?
  panel.hidden = !open;
  el("speakToggle").setAttribute("aria-expanded", String(open));
});

el("speakTextBtn").addEventListener("click", () => {
  const text = el("speakText").value.trim();
  if (!text) { showToast("Type a message first."); return; }
  sendCommand("speak", { text });
  el("speakText").value = "";
});

el("speakRecordBtn").addEventListener("click", (e) => recordVoice(e.currentTarget));

// Record a short clip in the browser, upload it to the owner's own Storage,
// then send a "speak" command carrying its download URL. The phone streams and
// plays it at alarm volume.
async function recordVoice(btn) {
  if (!uid || !deviceId) { showToast("No device to command yet."); return; }
  if (!navigator.mediaDevices || !window.MediaRecorder) {
    showToast("Recording isn't supported in this browser."); return;
  }

  let stream;
  try {
    stream = await navigator.mediaDevices.getUserMedia({ audio: true });
  } catch (err) {
    showToast("Microphone permission denied."); return;
  }

  const label = btn.textContent;
  const chunks = [];
  const rec = new MediaRecorder(stream);
  mediaRecorder = rec;

  rec.ondataavailable = (e) => { if (e.data && e.data.size) chunks.push(e.data); };
  rec.onstop = async () => {
    stream.getTracks().forEach((t) => t.stop());
    btn.classList.remove("recording");
    btn.textContent = label;
    btn.disabled = false;

    const mime = rec.mimeType || "audio/webm";
    const ext = mime.includes("mp4") || mime.includes("aac") ? "m4a" : "webm";
    const blob = new Blob(chunks, { type: mime });
    try {
      showToast("Uploading voice clip…");
      const ref = storage.ref().child(`${uid}/voice/${Date.now()}.${ext}`);
      await ref.put(blob);
      const url = await ref.getDownloadURL();
      sendCommand("speak", { url });
    } catch (err) {
      showToast("Upload failed: " + err.message);
    }
  };

  btn.classList.add("recording");
  btn.textContent = "● Recording…";
  rec.start();
  setTimeout(() => { if (rec.state !== "inactive") rec.stop(); }, 5000);
}

// --- Toast ------------------------------------------------------------------
let toastTimer = null;
function showToast(msg) {
  const t = el("toast");
  t.textContent = msg;
  t.hidden = false;
  clearTimeout(toastTimer);
  toastTimer = setTimeout(() => { t.hidden = true; }, 4000);
}
