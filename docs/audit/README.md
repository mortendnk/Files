# Provider audits

One report per file system provider of Material Files (reference: upstream `master`, read-only
clone outside this repository) and what this rewrite does instead. Each report lists the findings,
the fix, and the tests that pin the behaviour down.

| Provider | Upstream | Here | Report |
|---|---|---|---|
| Local storage | JNI syscalls + java.nio backport ("linux") | platform java.nio | [linux.md](linux.md) |
| Root | libsu RootService + JNI | libsu RootService + nio, no shell | [root.md](root.md) |
| Archives | libarchive via java.nio SPI | libarchive, own index and limits | [archive.md](archive.md) |
| SMB | smbj 0.11.5 + smbj-rpc | smbj 0.15 + smbj-rpc | [smb.md](smb.md) |
| SFTP | sshj | sshj, host key TOFU | [sftp.md](sftp.md) |
| FTP/FTPS | commons-net | commons-net, certificate TOFU | [ftp.md](ftp.md) |
| WebDAV | dav4jvm (pinned commit) | OkHttp, own PROPFIND | [webdav.md](webdav.md) |
| SAF | DocumentsContract via java.nio SPI | DocumentsContract | [document.md](document.md) |

Common to all providers (see `core/filesystem`):

- One `FileSystem` interface with suspend functions instead of the java.nio SPI; every library
  exception is mapped to an `FsException` subtype, so the UI shows one clear message per kind.
- Names from servers, archives and users go through `FsPath.child()` (no `/`, no `.`/`..`, no NUL,
  at most 255 UTF-8 bytes). Entries with invalid names are skipped, never followed.
- Writes go to a temporary `.files-partial-*` file and are renamed into place; cancelled or failed
  transfers leave no partial target (`FileSystemContractTest.cancelledCopyLeavesNoPartialFile`).
- Shared contract test suite (`core/testing/FileSystemContractTest`, 27 cases) runs against every
  provider: embedded servers on the JVM, real servers from `tools/test-env` in CI.
