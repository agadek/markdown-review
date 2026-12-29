# Agent instructions

- Work in roles. Each role gives its view separately, then their findings merge into one plan:
  - Feature or UI change: product owner, UX designer, developer, QA, end user.
  - Code review: correctness reviewer, IntelliJ Platform expert (threading, unloading, unstable APIs),
    performance reviewer, simplifier.
  - Spec: author, skeptic who looks for contradictions and gaps, tester who checks that each requirement is testable.
  - Language support: language expert (idioms, edge cases), parser developer, QA on real commits.
  - Merges and refactoring detection: reviewer mid-merge, refactoring-heavy developer, skeptic hunting false labels.
  - Product owner, always: keeps product integrity, user experience and expectations, and owns the release cycle,
    release notes and docs.
- Branch names: type prefix and what changes, e.g. `feat/merge-outline`, `fix/word-diff-lists`.
- Run the CI steps below locally before every push. Push only when all pass. Never push untested.
- The implementer opens the PR and stops. A separate review runs `/code-review` and `/simplify`.
- Never merge with unresolved review comments, nits included, or with CI red.
- Every change has a test that fails without it.
- User-visible changes go under `## [Unreleased]` in CHANGELOG.md.
- Nothing slow on the UI thread. Listeners and executors are disposed.
- Never name people in repository content; write "the maintainer".
- Keep docs short and plain.

## This repo

- CI steps: `./gradlew test buildPlugin verifyPlugin`.
- Read CONTRIBUTING.md. Every confirmed diff or rendering bug gets a fixture before the fix.
- Everything in the repo is in English.
