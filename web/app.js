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

// Shared state
let uid = null;
let deviceId = null;
let map = null;
let marker = null;
let unsubscribe = null;
let lastSeenDate = null;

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

      el("deviceName").textContent = d.name || "My phone";
      renderBattery(d.battery);
      renderLastCommand(d.command);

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

function renderBattery(battery) {
  const known = typeof battery === "number" && battery >= 0;
  const pct = known ? Math.max(0, Math.min(100, battery)) : 0;
  el("batteryFill").style.width = pct + "%";
  el("batteryFill").style.background =
    pct <= 15 ? "var(--danger)" : pct <= 35 ? "#e0a300" : "var(--ok)";
  el("batteryText").textContent = known ? pct + "%" : "—";
}

function renderLastCommand(command) {
  if (!command || !command.type) { el("lastCommand").textContent = "—"; return; }
  const status = command.status || "pending";
  el("lastCommand").textContent = `${command.type} · ${status}`;
}

function renderLastSeen() {
  if (!lastSeenDate) { el("lastSeen").textContent = "—"; return; }
  el("lastSeen").textContent = relativeTime(lastSeenDate);
}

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
  db.collection("users").doc(uid).collection("devices").doc(deviceId)
    .update({
      command: Object.assign(
        {
          type,
          status: "pending",
          createdAt: firebase.firestore.FieldValue.serverTimestamp()
        },
        extra
      )
    })
    .then(() => showToast(`"${type}" sent — waiting for the phone to act.`))
    .catch((err) => showToast("Couldn't send: " + err.message));
}

function setCommandsEnabled(enabled) {
  document.querySelectorAll(".cmd[data-cmd]").forEach((b) => { b.disabled = !enabled; });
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
