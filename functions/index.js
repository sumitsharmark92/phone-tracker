/**
 * Device Guardian — command relay (Cloud Function, 2nd gen)
 *
 * Fix #9 — commands are now their own documents under
 *   users/{uid}/devices/{deviceId}/commands/{commandId}
 * so each has a stable id and status, and the dashboard keeps a full history
 * (activity log). This triggers on CREATE of a command (not on every device-doc
 * write), sends a HIGH-PRIORITY FCM data message carrying the commandId, and
 * marks the command "sent" (or "failed"). The phone then writes "done"/"failed"
 * back to the same doc once it actually carries the command out (CommandAck).
 *
 * Security: uses the function's OWN service account via Application Default
 * Credentials (initializeApp() with no args). There is NO key file.
 *
 * Delivery: `android: { priority: "high" }` is what lets the message wake the
 * app from Doze. It is set HERE, server-side — the client can't force it.
 */
const { onDocumentCreated } = require("firebase-functions/v2/firestore");
const { initializeApp } = require("firebase-admin/app");
const { getMessaging } = require("firebase-admin/messaging");
const { FieldValue } = require("firebase-admin/firestore");
const logger = require("firebase-functions/logger");

initializeApp();

exports.relayCommand = onDocumentCreated(
  "users/{uid}/devices/{deviceId}/commands/{commandId}",
  async (event) => {
    const snap = event.data;
    if (!snap) return;

    const cmd = snap.data();
    // Only act on a freshly created, still-pending command.
    if (!cmd || cmd.status !== "pending") return;

    // The fcmToken lives on the parent device doc (commands -> device).
    const deviceRef = snap.ref.parent.parent;
    const deviceSnap = await deviceRef.get();
    const token = deviceSnap.get("fcmToken");

    if (!token) {
      logger.warn(`No fcmToken for device ${event.params.deviceId}`);
      await snap.ref.update({
        status: "failed",
        error: "no fcmToken on device",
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
        commandId: event.params.commandId,
      },
      android: { priority: "high" },
    };

    try {
      const messageId = await getMessaging().send(message);
      logger.info(`Relayed "${cmd.type}" (${event.params.commandId})`, { messageId });
      // "sent" = push accepted by FCM. The phone writes "done" when it executes.
      await snap.ref.update({
        status: "sent",
        sentAt: FieldValue.serverTimestamp(),
      });
    } catch (err) {
      logger.error("FCM send failed", err);
      await snap.ref.update({
        status: "failed",
        error: String(err?.message || err),
      });
    }
  }
);
