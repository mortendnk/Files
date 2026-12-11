# Changelog

All notable changes to this project are documented here. The format follows
[Keep a Changelog](https://keepachangelog.com/en/1.1.0/) and the project uses
[Semantic Versioning](https://semver.org/).

## [Unreleased]

## [1.0.0] - 2026-12-11

First release.

### Added
- Kotlin/Jetpack Compose/Material 3 rewrite based on Material Files by Hai Zhang.
- File browser: list and grid with thumbnails, sorting, hidden files, tabs, back/forward history,
  breadcrumbs, search (also recursive), copy/move with conflict handling (replace, keep both, skip,
  for all), rename and batch rename, new file/folder, share, open with, bookmarks, home screen shortcuts.
- Background operations with progress notification and cancel; no half-written files.
- "Delete" moves files and folders to the Android system trash with undo (any file type with all-files
  access); "Delete permanently" always asks and names count and size. Trash screen with restore.
- Network connections: SMB 2/3, SFTP (password or key), FTP/FTPS, WebDAV (HTTP/HTTPS); credentials
  encrypted with the Android Keystore; SSH host keys and certificates checked and pinned on first use.
- Archives: browse and extract ZIP, 7z, TAR, GZ, XZ, ZSTD, RAR; zip-slip and archive bomb protection.
- Root browsing (optional), storage access framework folders, DocumentsProvider for other apps.
- Viewers: images, video, audio, PDF, text/code with editor, CSV/TSV, office quick view, EPUB, APK details,
  fonts, hex; streaming from servers and archives.
- Properties with checksums and permissions.
- Clean up: large files, exact duplicates, similar photos (dHash), unused apps; overview with savings,
  cancellable scans.
- Light, dark, pure black, Dynamic Color; English, German, Danish. Checked with the Accessibility Test
  Framework at normal and 200 % font size.
- Baseline Profile for a faster start; large folders (10,000+ files) sorted off the main thread.


[Unreleased]: https://github.com/mortendnk/Files/compare/v1.0.0...HEAD
[1.0.0]: https://github.com/mortendnk/Files/releases/tag/v1.0.0
