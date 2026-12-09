# Root

**Upstream:** libsu `RootService` hosting a copy of the JNI file system in a root process; shell
used to start it with `Shell.FLAG_MOUNT_MASTER`.

**Here:** `RootFileSystem` over libsu's `nio` module: `FilesRootService` returns
`FileSystemManager.getService()`, the app talks to it through `FileSystemManager.getRemote()`.

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | `LibSuFileServiceLauncher` sets `Shell.enableVerboseLogging = true` unconditionally, so libsu logs shell activity to logcat in release builds. | Verbose logging is never enabled. |
| 2 | The root process hosts the whole JNI syscall layer. | libsu's `nio` module (java.io over Binder) is used instead; no native code of our own runs as root. |

## Hardening here (independent of upstream behaviour)

- Root is off by default and mounted only after the user enables it in Settings and grants it in the root manager.
- No shell command is ever built from a path: every operation is a java.io call served over Binder, where a path is a plain string argument (no shell injection possible).
- Boolean java.io results are analysed (missing parent, not a directory, no permission) and mapped to `FsException`.
- `rename(2)` replaces existing targets; existence is checked first and replacing happens only when the caller asked for it. The remaining check-then-act window is only reachable by another root process.

## Shizuku (evaluated, not adopted for 1.0)

Shizuku gives ADB-level (uid 2000) access without root, which mostly helps with `Android/data` and
`Android/obb` on Android 11–13. It needs a separately installed app, an ADB/wireless-debugging
pairing per boot, and its own binder protocol. On Android 14+ shell access to `Android/data` is
restricted further, so the benefit shrinks. Decision: not in 1.0, see `docs/DECISIONS.md`; the
`RootBackend` interface would allow a Shizuku backend later without touching the provider.

## Tests

`RootFileSystemContractTest` runs the contract against the same java.io API on the JVM. Root on a
real device is a manual test (`docs/TESTING.md`), because CI has no rooted emulator.
