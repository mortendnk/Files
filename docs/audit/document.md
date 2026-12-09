# Storage Access Framework

**Upstream:** DocumentsContract behind a java.nio SPI.

**Here:** `DocumentFileSystem` (tree URIs from `ACTION_OPEN_DOCUMENT_TREE`, persisted permission)
and `FilesDocumentsProvider`, which exposes saved network connections and archives to other apps.

## Findings in upstream (verified in the source)

None specific to this provider beyond the common points in [README.md](README.md).

## Hardening here (independent of upstream behaviour)

- `createDocument` may rename on conflict ("name (1)"); the created name is verified and a mismatch is undone and reported as `AlreadyExists`.
- `deleteDocument` is recursive for folders; non-empty folders are refused.
- `FilesDocumentsProvider` treats document ids as untrusted: parsed as `FsPath`, must be normalized, local and root file systems are never served.
- Remote files are served to other apps with `openProxyFileDescriptor` (reads on demand, seekable), writes stream through a pipe.

## Tests

Instrumented tests on the emulator (SAF needs a real `ContentResolver`).
