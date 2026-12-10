# Test fixtures

Small sample files for viewer and parser tests. All content is self-written and generated
(`tools/fixtures/make_documents.py`); no third-party material. Released under CC0.

- `documents/` — valid files: DOCX, XLSX (two sheets, shared and inline strings), EPUB 3 (two chapters),
  CSV with a quoted comma, Markdown.
- `broken/` — damaged variants: a "DOCX" that is no ZIP, a truncated XLSX, a truncated EPUB. Parsers must
  reject them with an exception, never crash or hang.

Archive edge cases (zip slip, decompression bomb, too many entries, legacy name encodings) are built in
code by `ArchiveFileSystemTest`, so no malicious archive is stored in the repository.
