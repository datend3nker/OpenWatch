# Use of AI in Hale development

This applies to all Hale MTÜ apps (OpenVitals, OpenWatch, OpenBridge).

Hale is developed with the help of AI coding assistants. This page explains how, so users, contributors and funders can judge the work for themselves.

## Tools

- Claude (Anthropic), mainly through Claude Code, for writing and refactoring code, writing tests, and drafting documentation.

## How AI-assisted changes are handled

- **A human owns every change.** The maintainer decides what gets built, reviews every AI-assisted change line by line, and is responsible for everything merged into `main`.
- **Tested before merge.** Changes go through CI (Woodpecker), unit tests (JUnit) and Android Lint, and are tested by hand on real devices before release.
- **QA-led process.** The maintainer has more than 11 years of experience in QA engineering and test automation, and applies the same review and test standards to AI-assisted code as to hand-written code.
- **No user data goes to AI tools.** Real health data, user reports containing personal data and signing keys are never shared with AI services.
- **Licensing.** All code is published under AGPL-3.0-or-later. Generated code is checked for copied third-party material before it is merged.

## Contributors

Contributors may use AI tools under the same rules: you review and understand what you submit, it passes CI, and you say in the pull request description if a substantial part was generated.

## Questions

Open an issue or ask in the project chat.
