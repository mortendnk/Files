# Contributing

Thanks for helping! Bug reports, translations and pull requests are welcome.

## Before you start

- For larger changes, open an issue first so we can agree on the approach.
- Read `CLAUDE.md` for the architecture rules and `docs/DECISIONS.md` for the reasoning behind them.

## Development setup

1. JDK 21 and the Android SDK (platform `android-37.2`).
2. `tools/hooks/install.sh` — installs the gitleaks pre-commit hook (needs [gitleaks](https://github.com/gitleaks/gitleaks)).
3. `./gradlew assembleDebug testDebugUnitTest lintDebug` must pass.
4. For network provider work: `tools/test-env/up.sh` starts SMB, SFTP, FTP/FTPS and WebDAV test servers
   in Docker; then run `FILES_TEST_SERVERS=1 ./gradlew :core:filesystem:testDebugUnitTest`.

## Pull requests

- One topic per pull request, with tests for new behaviour.
- All user-visible text goes into `strings.xml` in English, German and Danish.
- Never commit secrets, real server names, IP addresses or personal data — test data uses
  `testuser` / `testpass` only.
- By contributing you agree that your contribution is licensed under GPL-3.0-or-later.
