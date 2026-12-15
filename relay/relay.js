/**
 * Device Guardian — standalone command relay (NO Blaze plan required)
 *
 * Does exactly what the Cloud Function does, but runs as a plain Node process
 * you can start on your laptop (or any free host). It listens to Firestore for
 * newly created, pending commands and sends high-priority FCM data messages.
 *
 * Fix #9: commands are per-document under
 *   users/{uid}/devices/{deviceId}/commands/{commandId}
 * so this watches the `commands` collection group. It marks each "sent"/"failed";
 * the phone writes "done"/"failed" back once it carries the command out.
 *
 * Why this exists: deploying a Cloud Function requires the Blaze plan. FCM
 * sending is free on any plan, so this script sends it directly via the Admin
 * SDK — no Blaze, no credit card.
 *
 * SECURITY: this needs a service-account key, which stays LOCAL and is
 * gitignored. It is server-side only — never ship it in the app or the website.
 * Get it from: Firebase console -> Project settings -> Service accounts ->
 * "Generate new private key". Save it as relay/serviceAccountKey.json, or point
 * GOOGLE_APPLICATION_CREDENTIALS at it.
 */
const path = require("path");
const admin = require("firebase-admin");

const keyPath =
  process.env.GOOGLE_APPLICATION_CREDENTIALS ||
  path.join(__dirname, "serviceAccountKey.json");

let serviceAccount;
try {
  // eslint-disable-next-line import/no-dynamic-require, global-require
  serviceAccount = require(keyPath);
} catch (e) {
  console.error(
    `\nCould not load service-account key at:\n  ${keyPath}\n\n` +
      "Download it from the Firebase console (Project settings -> Service " +
      "accounts -> Generate new private key) and save it there, or set " +
      "GOOGLE_APPLICATION_CREDENTIALS.\n"
  );
  process.exit(1);
}

admin.initializeApp({ credential: admin.credential.cert(serviceAccount) });

const db = admin.firestore();
const messaging = admin.messaging();

console.log("Relay running. Watching for pending commands — Ctrl-C to stop.\n");

// collectionGroup("commands") covers every device's commands. The Admin SDK
// bypasses security rules. On startup every existing command arrives as "added";
// the status guard below skips the ones that aren't pending, so only genuinely
// new commands are relayed. Status updates (sent/done) arrive as "modified" and
// are ignored. (A test rig; fine to read history on startup.)
db.collectionGroup("commands").onSnapshot(
  (snapshot) => {
    snapshot.docChanges().forEach((change) => {
      if (change.type !== "added") return;
      void handle(change.doc);
    });
  },
  (err) => console.error("Listener error:", err.message)
);

async function handle(doc) {
  const cmd = doc.data();
  if (!cmd || cmd.status !== "pending") return;

  // The fcmToken lives on the parent device doc (commands -> device).
  const deviceRef = doc.ref.parent.parent;
  const deviceSnap = await deviceRef.get();
  const token = deviceSnap.get("fcmToken");

  if (!token) {
    await doc.ref.update({
      "status": "failed",
      "error": "no fcmToken on device",
    });
    return;
  }

  const message = {
    token,
    data: {
      type: String(cmd.type || ""),
      url: cmd.url ? String(cmd.url) : "",
      text: cmd.text ? String(cmd.text) : "",
      commandId: doc.id,
    },
    android: { priority: "high" },
  };

  try {
    const id = await messaging.send(message);
    console.log(`[${new Date().toISOString()}] sent "${cmd.type}" -> ${doc.id} (${id})`);
    await doc.ref.update({
      "status": "sent",
      "sentAt": admin.firestore.FieldValue.serverTimestamp(),
    });
  } catch (err) {
    console.error(`send failed for ${doc.id}:`, err.message);
    await doc.ref.update({
      "status": "failed",
      "error": String(err.message),
    });
  }
}
