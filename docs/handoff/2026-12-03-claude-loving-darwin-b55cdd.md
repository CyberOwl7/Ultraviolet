# claude/loving-darwin-b55cdd: CI test run on PRs

Adds .github/workflows/ci.yml (./gradlew test + build-ID script tests on every PR). CLAUDE.md: no version bump in ordinary PRs; Settings already shows the build ID, and release.js sets the version at release.

## Decisions
- Part of aligning all repos with the updated global Claude rules: the full test suite runs in CI on each PR;
  versions are bumped at release/deploy, not per PR (parallel PRs conflicted on the version).
- No version bump: no shipped file changed.

## Untested
- The new workflow runs for the first time on this PR.
