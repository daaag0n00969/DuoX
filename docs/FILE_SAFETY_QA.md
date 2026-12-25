# File safety QA (DuoX)

This change is stacked on the Yandex Disk development branch, not published as a release.
The JVM tests use temporary directories and a fake HTTP server; never use irreplaceable files to test failure paths.

## Disposable phone / emulator smoke check

1. Back up important files separately. Install the matching debug build only if Android accepts the existing signing identity; do not uninstall a previous app to force an update. Use a disposable local `DuoX-QA` directory and a separate disposable Yandex folder.
2. Copy one short file and a folder containing a nested file and an empty folder in both directions. Open them, use file properties or independent SHA-256 checks to compare the content. Verify that Copy leaves the originals and Move removes only confirmed originals. Repeat with a name containing spaces and two same-size, different-content files. Exercise Skip, Keep both, and Replace individually.
3. During a larger disposable copy, turn off the network or cancel. Reconnect and confirm that the original local source is retained, and that an existing destination was not pre-deleted. A verified cloud staging file may remain under a hidden `.duox-upload-...` name, and the previous remote version under `.duox-backup-...`, after an uncertain commit; turn on hidden files and inspect before cleaning up. After a successful local rollback, only the previous destination should remain. If rollback cannot be completed, `.duox-bak-...` retains the old contents; never clean recovery files blindly.
4. Open cloud/ZIP text as a preview. It must not advertise saving back to the cloud/archive. For local text, edit while a save is in progress, then verify the later draft is still marked unsaved. Change the local test file from another app and verify DuoX reports the external change instead of overwriting it.
5. Create a test ZIP with an empty folder. Try to create an archive on top of an existing name and cancel another archive creation. The existing archive must survive. Extract and compare the files. A CRC mismatch must not replace an existing extracted file.
6. Sign in with the normal Yandex verification-code flow, switch away and back, and cancel/sign out during an attempted login. Cancelled or superseded credentials must not become the active account. Check that normal and landscape panes still open correctly.

## Limits

- The API can return HTTP 202 before an upload is materialized. A unique cloud staging object is verified by length and available content digest (SHA-256 if present; Yandex documents MD5) before commit. Existing remote files are backed up and verified before replacement; a missing checksum or unconfirmed operation fails closed. Native server-side operations still depend on the provider's completion contract.
- Independent apps/devices can edit data between a check and a write/delete. No cross-filesystem transaction is claimed. Avoid simultaneous editing/moving of the same files on multiple devices. Operations interrupted after a cloud server has accepted a request may require refreshing the remote state.
- Verification adds local reads and cloud metadata requests; replacing a cloud file can temporarily require space for an extra recoverable copy. This intentionally prioritizes preservation over maximum throughput.
- Downloading to an app cache and previewing is not cloud editing. Cache files are temporary; copy to a normal folder if you want to make durable changes.
