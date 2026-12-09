# CLAUDE.md — working notes for AI agents and contributors

Android file manager "Files / Dateien / Filer" (`one.mortendnk.files`). Kotlin, Jetpack Compose,
Material 3. GPL-3.0, based on Material Files by Hai Zhang (reference clone lives *outside* this repo,
e.g. `../reference/MaterialFiles`, read-only).

Read first: `docs/PROGRESS.md` (current state, next steps), `docs/DECISIONS.md` (why things are as they are),
`docs/TESTING.md` (how to test), `docs/ACCEPTANCE.md` (definition of done).

## Build and test

```sh
./gradlew assembleDebug                 # debug APK -> app/build/outputs/apk/debug/
./gradlew testDebugUnitTest             # all JVM unit + contract tests
./gradlew lintDebug                     # Android lint (must have 0 errors)
./gradlew :core:filesystem:testDebugUnitTest   # provider contract tests
./gradlew connectedDebugAndroidTest     # instrumented tests (emulator/device needed)
tools/test-env/up.sh                    # Docker test servers (SMB, SFTP, FTP/FTPS, WebDAV)
FILES_TEST_SERVERS=1 ./gradlew :core:filesystem:testDebugUnitTest   # contract tests against them
```

JDK 21, Android SDK with platform `android-37.2`, Gradle via wrapper. `local.properties` holds `sdk.dir`
(never committed).

## Architecture rules

- Modules: `:app` (shell, navigation, DI), `:core:*` (no UI except `designsystem`), `:feature:*` (one screen
  family each). Features never depend on other features; cross-feature navigation goes through callbacks
  wired in `:app`.
- File system access only through `core:filesystem` (`FileSystem` interface, `FsPath`, `FileOperations`).
  Providers map every library error to `FsException`; never leak `java.nio`, smbj, sshj, commons-net or
  OkHttp types out of a provider.
- Names from untrusted sources (user input, archive entries, server listings) must go through
  `FsPath.child()` / `PathSafety.resolveContained()` — never string concatenation.
- Writes go through `FileOperations` (temp file + rename). Never leave partial files.
- UI: ViewModel + `StateFlow`, unidirectional data flow, no logic in composables. All UI strings in
  `res/values{,-de,-da}/strings.xml` — never hard-coded.
- Nothing is deleted permanently without a confirmation dialog. "Delete" = system trash + undo snackbar;
  "Delete permanently" = always confirm with count and size, error-coloured button.
- Secrets (passwords, private keys) only via `core:security` `SecretCipher` (Android Keystore). Never log
  them, never store them in DataStore or plain Room columns.
- New dependencies only if standard or well maintained; record each one in `docs/DECISIONS.md`.

## Repository hygiene (public repo)

- Commit author: `mortendnk <270963421+mortendnk@users.noreply.github.com>`.
- No secrets, private hosts, IPs, names or real personal data anywhere (code, tests, docs, screenshots).
  Test credentials are the obvious dummies `testuser` / `testpass`.
- gitleaks runs as pre-commit hook (`tools/hooks/pre-commit`, install with `tools/hooks/install.sh`) and in CI.
- One commit per finished step; keep `docs/PROGRESS.md` current.
