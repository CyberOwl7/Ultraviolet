#!/usr/bin/env node
// Prints the build ID that every Ultraviolet build embeds (BuildConfig.BUILD_ID), shown next to the version:
//   <git short sha>                        clean tree
//   <git short sha>-dirty.<8 hex>          uncommitted changes: sha1 of `git diff HEAD --binary`, then for each
//                                          untracked file (sorted) "\0" + path + "\0" + its bytes
//   <git short sha>-unverified             git diff / ls-files failed, so the tree state is unknown (warns)
//   nogit                                  no git, not a repository or no commit yet (warns)
// Deterministic per source state (no timestamp). ULTRAVIOLET_BUILD_ID overrides it, so a runner computes it once;
// the runner also sets ULTRAVIOLET_BUILD_ID_SOURCE=runner. Any other override warns when it differs from git's ID.
"use strict";
const { spawnSync } = require("child_process");
const crypto = require("crypto");
const fs = require("fs");
const path = require("path");

function git(args, cwd) {
  const r = spawnSync("git", args, { cwd, maxBuffer: 1 << 30 });
  return r.status === 0 ? r.stdout : null;
}

function gitBuildId(cwd, warn) {
  const head = git(["rev-parse", "--short", "HEAD"], cwd);
  if (head === null) { warn("build-id: no git commit here; using \"nogit\""); return "nogit"; }
  const sha = head.toString("utf8").trim();
  const diff = git(["diff", "HEAD", "--binary"], cwd);
  const list = git(["ls-files", "--others", "--exclude-standard", "-z"], cwd);
  if (diff === null || list === null) { warn("build-id: git diff/ls-files failed; tree state unknown"); return `${sha}-unverified`; }
  const untracked = list.toString("utf8").split("\0").filter(Boolean).sort();
  if (diff.length === 0 && untracked.length === 0) return sha;
  const hash = crypto.createHash("sha1").update(diff);
  try {
    for (const f of untracked) hash.update("\0" + f + "\0").update(fs.readFileSync(path.join(cwd, f)));
  } catch (e) {
    warn(`build-id: could not read an untracked file (${e.message}); tree state unknown`);
    return `${sha}-unverified`;
  }
  return `${sha}-dirty.${hash.digest("hex").slice(0, 8)}`;
}

function buildId(cwd = process.cwd(), env = process.env, warn = (m) => process.stderr.write(m + "\n")) {
  const override = env.ULTRAVIOLET_BUILD_ID;
  if (!override) return gitBuildId(cwd, warn);
  if (env.ULTRAVIOLET_BUILD_ID_SOURCE !== "runner") {
    const fromGit = gitBuildId(cwd, () => {});
    if (fromGit !== override) warn(`build-id: ULTRAVIOLET_BUILD_ID=${override} differs from the source tree (${fromGit})`);
  }
  return override;
}

module.exports = { buildId };
if (require.main === module) process.stdout.write(buildId() + "\n");
