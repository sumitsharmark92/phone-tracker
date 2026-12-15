# Command relay — Cloud Function

Watches `users/{uid}/devices/{deviceId}`; on a `command.status == "pending"`
write, sends a high-priority FCM data message to the device and flips the
command to `done`/`failed`.

## Requires the Blaze plan

Deploying **any** Cloud Function requires Firebase's **Blaze (pay-as-you-go)**
plan — the free Spark plan can't deploy functions. Blaze has a perpetual free
tier (2M invocations/mo), so this project realistically costs **$0**, but Blaze
needs a billing account (credit card) on file.

**No credit card?** Use the standalone `../relay/` script instead — identical
behavior, no Blaze, runs anywhere.

## Deploy

```bash
cd functions
npm install
firebase deploy --only functions
```

No service-account key needed: the function authenticates as its own service
account (Application Default Credentials). Nothing secret lives in this folder.

## How "done" is defined (read this)

`done` means **the push was accepted by FCM**, not that the phone executed the
command. For a true end-to-end ack, Phase 5's handlers on the phone should write
the status back (e.g. `acknowledged`) after acting. For `locate`, you already
get a real round-trip signal: the map marker moves when the fix uploads.

## Latency test hook

Each successful relay stamps `command.sentAt` (server time). Compare it with the
phone-side `receivedAt` (logged in `TrackerMessagingService.onMessageReceived`)
to measure true push latency across the device states in the main README.

## Efficiency note (later refinement)

This triggers on every write to the device doc — including the once-a-minute
location summary — and returns early when there's no pending command. Harmless
and well inside the free tier. When we add the activity log (fix #9), moving
commands to a `commands/{autoId}` subcollection with `onDocumentCreated` makes
this fire only on real commands and keeps full history.
