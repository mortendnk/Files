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
  verification and certificate pinning on first use.
- **Archives** — browse and extract ZIP, 7z, TAR, GZ, XZ, ZSTD, RAR; zip-slip and archive bomb protection.
- **Built-in viewers** for images, video, audio, PDF, text/code (with editor), CSV/TSV tables, a quick view for
  office documents (DOCX, XLSX, PPTX, ODT, ODS, ODP), EPUB books, APK details, fonts, and a hex view for the rest —
  also for files on servers and inside archives. Damaged files show a message instead of crashing.
- **Clean up** — large files, exact duplicates, similar photos, unused apps; you review everything, deletion goes
  through the trash.
- Follows the system theme, Dynamic Color, optional pure black dark mode. English, German, Danish.

See [CHANGELOG.md](CHANGELOG.md) for the current state.

## Screenshots

| Browser | Viewer | Clean up | Network | Trash |
|---|---|---|---|---|
| ![Browser](docs/screenshots/light/01-browser.png) | ![Viewer](docs/screenshots/light/04-viewer.png) | ![Clean up](docs/screenshots/light/08-cleanup.png) | ![Network](docs/screenshots/light/09-connections.png) | ![Trash](docs/screenshots/light/11-trash.png) |
| ![Browser, dark](docs/screenshots/dark/01-browser.png) | ![Viewer, dark](docs/screenshots/dark/04-viewer.png) | ![Clean up, pure black](docs/screenshots/black/08-cleanup.png) | ![Network, dark](docs/screenshots/dark/09-connections.png) | ![Trash, pure black](docs/screenshots/black/11-trash.png) |

All main screens in light, dark and pure black: [`docs/screenshots/`](docs/screenshots/). Sample content only.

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

First release, step by step (the keystore never goes into the repository):

```sh
keytool -genkeypair -v -keystore files-release.jks -alias files -keyalg RSA -keysize 4096 -validity 10000
base64 -w0 files-release.jks > files-release.jks.b64      # macOS: base64 -i files-release.jks
gh secret set SIGNING_KEYSTORE_BASE64 < files-release.jks.b64
gh secret set SIGNING_KEYSTORE_PASSWORD                    # prompts, nothing ends up in the shell history
gh secret set SIGNING_KEY_ALIAS --body files
gh secret set SIGNING_KEY_PASSWORD
rm files-release.jks.b64                                   # keep files-release.jks in a safe place + backup
git tag -a v1.0.0 -m "Files 1.0.0" && git push origin v1.0.0
```

The workflow builds the signed APK, attaches it with its SHA-256 checksum to the GitHub release and uses
the CHANGELOG section as release notes. Losing the keystore means updates can no longer be installed over
existing installations.

## Contributing and security

See [CONTRIBUTING.md](CONTRIBUTING.md). Please report vulnerabilities privately as described in
[SECURITY.md](SECURITY.md).

## License

Copyright © 2026 mortendnk. Based on Material Files, Copyright © 2018 Hai Zhang.

This program is free software: you can redistribute it and/or modify it under the terms of the
[GNU General Public License version 3](LICENSE) or (at your option) any later version. It is distributed
WITHOUT ANY WARRANTY; see the license for details. Licenses of the libraries used are listed in the app
under Settings → About → Open source licenses.
