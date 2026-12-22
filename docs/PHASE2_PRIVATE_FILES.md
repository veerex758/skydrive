# Private file-management slice

SpaceDrive manages only the app-private files/media, files/operations and files/imported buckets. It does not scan shared storage or another application's private sandbox, and it does not request broad storage permission.

## Encryption at rest

- Every managed file is stored as a chunked AES-256-GCM stream. A non-exportable AES key is held by Android Keystore; plaintext file content is not written into the persistent managed buckets.
- Each 256 KiB chunk has its own random GCM nonce and authentication tag. An authenticated footer binds the frame count and plaintext length and detects truncation, reordering or appended data.
- Reads, exports and portable backups decrypt into a temporary app-cache file and expose it only after every chunk and the authenticated footer validate. A failed staging operation deletes the temporary plaintext; successful temporary plaintext is deleted when the operation closes, and abandoned staging files are swept on a later file-list refresh.
- Existing plaintext files from earlier versions are migrated the first time the managed file list is opened or the file is accessed. Migration writes an encrypted replacement, checks its authenticated footer and exact encoded length, then atomically replaces the original. Every data chunk is fully authenticated before a later read or export exposes plaintext. A failed migration leaves the original file unchanged. Legacy plaintext remains readable/exportable with a visible warning so a low-storage or temporary Keystore failure does not lock the user out. Files that fail verification remain visible as unreadable, and the user can still delete them without decrypting. If the device key is missing or invalidated, delete unreadable encrypted files before restoring a portable backup so a fresh local key can be created.
- Camera photos/videos and diagnostics reports are written to short-lived app-cache staging files, then encrypted before being committed into a managed bucket.
- The file manager supports bounded imports, search, TXT/Markdown/CSV editing, safe rename/move/delete and user-selected export. Imports are limited to 50 MB, text editing to 1 MB, and a managed file to 1 GB.
- The separate portable file backup adds passphrase-derived AES-256-GCM encryption, so it can be restored on another installation. The Android Keystore key itself is not exported. Losing the device key without a portable backup may make on-device files unrecoverable.

## Verification

The new Android instrumentation suite includes coverage for multi-chunk Keystore encryption, tamper detection, empty files, encrypted text storage, legacy plaintext migration and importing a completed camera/diagnostics-style cache file. Those tests are authored but still require a green CI run for the exact branch commit.

Physical acceptance remains separate: verify camera/recording finalization, large-file storage pressure, key behavior after app update/reinstall, export/restore with a user-selected destination, and sustained use on actual handsets. A passing emulator test does not establish performance or hardware-backed Keystore behavior on every device.
