# Session handoff notes

`docs/HANDOFF.md` is the lasting overview (architecture, conventions, testing). What a single branch did, what it
left open and what the next session should know goes into **one file of its own** here, so branches that run at the
same time don't conflict over `HANDOFF.md`:

```
docs/handoff/<YYYY-MM-DD>-<branch>.md     e.g. docs/handoff/2026-11-23-some-branch.md
```

(Leave out the branch's prefix folder, such as `feature/`, and replace any other `/` with `-`.) Start it with a one-line summary, then whatever the next session needs:
what changed and where, decisions and why, what is untested, open items.

**Reading:** a new session reads `docs/HANDOFF.md`, then the notes here, newest first.

**Editing `HANDOFF.md` on a branch:** only to correct something your change made wrong (keep it to those lines).
New architecture notes go in your note first.

**Tidying up:** now and then (e.g. when releasing), on its own branch with no other work running on `HANDOFF.md`:
fold what is still true from the notes into `HANDOFF.md` and delete those notes.
