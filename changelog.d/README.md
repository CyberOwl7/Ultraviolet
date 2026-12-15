# Changelog fragments

Don't edit `CHANGELOG.md` on a branch. Write what your branch changes for users in **one file of its own** here,
named after the branch (without its prefix folder, such as `feature/`), so parallel branches never touch the same file:

```
node scripts/changelog.js new        # creates changelog.d/<branch>.md
```

Use the same headings and style as `CHANGELOG.md` (`### Added`, `### Changed`, `### Removed`, `### Fixed`,
`### Developer`). Keep adding to your own file for later commits on the same branch.

`node scripts/changelog.js` shows what the next release section will look like. When releasing, on `main`:

```
node scripts/changelog.js release    # folds [Unreleased] + all fragments into "## [<version>] – <date>"
```

That deletes the fragments; commit, then tag as usual.
