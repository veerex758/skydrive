# SpaceDrive cloud AI gateway

The cloud service is an optional task-planning extension. Android local inference, the deterministic lightweight fallback, saved plans and action execution continue to work without cloud access.

## API

- \`POST /api/v1/auth/enroll\`: exchanges a one-time pairing code for a 15-minute access token and a rotating refresh token.
- \`POST /api/v1/auth/refresh\`: rotates the refresh token and issues a new 15-minute access token.
- \`POST /api/v1/auth/revoke\`: revokes the device session.
- \`POST /api/v1/plan\`: accepts the current task request and returns a proposed plan.
- \`GET /api/v1/health\`: performs a no-cost gateway configuration and Redis PING check. It does not make an AI-provider request.

The Android app validates cloud output locally and still requires explicit user approval for every action. The plan API only accepts the task request text. It does not accept files, screen captures, notifications, credentials, private notes or saved task history.

## Server configuration

Set these as encrypted server-side Vercel environment variables for the cloud project:

- \`SPACEDRIVE_CLOUD_JWT_SECRET\`: cryptographically random secret of at least 32 characters. It must remain server-side.
- \`SPACEDRIVE_AI_API_KEY\`: AI provider key. Never include it in the Android build.
- \`SPACEDRIVE_AI_COMPLETIONS_URL\`: HTTPS OpenAI-compatible chat completions endpoint.
- \`SPACEDRIVE_AI_MODEL\`: model identifier supported by the selected endpoint.
- \`SPACEDRIVE_RATE_LIMIT_REDIS_URL\`: HTTPS Upstash Redis REST URL.
- \`SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN\`: Upstash Redis REST bearer token.

The Android Settings screen can run a no-cost GET health check before enabling cloud routing. A healthy response confirms gateway configuration and Redis connectivity, but does not spend provider credits or verify that a specific AI model can generate. All three auth routes and the planning route use the same Redis database. A Redis outage fails closed for cloud authentication and cloud planning; it does not disable local inference.

The Vercel project root directory must be \`cloud\`. The Android build embeds the public planning endpoint \`https://spacedrive-nine.vercel.app/api/v1/plan\` by default. Override it with the Gradle property \`-PSPACEDRIVE_CLOUD_AI_URL=...\`, the \`SPACEDRIVE_CLOUD_AI_URL\` build environment variable, or the GitHub Actions repository variable of the same name. The URL is public configuration, not a credential.

## Pair a device

Pairing is operator-controlled beta enrollment. Generate a short-lived one-time code from a trusted machine with the same Upstash credentials used by Vercel. Do not put the Redis token or JWT signing secret in the Android app.

1. In the \`cloud\` directory, securely pull the Vercel Production environment into the ignored local \`.env.local\` file:
   \`\`\`bash
   npx vercel env pull .env.local --environment production
   \`\`\`
2. Load the local file in your current trusted shell and create a one-time pairing code:
   \`\`\`bash
   set -a
   . ./.env.local
   set +a
   node scripts/create-pairing-code.mjs <owner-or-user-id> 15
   \`\`\`
3. Enter the printed one-time code in SpaceDrive Android Settings and select **Connect this device securely**. The code is single-use and expires after 15 minutes.

The owner/user ID becomes the device session's subject and is used for per-session rate-limit partitioning. The pairing code is stored in Redis only as a SHA-256 hash. The enrollment endpoint atomically consumes the code, so it cannot be used twice.

## Token and session handling

- Access JWTs are valid for 15 minutes and are checked against the server-side device session on every plan request.
- Refresh tokens are random, stored on Android only inside the existing Android Keystore-encrypted settings store, and stored in Redis only as a SHA-256 hash.
- Each refresh rotates the refresh token. A previous refresh token cannot be reused.
- Device sessions have a maximum lifetime of 90 days. Re-pair the device after expiry.
- Disconnecting from Settings revokes the remote session before deleting local credentials. If the phone is offline or revocation cannot be confirmed, credentials are retained so revocation can be retried; the user can still switch to Local only mode.
- The previous static operator-issued JWT script has been retired. Use one-time device pairing.

## Privacy and routing

- Cloud AI is off by default.
- Automatic mode prefers local inference and only uses cloud after explicit opt-in when local inference is unavailable or fails.
- Local only mode never makes an inference request to the cloud.
- Cloud only mode also requires explicit opt-in.
- The Android client sends only the current task request over HTTPS. It never sends local task history, notes, credentials, screen contents or notifications.
- Every cloud-generated plan passes through the same on-device parser and per-step approval boundary as a local plan.

## Before public launch

This is controlled beta device enrollment, not a complete consumer account platform. Add authenticated account login, user-facing device management, subscription entitlements, support and incident response, privacy policy, abuse monitoring, and provider-cost limits before opening general or paid access. Also validate the deployed Vercel endpoints and sandbox/provider behavior before enabling production cloud use.
