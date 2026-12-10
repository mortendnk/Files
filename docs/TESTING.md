# Testing

## Environment check (2026-12-09, development machine)

| Item | Result | Action |
|---|---|---|
| OS | Windows 11 Pro (x86_64, 24 cores, 32 GB RAM) | — |
| `gh auth status` | GitHub CLI was missing → installed via winget (user scope); logged in as `mortendnk` (scopes repo, workflow) | — |
| Java / JDK | Temurin 21.0.13 | — |
| Android SDK | only cmdline-tools 23 → installed platform-tools, emulator, platforms 36/37/37.2, build-tools 36/37, system image `android-37.0;google_apis;x86_64` via `sdkmanager` | — |
| Docker | **not installed**; Docker Desktop needs admin rights and WSL2, WSL is not installed | Not installable without the user. Docker based contract tests run in CI (`contract` job) instead; locally the embedded servers below are used. |
| Hardware acceleration | No KVM on Windows; **WHPX is installed and usable** (`emulator -accel-check`) | Emulator runs accelerated |
| gitleaks | missing → installed via winget (8.30.1) | — |

## Test levels

| Level | Where | Command |
|---|---|---|
| JVM unit tests (paths, path safety, sorting, batch rename, trust policy, file types, hashing, grouping, conflict logic) | any host | `./gradlew testDebugUnitTest` |
| Provider contract tests — in-memory reference, local provider | JVM; local provider needs a POSIX host (CI, macOS, Linux) | `./gradlew :core:filesystem:testDebugUnitTest` |
| Provider contract tests — SFTP, FTP/FTPS, WebDAV against **embedded** servers (Apache MINA SSHD, Apache FtpServer, MockWebServer) | any host, no Docker | same command |
| Provider contract tests — SMB, SFTP, FTP/FTPS, WebDAV against **Docker** servers | CI job `contract`, or locally with Docker | `tools/test-env/up.sh && FILES_TEST_SERVERS=1 ./gradlew :core:filesystem:testDebugUnitTest` |
| Instrumented: `TrashRoundTripTest` (folder with text + image into the system trash and back), provider contract on internal and shared storage (`LocalFileSystemDeviceContractTest`, `SharedStorageDeviceContractTest`) | emulator / device | `./gradlew connectedDebugAndroidTest` |
| Compose UI flows on the real app (`CoreFlowsTest`): create folder, both delete actions in the selection bar, delete to trash + undo, restore from the trash screen, permanent delete only after confirming | emulator / device (English locale) | `./gradlew :app:connectedDebugAndroidTest` |
| Screenshots of all main screens, light / dark / pure black | emulator, scripted with `adb` (demo-mode status bar, generated sample files) | see `docs/screenshots/` |

## Test servers (Docker)

`tools/test-env/docker-compose.yml`, credentials `testuser` / `testpass` everywhere. `up.sh` creates a
throw-away self-signed certificate (`certs/`) and an SSH key pair (`keys/`), both git-ignored.

| Server | Host port | Notes |
|---|---|---|
| Samba (SMB2/3, signing negotiated; mandatory signing locks out guests) | 1445 | shares `private` (user), `public` (guest), `Ümläut Freigabe`, user home |
| OpenSSH SFTP | 2222 | password and ed25519 key auth |
| vsftpd (Debian) | 2121 (FTP + explicit FTPS), 2990 (implicit FTPS) | passive ports 30000–30019 |
| rclone WebDAV | 8080 (HTTP), 8443 (HTTPS) | Basic auth |
| Apache mod_dav | 8081 (HTTP), 8444 (HTTPS) | `/basic` (Basic), `/digest` (Digest) |

The Android emulator reaches the host as `10.0.2.2`.

## Emulator

```sh
sdkmanager "system-images;android-37.0;google_apis;x86_64"
avdmanager create avd -n files_api37 -k "system-images;android-37.0;google_apis;x86_64" -d pixel_9_pro
emulator -avd files_api37 -no-window -no-audio -no-boot-anim -gpu swiftshader_indirect
adb root   # google_apis images allow root, used for root provider tests
```

## What is not verified on real Android

Kept current in `docs/ACCEPTANCE.md`.
