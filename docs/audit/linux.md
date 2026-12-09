# Local storage ("linux" upstream)

**Upstream:** a JNI layer exposing raw syscalls (`provider/linux/syscall`) under a backport of
`java.nio.file` (retrofile), needed because Material Files supported API 21.

**Here:** `LocalFileSystem` uses the platform's `java.nio.file`, available on all supported
versions (minSdk 26). No native code of our own.

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | Large native surface (raw syscalls, struct marshalling, java.nio backport) needed only for API < 26. | Removed. Platform java.nio covers stat, symlinks, POSIX permissions and atomic move on minSdk 26. |

## Hardening here (independent of upstream behaviour)

- Copies stream in chunks through `FileOperations`, check cancellation per chunk, write to a temp file and rename.
- Every changed path below `/storage/` is passed to `MediaScannerConnection`.
- `PathSafety` rejects `/`, NUL, `.`/`..` and names over 255 bytes before any system call.

## Tests

`LocalFileSystemContractTest` (POSIX hosts; skipped on Windows), instrumented tests on the
emulator for MediaStore scanning.
