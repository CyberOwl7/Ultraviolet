# Ultraviolet
Release with `node scripts/release.js <version | beta | rc | release | patch | minor | major>` on an up-to-date main; fold the handoff notes into `docs/HANDOFF.md` and commit them to the default branch first.
Version bump: don't bump in ordinary PRs (parallel PRs would conflict on `version.properties`). Settings shows the
version with the build ID, so every build that reaches the phone can already be told apart. `scripts/release.js`
sets the version at release; until then record the change in a `changelog.d/` fragment.
Authorship: don't name the AI tool or model in the repository's files (file names, notes, comments, docs);
the README's "AI disclosure" section is the single note that AI was used. Name handoff notes and changelog
fragments after the topic, without the branch's prefix folder.
