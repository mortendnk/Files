# Test fixtures

Small sample files for viewer and parser tests. All content is self-written and generated
(`tools/fixtures/make_documents.py`, `tools/fixtures/make_media.py`); no third-party material. Released under CC0.

- `documents/` — valid files: DOCX, XLSX (two sheets, shared and inline strings), EPUB 3 (two chapters),
  CSV with a quoted comma, Markdown.
- `media/` — a drawn scene as PNG, JPEG, WebP and animated GIF; a 440 Hz tone as WAV, AAC (M4A) and
  Vorbis (OGG); a test-pattern H.264 MP4; a two-page PDF; a tiny TrueType font with box glyphs.
- `broken/` — damaged variants: a "DOCX" that is no ZIP, a truncated XLSX, EPUB, PDF and PNG, a JPEG,
  font and MP4 that are only garbage. Viewers must show a message (a truncated image may show the part
  that decodes), never crash or hang.

`app/src/androidTest/.../ViewerFixturesTest` opens every file here in the app's viewer on a device;
`feature/viewer/src/test/.../FixturesTest` runs the document parsers over them on the JVM.

Archive edge cases (zip slip, decompression bomb, too many entries, legacy name encodings) are built in
code by `ArchiveFileSystemTest`, so no malicious archive is stored in the repository.
