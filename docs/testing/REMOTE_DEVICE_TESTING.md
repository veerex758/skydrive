# SpaceDrive remote physical-device testing

## Testing layers

1. **Pull-request CI (required):** Keep the existing GitHub Actions Android emulator matrix on API 33, 34 and 35. The API 35 `verify` job also runs cloud checks, Kotlin unit tests, Android lint, debug/release APK and AAB builds, environment-isolation checks, checksums and the One-Go acceptance gate.
2. **Remote physical-device automation (next):** Integrate Google Cloud Developer Device Platform (DDP) Device Run for unattended Android instrumentation runs against physical devices. Prefer Device Run for CI; Device Streaming is for interactive debugging and investigation.
3. **Handset-specific acceptance (required):** Record evidence for the actual Infinix X6525D, one TECNO handset and one Samsung handset. A generic device from the same manufacturer is not proof for the exact target model.

## DDP integration requirements

- Use the DDP Device Catalog to discover devices with the Automation product capability and record exact model, OS/API level and build identifiers.
- Confirm that the catalog includes the target Samsung and Transsion/TECNO devices. Transsion availability does not guarantee that the Infinix X6525D SKU is available.
- Do not claim an Infinix X6525D pass unless that exact model/SKU is returned by the catalog and the test is run on it. If unavailable, record the gap and arrange a physical handset run.
- Use the Device Run API/CLI to upload the built app and instrumentation APK, execute the existing Android instrumentation suite, and retain execution logs, screenshots and test results as CI artifacts.
- Keep DDP credentials in GitHub Actions secrets or workload identity federation. Never commit service-account JSON, OAuth tokens or private keys.
- Keep the physical-device job separate from the emulator matrix. It must not weaken or replace the existing required emulator jobs.
- Start with one device per OEM and API level where available; expand only after the initial runs are stable.

## Cost and access controls

DDP is currently documented as a Preview service. Device Streaming documentation describes a default monthly allowance of 30 physical-device minutes for projects without a billing account; quotas and product eligibility must be checked in the selected Google Cloud project before use. Device Run and Device Streaming have different capabilities and quotas. Do not enable paid billing or incur charges without the project owner's explicit approval. Use short reservations/runs, inspect quota and billing status first, and release sessions promptly.

## Acceptance checklist

- [ ] Existing GitHub Actions API 33, 34 and 35 emulator jobs are green on the exact PR head.
- [ ] Cloud checks, unit tests, lint, debug/release builds, environment isolation, checksums and One-Go gate are green.
- [ ] DDP project, APIs, IAM permissions and available no-charge quota are verified.
- [ ] Exact target model/SKU and Android build are recorded for each physical test.
- [ ] Infinix X6525D: install/upgrade, launch, voice permission grant/deny/revoke, task creation, app background/foreground, process kill/restart, WorkManager recovery under battery restrictions, emergency stop, offline behavior, crash/ANR, memory and thermal/battery observations.
- [ ] TECNO: same acceptance suite, including OEM battery/background restrictions.
- [ ] Samsung: same acceptance suite, including OEM background restrictions and assistant-role/Quick Settings behavior.
- [ ] APK SHA-256, app version/commit, device model/SKU, Android build/security patch, ABI, test results and relevant logs are stored with the acceptance record.
- [ ] Any failure is triaged and fixed; no OEM-wide compatibility claim is made from one model.

## Current status

The GitHub Actions emulator matrix is already configured. Physical-device automation is not yet configured: a DDP project, permissions, eligible device catalog and secure CI authentication must be verified first. The exact Infinix X6525D availability must be checked rather than assumed.
