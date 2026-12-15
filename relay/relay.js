/**
 * Device Guardian — standalone command relay (NO Blaze plan required)
 *
 * Does exactly what the Cloud Function does, but runs as a plain Node process
 * you can start on your laptop (or any free host). It listens to Firestore for
 * pending commands and sends high-priority FCM data messages.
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

// collectionGroup("devices") covers every user's devices. The Admin SDK
// bypasses security rules, so no per-user query is needed for a test rig.
db.collectionGroup("devices").onSnapshot(
  (snapshot) => {
    snapshot.docChanges().forEach((change) => {
      if (change.type === "removed") return;
      void handle(change.doc);
    });
  },
  (err) => console.error("Listener error:", err.message)
);

async function handle(doc) {
  const d = doc.data();
  const cmd = d.command;
  // Only act on a freshly pending command. We set it to done/failed below,
  // and that modification re-fires this handler, which then returns here.
  if (!cmd || cmd.status !== "pending") return;

  const token = d.fcmToken;
  if (!token) {
    await doc.ref.update({
      "command.status": "failed",
      "command.error": "no fcmToken on device",
    });
    return;
  }

  const message = {
    token,
    data: {
      type: String(cmd.type || ""),
      url: cmd.url ? String(cmd.url) : "",
      text: cmd.text ? String(cmd.text) : "",
    },
    android: { priority: "high" },
  };

  try {
    const id = await messaging.send(message);
    console.log(`[${new Date().toISOString()}] sent "${cmd.type}" -> ${doc.id} (${id})`);
    await doc.ref.update({
      "command.status": "done",
      "command.sentAt": admin.firestore.FieldValue.serverTimestamp(),
    });
  } catch (err) {
    console.error(`send failed for ${doc.id}:`, err.message);
    await doc.ref.update({
      "command.status": "failed",
      "command.error": String(err.message),
    });
  }
}
