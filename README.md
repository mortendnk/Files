# Files

A modern, open source file manager for Android, written in Kotlin with Jetpack Compose and
Material 3 (Material You). No ads, no analytics, no tracking, no Google Play Services.

*German: „Dateien“, Danish: „Filer“.*

> **Based on [Material Files](https://github.com/zhanghai/MaterialFiles) by Hai Zhang.** The user
> interface and app architecture are rewritten from scratch; the file system layer (local, root,
> archives, SMB, SFTP, FTP, WebDAV) is ported from Material Files and reviewed, modernised and hardened.

## Features

- **Browse** local storage, SD cards and USB drives — list or grid, sorting, hidden files, tabs,
  back/forward history, breadcrumbs, search in the current folder or recursively.
- **Organise** — copy, move, rename (also batch rename), new folder/file, share, open with,
  home screen shortcuts, bookmarks. Conflicts: replace, keep both or skip, optionally for all.
- **Safe deletion** — *Delete* moves files to the Android system trash (the same one Google Files uses,
  kept for 30 days) with an undo snackbar. *Delete permanently* always asks first and shows how many
  items and how much data will be removed.
- **Background operations** with a progress notification and cancel; cancelled transfers never leave
  half-written files.
- **Network** — SMB 2/3, SFTP, FTP/FTPS and WebDAV, with saved, encrypted credentials, SSH host key
  verification and certificate pinning on first use *(in progress)*.
- **Archives** — browse and extract ZIP, 7z, TAR, GZ, XZ, ZSTD, RAR; zip-slip and archive bomb protection
  *(in progress)*.
- **Built-in viewers** for images, video, audio, PDF, text/code, tables, e-books, APKs, fonts *(in progress)*.
- **Clean up** — large files, duplicates, similar photos, unused apps, all through the trash *(in progress)*.
- Follows the system theme, Dynamic Color, optional pure black dark mode. English, German, Danish.

See [CHANGELOG.md](CHANGELOG.md) for the current state.

## Screenshots

Screenshots of all main screens in light and dark mode are in [`docs/screenshots/`](docs/screenshots/).

## Installation

Download the APK from the [latest release](https://github.com/mortendnk/files/releases/latest), check
its SHA-256 checksum against the `.sha256` file next to it and install it ("Install unknown apps" must be
allowed for your browser or file manager). Requires Android 8.0 or newer.

The app asks for "All files access" on first start — a general purpose file manager cannot work
without it. Files never leave your device unless you share them or connect to your own servers.

## Building

Requirements: JDK 21, Android SDK with platform `android-37.2`.

```sh
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # unit and contract tests
./gradlew lintDebug
```

Network provider tests against real servers: `tools/test-env/up.sh` (Docker), then
`FILES_TEST_SERVERS=1 ./gradlew :core:filesystem:testDebugUnitTest`. Details in
[docs/TESTING.md](docs/TESTING.md).

### Releasing

Releases are built by GitHub Actions when a tag `vX.Y.Z` is pushed. The workflow needs four repository
secrets — `SIGNING_KEYSTORE_BASE64`, `SIGNING_KEYSTORE_PASSWORD`, `SIGNING_KEY_ALIAS`,
`SIGNING_KEY_PASSWORD` — and refuses to publish an unsigned APK if they are missing. Locally, a release
build can be signed through an untracked `signing.properties` (`storeFile`, `storePassword`, `keyAlias`,
`keyPassword`).

## Contributing and security

See [CONTRIBUTING.md](CONTRIBUTING.md). Please report vulnerabilities privately as described in
[SECURITY.md](SECURITY.md).

## License

Copyright © 2026 mortendnk. Based on Material Files, Copyright © 2018 Hai Zhang.

This program is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License version 3](LICENSE) or (at your option) any later version. It is distributed
WITHOUT ANY WARRANTY; see the license for details. Licenses of the libraries used are listed in the app
under Settings → About → Open source licenses.
