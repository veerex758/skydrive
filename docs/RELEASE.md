# SpaceDrive release preparation

## Signing model

The repository does not contain a signing key. Release signing reads four environment values and never stores them in Git:

- SPACEDRIVE_KEYSTORE_FILE
- SPACEDRIVE_KEYSTORE_PASSWORD
- SPACEDRIVE_KEY_ALIAS
- SPACEDRIVE_KEY_PASSWORD

For GitHub Actions, upload the base64-encoded keystore to a protected repository secret named SPACEDRIVE_KEYSTORE_BASE64. Add the other three values as separate protected secrets. Do not add the keystore or passwords to repository files, pull-request comments or chat.

## Create an upload keystore on a trusted computer

Run keytool on a computer you control. Keep the generated file in a private backup location and do not commit it.

    keytool -genkeypair -v -keystore spacedrive-upload.jks -keyalg RSA -keysize 4096 -validity 10000 -alias spacedrive-upload

Export a Base64 copy for the GitHub secret without changing the original file:

    base64 -w 0 spacedrive-upload.jks > spacedrive-upload.jks.base64

Copy the Base64 text only into the protected SPACEDRIVE_KEYSTORE_BASE64 GitHub secret. Keep the keystore file and passwords private. The alias in this example is spacedrive-upload; use the same alias in SPACEDRIVE_KEY_ALIAS.

## Build outputs

GitHub Actions produces:
- Debug APK for device acceptance.
- Release APK, signed only when all owner-supplied signing secrets are present.
- Android App Bundle for Google Play, signed only when all owner-supplied signing secrets are present.
- SHA-256 checksums for generated APK and AAB artifacts.

An unsigned release candidate is for build verification only; do not distribute it.

## Google Play preparation

Before first submission:
- Register the Play Console developer account under the legally eligible account holder.
- Review the current target SDK, Data safety, privacy policy, app access and permission declarations.
- Provide support contact, store listing, screenshots, age/content rating and any required testing track.
- Review model licence and third-party dependency notices, and include required Apache 2.0 notices.
- Use Play App Signing and securely manage the upload key according to the Play Console workflow.
- Complete staged rollout and have a tested rollback/recovery process.

Direct APK distribution also needs a trustworthy download channel, signature verification instructions, checksums, privacy notice, support contact and a secure update process. A direct APK does not bypass Android platform policy or applicable law.
