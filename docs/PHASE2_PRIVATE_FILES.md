# Private file-management slice

Implemented on the Phase 2 feature branch:
- User-picked document imports are copied into app-private storage with a 50 MB file-size ceiling and sanitized file names.
- A private file list shows app-generated media, diagnostics reports and imported documents.
- Files can be renamed, deleted with a confirmation dialog, or exported to a destination chosen through Android's document picker.
- The file manager does not scan shared storage or other applications' private sandboxes and requires no broad storage permission.
- Unit tests cover file-name sanitization and rejection of unsafe names.

Verification remains conditional on the Android CI run and physical-device acceptance.
