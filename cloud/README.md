# SpaceDrive cloud AI gateway

This service is an optional cloud task-planning gateway. The Android app remains local-first and does not require this service for offline operation.

## API

`POST /api/v1/plan`

Request:
```json
{ "request": "Open Android settings", "schema": "spacedrive.task-plan.v1" }
```

Response:
```json
{ "plan": "{...validated JSON task plan...}" }
```

The gateway accepts only a short task request and allows at most 60 planning requests per device subject in each one-hour window. The Redis counter uses an atomic increment-with-expiry operation and the endpoint fails closed when rate-limit storage is unavailable. It does not accept files, screen captures, notifications, credentials, private notes, or saved task history. The Android app validates the returned plan again with its own capability allowlist and still requires user approval for every action.

## Vercel environment variables

Configure these as encrypted server-side environment variables in the Vercel project:

- `SPACEDRIVE_CLOUD_JWT_SECRET`: random secret of at least 32 characters.
- `SPACEDRIVE_AI_API_KEY`: AI provider key; never put this in the Android app.
- `SPACEDRIVE_AI_COMPLETIONS_URL`: HTTPS OpenAI-compatible chat completions URL.
- `SPACEDRIVE_AI_MODEL`: model identifier supported by that endpoint.
- `SPACEDRIVE_RATE_LIMIT_REDIS_URL`: HTTPS Upstash Redis REST URL used for per-device request counters.
- `SPACEDRIVE_RATE_LIMIT_REDIS_TOKEN`: Upstash Redis REST bearer token. Keep it server-side only.

The Android build embeds the public endpoint `https://spacedrive-nine.vercel.app/api/v1/plan` by default. Override it with the Gradle property `-PSPACEDRIVE_CLOUD_AI_URL=...`, the `SPACEDRIVE_CLOUD_AI_URL` build environment variable, or the GitHub Actions repository variable of the same name. This URL is public configuration, not a secret. Cloud AI remains disabled until the user opts in and enters a valid issued device token.

## Beta access tokens

Issue a short-lived, user/device-scoped token from a trusted machine:

```bash
SPACEDRIVE_CLOUD_JWT_SECRET='the-same-server-secret' node scripts/issue-access-token.mjs <user-or-device-id> 7
```

Paste the resulting token into SpaceDrive Settings. The app encrypts it using Android Keystore. Do not commit the server signing secret or issued tokens. Tokens expire; issue a new one when needed.

## Before public launch

This endpoint is a controlled beta foundation, not a complete commercial account platform. Before public access, add token issuance/refresh through authenticated accounts, subscription entitlement checks, abuse monitoring, provider cost limits, and a privacy policy. The current operator-issued tokens and per-device request limit are beta controls, not a replacement for a full account system. Do not open general access until these controls are deployed.
