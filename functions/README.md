# Command relay — Cloud Function

Triggers on CREATE of a command document under
`users/{uid}/devices/{deviceId}/commands/{commandId}` (fix #9). For a `pending`
command it reads the parent device's `fcmToken`, sends a high-priority FCM data
message carrying the `commandId`, and marks the command `sent` (or `failed`).
The phone writes `done`/`failed` back to the same doc once it carries the
command out.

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

## Command status lifecycle (read this)

```
pending   dashboard created the command doc
  → sent  this relay delivered the push to FCM        (sets status + sentAt)
  → done  the PHONE actually carried it out            (CommandAck, sets doneAt)
  → failed  relay couldn't send (no token/FCM error) OR the phone reported failure
```

`sent` is only "push accepted by FCM". The real end-to-end ack is `done`, which
the phone writes via `CommandAck` after executing (fix #9 made this possible by
giving each command a stable id). The dashboard treats `doneAt` as authoritative,
so a late `sent` write can't mask a `done`.

## Latency measurement

Each successful relay stamps `sentAt` (Firestore server time) on the command.
The phone then stamps `receivedAt` (device time) + `fcmSentTime` (FCM server
time) in `onMessageReceived`, and `doneAt` when it executes. The dashboard reads
these off the command doc and shows relay / push~ / round-trip latency, with a
skew-free **round-trip** median+worst summary. See the main README's
"FCM latency measurement" section. Phone-side also logs to Logcat
(`adb logcat -s FcmLatency`).

## Efficiency

Now that commands are their own documents, this fires only on a real command —
not on the once-a-minute location summary — and keeps full history for the
dashboard's activity log.
