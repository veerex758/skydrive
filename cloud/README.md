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

The gateway accepts only a short task request. It does not accept files, screen captures, notifications, credentials, private notes, or saved task history. The Android app validates the returned plan again with its own capability allowlist and still requires user approval for every action.

## Vercel environment variables

Configure these as encrypted server-side environment variables in the Vercel project:

- `SPACEDRIVE_CLOUD_JWT_SECRET`: random secret of at least 32 characters.
- `SPACEDRIVE_AI_API_KEY`: AI provider key; never put this in the Android app.
- `SPACEDRIVE_AI_COMPLETIONS_URL`: HTTPS OpenAI-compatible chat completions URL.
- `SPACEDRIVE_AI_MODEL`: model identifier supported by that endpoint.

Set `SPACEDRIVE_CLOUD_AI_URL` in the Android build environment to the deployed endpoint URL, for example `https://your-cloud-project.vercel.app/api/v1/plan`. This URL is public configuration, not a secret.

## Beta access tokens

Issue a short-lived, user/device-scoped token from a trusted machine:

```bash
SPACEDRIVE_CLOUD_JWT_SECRET='the-same-server-secret' node scripts/issue-access-token.mjs <user-or-device-id> 7
```

Paste the resulting token into SpaceDrive Settings. The app encrypts it using Android Keystore. Do not commit the server signing secret or issued tokens. Tokens expire; issue a new one when needed.

## Before public launch

This endpoint is a controlled beta foundation, not a complete commercial account platform. Before public access, add durable per-account rate limiting and usage metering, token issuance/refresh through authenticated accounts, subscription entitlement checks, abuse monitoring, provider cost limits, and a privacy policy. Do not open general access until these controls are deployed.
