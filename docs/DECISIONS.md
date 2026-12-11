# Decisions, assumptions and deviations

Newest first within each section. Each entry: decision — reason — consequence.

## Platform and toolchain

- **minSdk 26 (Android 8.0)**, up from 23 in Material Files. Reason: `java.nio.file` is part of the
  platform from API 26, which removes the need for the `retrofile` backport and most of the JNI syscall
  layer; adaptive icons are native. Consequence: Android 6/7 devices are not supported (<1 % of active
  devices in 2026).
- **targetSdk 36, compileSdk 37 (minor 2)**. compileSdk 37.2 is required by `libarchive` 1.1.7. targetSdk
  stays at 36 like Material Files, because API 37 introduces the `ACCESS_LOCAL_NETWORK` runtime
  permission flow that is not implemented yet (see PROGRESS open points).
- **Kotlin 2.4.21** instead of 2.5.0. Reason: Hilt 2.61 (latest) cannot read Kotlin 2.5 metadata
  ("maximum supported version is 2.4.0"). Revisit when Hilt supports 2.5.
- **AGP 9.5.3, Gradle 9.9.3, JDK 21 toolchain, bytecode target 17.** AGP 9 has built-in Kotlin support, so
  no `kotlin-android` plugin is applied.
- **Shared Android config in the root `build.gradle.kts`** (`subprojects { pluginManager.withPlugin(...) }`)
  instead of convention plugins in `build-logic`. Reason: one readable place, fewer moving parts with the
  new AGP 9 DSL. Consequence: modules only declare plugins, namespace and dependencies.
- **Versioning from git tags**: `vMAJOR.MINOR.PATCH` → `versionName`, `versionCode = MAJOR*10000 +
  MINOR*100 + PATCH`. Untagged builds are `0.0.1-dev` / code 1.
- **Reproducibility**: `dependenciesInfo` disabled (F-Droid requirement), `vcsInfo` disabled for release,
  fixed dependency versions in the version catalog, no build timestamps.

## File system layer

- **New provider API instead of the java.nio SPI.** Material Files implements each provider as a
  `java.nio.file.spi.FileSystemProvider` on top of `retrofile`, with Parcelable paths, custom byte strings and
  watch services (~25 000 lines). The rewrite keeps the providers' functionality and protocol knowledge but
  puts them behind a small Kotlin interface (`core:filesystem` `FileSystem`: suspend functions, `FsPath`,
  `FsException`). Reason: the SPI forces blocking calls, leaks provider types, makes cancellation and
  resource cleanup hard to guarantee, and duplicates tree logic (copy/move/delete) per provider. Now tree
  operations, conflict handling, progress, cancellation and atomic writes live once in `FileOperations` and
  are covered by one contract test suite that every provider must pass.
- **`FsPath` is a plain string path + file system id**, not `java.nio.file.Path`. Works for SMB (no POSIX
  root), serializes losslessly into navigation routes and the database.
- **Atomic writes for every provider**: content is written to `.files-partial-<random>-<name>` in the target
  folder and renamed afterwards; on error or cancellation the temp file is deleted in a `NonCancellable`
  block. Stronger than "atomic only when overwriting" from the task: a cancelled copy never leaves a file
  under the final name.
- **Local provider uses platform java.nio.file**, no JNI. `Files.copy` is not used for copying because it is
  neither cancellable nor reports progress; bytes are streamed in 256 KiB chunks.
- **MediaStore is updated after local writes** through a `LocalChangeListener` (MediaScannerConnection) that
  the provider calls after closing a written file, deleting or renaming.
- **Local contract tests need a POSIX host.** They run in CI (Linux) and as instrumented tests; on a Windows
  dev machine they are skipped. An `InMemoryFileSystem` passes the same contract and backs unit tests of the
  upper layers.

## Storage, trash and deletion

- **All-files access (`MANAGE_EXTERNAL_STORAGE`)** is requested at first start with an explanation screen. A
  general purpose file manager cannot work with scoped storage alone. Distribution is sideload/F-Droid,
  where this permission is allowed.
- **System trash only on API 30+.** On API 26–29 there is no system trash; only "Delete permanently" (with
  confirmation) is offered there.
- **Trashed files stay physically in their folder** (MediaStore renames them to `.trashed-<expiry>-<name>`).
  Therefore a trashed folder is only removed when it is really empty; a folder that still holds trashed
  files is kept, because deleting it would destroy the trashed files. Before restoring, missing original
  folders are recreated so MediaStore can move files back.
- **FileProvider with `root-path`** for sharing local files: a file manager shares arbitrary user-picked
  files. Every URI still needs an explicit per-intent grant; the provider is not exported.

## Dependencies (why each one is here)

| Dependency | Why |
|---|---|
| AndroidX Core, Activity, Lifecycle, Navigation Compose | Platform standard for Compose apps, typed routes via kotlinx.serialization |
| Compose BOM, Material 3, Material 3 Adaptive, material-icons-extended | UI toolkit required by the task; adaptive layouts for tablets/foldables |
| Hilt (+ androidx.hilt navigation) | Dependency injection required by the task |
| Room | Bookmarks, connections, known host keys/certificates, photo hash cache |
| DataStore Preferences | Settings (task requirement) |
| kotlinx.coroutines, kotlinx.serialization | Async model; typed navigation routes and JSON options |
| Coil 3 (+ gif, svg, video) | Image loading and thumbnails with disk cache; well maintained |
| desugar_jdk_libs | java.time and newer JDK APIs on API 26 |
| smbj | SMB2/3 client (as in Material Files), pure Java |
| sshj + BouncyCastle (jdk18on) | SFTP with modern algorithms (ed25519, rsa-sha2) |
| commons-net | FTP/FTPS client |
| OkHttp | HTTP for WebDAV |
| libsu (JitPack, restricted to its group) | Root shell, as in Material Files; only used when root is enabled |
| libarchive (Hai Zhang's Android binding) | Archive formats incl. 7z, RAR (read), ZSTD, XZ |
| JUnit 4, Truth, Turbine, Robolectric, kotlinx-coroutines-test | Testing |
| Apache MINA SSHD, Apache FtpServer, OkHttp MockWebServer (test only) | Embedded servers so provider contract tests also run without Docker |

Removed compared to Material Files: Firebase Analytics/Crashlytics (`NONFREE`), `ftpserver-core` and
`mina-core` (FTP server feature dropped), `retrofile` (minSdk 26), PhotoView, subsampling-scale-image-view,
advrecyclerview, speed-dial, preferencex, LicensesDialog, insetter and other View-system libraries (UI is
Compose now). Guava is back only as a transitive dependency of smbj-rpc (Android flavour).

Additions during provider work:

| Dependency / decision | Why |
|---|---|
| smbj-rpc 0.12.13 + guava-android | Listing SMB shares needs SRVSVC over DCE/RPC; only maintained Java implementation |
| commons-lang3 3.22.0 (forced) | smbj-rpc asks for 3.4 from 2015 (CVE-2025-48924) |
| libsu `nio` + `service` | Root file access as java.io over Binder from a RootService: no shell commands built from paths |
| No dav4jvm | Upstream used an unreleased commit; the WebDAV subset (PROPFIND/GET/PUT/MKCOL/DELETE/MOVE/COPY) is small, implemented on OkHttp with XXE-safe parsing and fully contract-tested |
| `kotlin.jvm` plugin removed from root build | Unused; CodeQL could not resolve the version alongside AGP's built-in Kotlin |
| Shizuku: not in 1.0 | Needs a separate app and per-boot ADB pairing, small gain on Android 14+; `RootBackend` allows adding it later (see `docs/audit/root.md`) |
| Archive passwords only in memory | Never persisted; asked again after process death |
| SAF: refuse provider auto-renames | `createDocument` may pick "name (1)"; we verify and undo instead of writing elsewhere |
| Own DocumentsProvider exposes only saved connections | Local/root are never served to other apps through it; document ids validated as normalized `FsPath` |
| Kotlin stays on 2.4.x | Hilt 2.61 fails with Kotlin 2.5 metadata ("maximum supported version is 2.4.0"). Dependabot ignores Kotlin ≥ 2.5 until Hilt supports it. |
| Cleanup only through MediaStore | Scans read MediaStore (covers all shared storage, fast, no file walk). Trash/delete requests need media-collection URIs (Images/Video/Audio), not Files URIs, or MediaProvider refuses them. Android/data and Android/obb are excluded. |
| Similar photos: dHash on the system thumbnail | 64-bit difference hash from MediaStore's 96 px thumbnail, cached in Room by MediaStore ID + DATE_MODIFIED; single-linkage clustering with union-find, default distance ≤ 8. No ML library. |
| WebDAV follows exactly one redirect | Apache answers folder URLs without trailing slash with 301 to the same URL plus "/". Only that redirect is followed; any other redirect is an error (no silent host changes with credentials). |
| Incremental KSP off | KSP 2 incremental snapshots break regularly on Windows; full KSP runs cost a few seconds. |
| Office documents: own text/table quick view | No well-maintained open-source renderer for DOCX/XLSX/PPTX/ODF on Android (Apache POI is huge and needs desugaring workarounds, LibreOffice ports are not embeddable). The quick view extracts text and sheet cells with SAX (DOCTYPE forbidden, no external entities, ZIP entries and totals capped); "Open with" stays prominent. Legacy DOC/XLS/PPT open externally. |
| EPUB: plain reading view | Chapters from the OPF spine reduced to paragraphs; no WebView, no scripts, no remote content. Paths inside the container are normalised and cannot leave it. |
| APK info from the archive only | `getPackageArchiveInfo` on the file (non-local files are copied to the cache first, then deleted); installing goes through the system installer. APKS/XAPK bundles open like archives. |
| Trash: direct MediaStore update with all-files access | `createTrashRequest` only accepts images, video and audio ("All requested items must be Media items"), so documents, archives etc. could not be trashed. With MANAGE_EXTERNAL_STORAGE the app sets `IS_TRASHED` itself (no dialog, any file type, same 30-day system trash); without it only media go through the request and the rest is offered for permanent deletion with confirmation. Pending rows (files the app just wrote) are scanned first, otherwise MediaProvider only renames them to `.pending-…`. Newer Android keeps trashed files under `.trash-storage/`; the original folder is derived from that. Found by the instrumented `TrashRoundTripTest`. |
| FTP: `LIST -a` when the server has no MLST | vsftpd and ProFTPD omit dot files from a plain LIST, so the provider could not see its own `.files-partial-…` temp files (copy, atomic write and rename failed). Servers that reject the option fall back to plain LIST. Found by the vsftpd contract tests. |
| Cleartext HTTP permitted (network security config) | Android blocks http for targetSdk 28+, which made "WebDAV (http)" fail as "connection lost" on every device. The user chooses http explicitly per connection, the editor warns, Basic auth over http needs its own opt-in. Found by `RemoteViewerTest`. |
| XML parser options optional on Android | Android's `DocumentBuilderFactory` throws for `setXIncludeAware`/`setExpandEntityReferences`, which broke every WebDAV listing on devices. DTDs stay forbidden and Android never resolves external entities. Found by `RemoteViewerTest`. |
| Local streams map I/O errors; FileOperations never lets a raw IOException through | ENOSPC during a write escaped as `IOException` and aborted a whole copy instead of reporting "no space". Found by `DeviceStorageFullTest`. |
| Damaged images may show partially | Android's decoders render what they can of a truncated PNG/JPEG, as browsers do; a file that does not decode at all shows "could not be displayed". Media players, PDF, fonts and documents always show a message for damaged files. |
| Baseline Profile without the Gradle plugin | `:baselineprofile` (`com.android.test`) against a release-like `benchmark` build type (not minified, profileable, debug-signed, never shipped) writes `app/src/main/baseline-prof.txt`, which AGP picks up natively and R8 rewrites for release. Avoids depending on the plugin's support for new AGP versions. Regenerate with `tools/baseline-profile.sh`. |
| BouncyCastle installed lazily | Installing the provider in `Application.onCreate` put ~1,300 BouncyCastle methods on every cold start; SFTP and SMB install it when they are created. |
| Large folders | Sorting precomputes natural-order collation keys once per entry and runs on `Dispatchers.Default`. Listing 10,000 files in shared storage is dominated by Android's FUSE layer (~0.16 ms per stat on the emulator); statting in parallel was measured slower and is not used. |
| WebDAV uploads cancel their pipe when the request ends | The body streams through an okio `Pipe`; once a request failed nobody read it, and a writer blocked on the full pipe waited forever (copy never ended). Found by `RcloneWebDavServerGoneTest`; regression test `uploadFailsWhenTheConnectionDropsMidBody` (a TCP proxy cuts the connection). |
| FTP downloads verify their end | FTP signals the end of a download only by closing the data connection, which a dying server does too. At the end of the stream the received byte count must match the size and the server must confirm with 226; otherwise the read fails (`FtpShortDownloadTest`). Before, a server that died mid-download produced a silently truncated file. Found by `VsftpdServerGoneTest`. |
