# DuoX

DuoX is a modern, smartphone-ergonomic dual-pane file manager for Android, inspired by Total Commander. Version **0.1.0** is the foundation: two independent panes, local storage, ZIP, search, a text editor, and a CI/release pipeline that future work can build on.

## Features (v0.1.0)

- Two independent panes with their own directory, back/forward history, tabs, sort, filter, and selection
- Portrait: swipe between panes with a thumb-friendly bottom action bar
- Landscape / tablet: classic side-by-side panes with an active-pane indicator
- Local volumes, quick access (Home, Downloads, Documents, DCIM, Pictures, Music), and pinned bookmarks
- Copy, move, rename, batch rename, create folder/file, delete, properties (recursive size + SHA-256)
- Background operations with progress, cancellation, and Overwrite / Skip / Keep both
- ZIP browse, compress, and extract
- Recursive filename search (substring or `*` / `?` wildcards) with jump-to-file
- Built-in text viewer/editor and FileProvider Open With / Share
- English and Russian UI
- Theme (System / Light / Dark), Dynamic Color, hidden files, default sort, list density, delete confirmation

## Requirements

- JDK 17 or newer
- Android SDK with `platforms;android-35` and `build-tools;35.0.0`
- `minSdk 26`, `targetSdk 35`, `compileSdk 35`
- Application ID: `io.duox.filemanager`

## Build

```bash
./gradlew testDebugUnitTest
./gradlew lintDebug
./gradlew assembleDebug
```

The debug APK is written to `app/build/outputs/apk/debug/`.

`app/debug.keystore` is a shared **non-secret** debug signing key (`alias androiddebugkey`, store/key password `android`). Local and CI `assembleDebug` builds use it so debug APKs share one certificate and can be installed as in-place updates. It is never used for release builds.

Yandex Disk OAuth uses PKCE and never needs a client secret. The registered public DuoX client ID is provided by `app/yandex-client-id.txt`; a fresh install can start sign-in without manually entering the ID. Developers may optionally override the public ID for local builds:

```bash
# gradle.properties, local.properties, or -P
YANDEX_OAUTH_CLIENT_ID=your-public-client-id
```

An empty override falls back to the registered DuoX public ID. Existing user-configured IDs are preserved. The stable release workflow requires the registered ID and checks it in the packaged APK. Do not commit tokens or secrets.

Override version metadata for local or CI builds:

```bash
./gradlew assembleRelease -PversionName=0.1.0 -PversionCode=100
```

Defaults are `versionName=0.1.0` and `versionCode=1`.

## Storage permission

- Android 11+: DuoX shows an in-app screen that opens the system **All files access** toggle (`MANAGE_EXTERNAL_STORAGE`).
- Android 8–10: DuoX requests legacy read/write storage permissions.

## Release

Push a tag matching `v*`:

```bash
git tag v0.1.0
git push origin v0.1.0
```

`.github/workflows/release.yml` runs unit tests, derives `versionName` / `versionCode` from the tag, and publishes a GitHub Release with generated notes and APK files.

If these repository secrets exist, the release APK is signed:

- `KEYSTORE_BASE64`
- `KEYSTORE_PASSWORD`
- `KEY_ALIAS`
- `KEY_PASSWORD`

The release job also requires the dedicated **public** SHA-256 certificate fingerprint in `app/release-cert.sha256`. Without production signing secrets and a verified pin, the job fails closed and never publishes a debug/unsigned APK. A signed production APK has the exact name `DuoX-vX.Y.Z.apk`. Keep the signing key and password outside Git; never reuse the shared debug key.

Settings → About checks the public GitHub latest stable release, validates the exact asset, SHA-256, size, Android package, version code and installed/pinned certificate, and opens the Android installer only after verification. Debug builds can open the Releases page but cannot install updates through the app; the debug package is separate from the stable package.

CI on pull requests and `main` runs tests, lint, and `assembleDebug`, then uploads the debug APK.

## Architecture

```
ui/          Compose screens, theme, dialogs
viewmodel/   StateFlow ViewModels
domain/      Models and pure pane/tab reducers
data/        Settings, bookmarks, storage, FileProvider
engine/      Copy/move/ZIP/search/hash — Android-free and unit-tested
```

See [CONTRIBUTING.md](CONTRIBUTING.md) for package conventions.

## Roadmap

- SFTP / SMB and cloud storage backends behind the same engine interface
- Root / Shizuku privileged operations
- Plugin API for viewers and archive formats
- Additional archives (7z, tar) and checksum tools
- Dual-pane drag and drop, and richer batch tools
- Yandex Disk (OAuth PKCE, VFS browsing, Local ↔ Cloud transfers)

## License

Add a license before distributing binaries outside this repository.
