# Archives

**Upstream:** libarchive (JNI, `me.zhanghai.android.libarchive`) behind a java.nio SPI; whole
archive indexed in memory.

**Here:** `ArchiveFileSystem` builds its own index; libarchive is one `ArchiveBackend`
(`LibArchiveBackend`). Read-only.

## Findings in upstream (verified in the source)

| # | Finding | Change |
|---|---|---|
| 1 | `ReadArchive.DataInputStream.read(b, off, len)` wraps `b` with `ByteBuffer.wrap(b, off, len)` and then calls `clear()`, which resets position to 0 and limit to `b.length`: data is written at index 0 instead of `off`, and up to `b.length` bytes may be written. Callers passing an offset get corrupted data. | Data is read into a direct buffer limited to `len` and copied to `b[off]`. |
| 2 | Entry names are resolved against the root and normalized. This contains traversal, but `a/../../x` silently becomes `/x` and can shadow a real entry (`getOrPut` keeps whichever came first); `\\` separators from Windows-made archives stay part of the name. | Entries with `..`, drive prefixes, invalid names or more than 128 levels are left out entirely and counted (`skippedUnsafeEntries`); `/` and `\\` are both separators; a later duplicate replaces an earlier one, as extraction tools do. |
| 3 | No limit on entry count, declared size or compression ratio. | Limits below. |

## Hardening here (independent of upstream behaviour)

- Index refuses archives whose declared size exceeds 1000× the archive size (checked above 4 GiB) and more than 500 000 entries (`ArchiveBomb`).
- Reading an entry stops with `Corrupt` once it yields more than its declared size, and with `ArchiveBomb` when an entry without declared size exceeds the ratio limit.
- Passwords live only in memory for the session (`ArchiveSessionOptions`); missing and wrong passwords are reported separately.
- Name charset selectable per archive (CP437, Shift_JIS, GBK, ...).
- `SeekableSource` lets libarchive seek on any provider (7z, zip central directory) by reopening at an offset.

## Tests

`ArchiveFileSystemTest` (JVM, java.util.zip backend): nested entries, zip slip variants, lying
headers, bombs with known and unknown sizes, entry limit, CP437 names, read-only. libarchive itself
is exercised by the instrumented tests with fixtures from `core/testing/fixtures`.
