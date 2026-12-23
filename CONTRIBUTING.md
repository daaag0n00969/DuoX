# Contributing to DuoX

Thanks for helping build DuoX. This document describes the architecture and the pull-request conventions used by the project.

## Architecture

DuoX is a single Android application module with a strict package split:

| Package | Responsibility |
| --- | --- |
| `ui/` | Jetpack Compose screens, theme, and reusable widgets. No filesystem I/O. |
| `viewmodel/` | `StateFlow` UI state, user events, and orchestration of engine calls. |
| `domain/` | Immutable models and pure pane/tab reducers. No Android types. |
| `data/` | DataStore settings/bookmarks, storage volume lookup, permissions, FileProvider open/share. |
| `engine/` | Local file, ZIP, search, sort, hash, and conflict handling. Keep this Android-free so JVM unit tests stay fast. |

`AppContainer` is the composition root. New backends (SFTP, SMB, cloud, root/Shizuku) should implement `FileSystemProvider` and route through the VFS layer instead of reaching into Compose screens.

Pane history, tabs, sort, filter, and selection live in `domain.pane.PaneReducer`. Change that reducer and its unit tests together.

## Adding a feature

1. Put new models in `domain/`.
2. Put I/O in `engine/` or `data/`.
3. Expose state from a ViewModel.
4. Render it in `ui/`.
5. Add English and Russian strings for every user-visible label.
6. Cover engine or reducer behavior with unit tests under `app/src/test`.

## Pull requests

- Branch from `main` and open a PR against `main`. Do not push directly to `main`.
- Keep PRs focused. Prefer one feature or fix per PR.
- Run `./gradlew testDebugUnitTest lintDebug assembleDebug` before requesting review.
- Do not commit `local.properties`, release keystores, or APKs.
- `app/debug.keystore` is the shared non-secret debug signing key for consistent local/CI debug upgrades. Keep it committed. Never use it for release builds.
- User-facing strings belong in `values/strings.xml` and `values-ru/strings.xml`.
- Match existing Kotlin style: immutable UI state, coroutines for I/O, no business logic in Composables.

## Versioning

Local builds default to `0.1.0` / `1`. CI and releases inject versions with:

```bash
-PversionName=0.1.0 -PversionCode=100
```

Release tags use the `v*` pattern, for example `v0.1.0`.

## Code of collaboration

Be precise in reviews, keep public APIs documented when a package boundary is involved, and leave the tree buildable.
