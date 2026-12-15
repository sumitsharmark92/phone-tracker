/**
 * Device Guardian — command relay (Cloud Function, 2nd gen)
 *
 * Watches each device document. When the dashboard writes a command with
 * status "pending", this sends a HIGH-PRIORITY FCM data message to the
 * device's fcmToken, then flips the command to "done" (or "failed") so the
 * dashboard reflects the round trip.
 *
 * Security: this uses the function's OWN service account via Application
 * Default Credentials (initializeApp() with no args). There is NO key file —
 * nothing to leak, nothing to keep out of git.
 *
 * Note on delivery: `android: { priority: "high" }` is what lets the message
 * wake the app from Doze. It is set HERE, server-side — the client can't force
 * it. This is the knob your FCM-latency test depends on.
 */
const { onDocumentUpdated } = require("firebase-functions/v2/firestore");
const { initializeApp } = require("firebase-admin/app");
const { getMessaging } = require("firebase-admin/messaging");
const { FieldValue } = require("firebase-admin/firestore");
const logger = require("firebase-functions/logger");

initializeApp();

exports.relayCommand = onDocumentUpdated(
  "users/{uid}/devices/{deviceId}",
  async (event) => {
    const after = event.data?.after?.data();
    if (!after) return;

    const cmd = after.command;
    // Only act on a freshly pending command. Our own write below sets the
    // status to "done"/"failed", so the re-trigger returns here — no loop.
    if (!cmd || cmd.status !== "pending") return;

    const ref = event.data.after.ref;
    const token = after.fcmToken;

    if (!token) {
      logger.warn(`No fcmToken for device ${event.params.deviceId}`);
      await ref.update({
        "command.status": "failed",
        "command.error": "no fcmToken on device",
      });
      return;
    }

    const message = {
      token,
      // DATA-only (no notification block) so the phone's onMessageReceived
      // handles it even in the background, instead of the system tray.
      data: {
        type: String(cmd.type || ""),
        url: cmd.url ? String(cmd.url) : "",
        text: cmd.text ? String(cmd.text) : "",
      },
      android: { priority: "high" },
    };

    try {
      const messageId = await getMessaging().send(message);
      logger.info(`Relayed "${cmd.type}" to ${event.params.deviceId}`, { messageId });
      await ref.update({
        "command.status": "done",
        "command.sentAt": FieldValue.serverTimestamp(),
      });
    } catch (err) {
      logger.error("FCM send failed", err);
      await ref.update({
        "command.status": "failed",
        "command.error": String(err?.message || err),
      });
    }
  }
);
