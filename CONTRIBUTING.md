# Contributing to Gutur Gu

Thank you for contributing to **Gutur Gu**!

## Reporting Bugs
When opening an issue, please include:
1. Device model & Android version (Phone / Android TV / Fire TV)
2. App version (e.g., `v1.0.80-beta`)
3. Steps to reproduce the issue
4. Screenshots or relevant logcat output (if available)

## Submitting Pull Requests
1. Fork the repository and create a branch from `main`.
2. Keep changes focused and well-tested on a real device.
3. Verify compilation before opening a PR:
   ```bash
   cd homehub-app
   ./gradlew :app:compilePhoneDebugKotlin
   ```
4. Never commit signing keys, local properties, API tokens, or build artifacts.

## License
By contributing to this repository, you agree that your contributions will be licensed under the **GNU General Public License v3.0 (GPL-3.0)**.
