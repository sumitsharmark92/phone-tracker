# Standalone command relay (no Blaze plan needed)

Identical behavior to the Cloud Function in `../functions/`, but runs as a plain
Node process — so you can test the full command loop **without upgrading to
Blaze and without a credit card**. FCM sending is free on any plan.

## Setup

1. **Get a service-account key** (this is the only secret involved):
   Firebase console → Project settings → **Service accounts** →
   **Generate new private key**. Save the downloaded file as
   `relay/serviceAccountKey.json`.
   - It is already gitignored. **Never** commit it, and never put it in the app
     or the website — it grants admin access to your whole project.
2. Install and run:
   ```bash
   cd relay
   npm install
   npm start
   ```
3. Leave it running. Press a command button in the dashboard → you'll see it
   log the send, the phone gets the push, and the dashboard flips the command to
   `done`.

## Run it on a free host (optional)

For a relay that stays up without your laptop, run this same script on any
always-on free tier (a small VM, a container host, etc.). Provide the key via
`GOOGLE_APPLICATION_CREDENTIALS` as a mounted secret rather than committing it.

## Which should I use — this or the Cloud Function?

| | `relay/` (this) | `functions/` (Cloud Function) |
|---|---|---|
| Firebase plan | **Spark (free) works** | **Blaze required** |
| Credit card | No | Yes (even if $0) |
| Key management | You hold a key file (local) | None — uses built-in creds |
| Always-on | Only while the process runs | Managed, always-on |
| Best for | Testing now; no-card setups | The real deployed project |

Start here to get the loop working today; switch to the Cloud Function when
you're ready to go to Blaze. The dashboard and the phone don't change either
way — both write/read the same `command` field.
