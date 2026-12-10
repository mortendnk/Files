# Progress

Status of the phases from the task description. Updated with every step. Evidence per acceptance
criterion: `docs/ACCEPTANCE.md`.

| Phase | Status |
|---|---|
| 1 Foundation (repo, Gradle multi-module, DI, design system, navigation, CI, Dependabot, CodeQL) | done |
| 2 Test environment (SDK, emulator, Docker compose, contract test skeleton) | done — Docker servers run in the CI job `contract` (no Docker on the development machine) |
| 3 File system layer (local, archive, root, SMB, SFTP, FTP/FTPS, WebDAV, SAF) | done, audits in `docs/audit/` |
| 4 Browser | done |
| 5 Trash | done — system trash for every file type with all-files access, restore, permanent delete with confirmation |
| 6 Network UI | done — connections, host key / certificate dialogs, archive passwords |
| 7 Viewers, editor, properties, search, archive UI | done — images, media, PDF, text/editor, tables, office quick view, EPUB, APK, fonts, hex |
| 8 Clean up | done — overview, large files, duplicates, similar photos, unused apps |
| 9 Polish | partly — design pass and pure black done; Baseline Profile, measured performance with 10,000+ files and a 200 % font-scale pass open |
| 10 Release preparation | done except the signed release (needs the user's keystore, see README "Releasing") |

## Open points

- Baseline Profile and start-up measurement (phase 9).
- Accessibility: TalkBack walkthrough and 200 % font scale check.
- UI-level checks of every viewer type streamed from the Docker SMB/WebDAV servers; fixtures for images,
  audio, video, PDF and fonts under `core/testing/fixtures/` (documents are there).
- Automated device test for the clean-up scans.

## Needs the user

- Create the release keystore and add the four signing secrets (README → Releasing), then push the tag
  `v1.0.0`.
