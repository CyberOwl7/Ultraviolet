# Ultraviolet
Release with `node scripts/release.js <version | beta | rc | release | patch | minor | major>` on an up-to-date main; fold the handoff notes into `docs/HANDOFF.md` and commit them to the default branch first.
Version bump: don't bump in ordinary PRs (parallel PRs would conflict on `version.properties`). Settings shows the
version with the build ID, so every build that reaches the phone can already be told apart. `scripts/release.js`
sets the version at release; until then record the change in a `changelog.d/` fragment.
