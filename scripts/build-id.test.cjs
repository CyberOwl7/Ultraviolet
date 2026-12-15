// node --test scripts/build-id.test.cjs
"use strict";
const test = require("node:test");
const assert = require("node:assert");
const fs = require("fs");
const os = require("os");
const path = require("path");
const { execFileSync } = require("child_process");
const { buildId } = require("./build-id.cjs");

const noEnv = {};
const quiet = () => {};
function repo() {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), "uv-build-id-"));
  const git = (...a) => execFileSync("git", ["-c", "user.name=t", "-c", "user.email=t@t", "-c", "commit.gpgsign=false", ...a], { cwd: dir, stdio: "pipe" });
  git("init", "-q");
  fs.writeFileSync(path.join(dir, "a.txt"), "one\n");
  git("add", ".");
  git("commit", "-qm", "init");
  return { dir, sha: git("rev-parse", "--short", "HEAD").toString().trim() };
}

test("clean tree: the short sha", () => {
  const { dir, sha } = repo();
  assert.strictEqual(buildId(dir, noEnv, quiet), sha);
});

test("dirty suffix follows the diff and untracked files, deterministically", () => {
  const { dir, sha } = repo();
  fs.writeFileSync(path.join(dir, "a.txt"), "two\n");
  const first = buildId(dir, noEnv, quiet);
  assert.match(first, new RegExp(`^${sha}-dirty\\.[0-9a-f]{8}$`));
  assert.strictEqual(buildId(dir, noEnv, quiet), first);
  fs.writeFileSync(path.join(dir, "a.txt"), "three\n");
  const second = buildId(dir, noEnv, quiet);
  assert.notStrictEqual(second, first);
  fs.writeFileSync(path.join(dir, "new.txt"), "x\n");
  assert.notStrictEqual(buildId(dir, noEnv, quiet), second);
});

test("editing an untracked file changes the ID", () => {
  const { dir } = repo();
  fs.writeFileSync(path.join(dir, "new.txt"), "x\n");
  const first = buildId(dir, noEnv, quiet);
  fs.writeFileSync(path.join(dir, "new.txt"), "y\n");
  assert.notStrictEqual(buildId(dir, noEnv, quiet), first);
});

test("no repository: nogit, with a warning", () => {
  const warnings = [];
  assert.strictEqual(buildId(fs.mkdtempSync(path.join(os.tmpdir(), "uv-nogit-")), noEnv, (m) => warnings.push(m)), "nogit");
  assert.strictEqual(warnings.length, 1);
});

test("ULTRAVIOLET_BUILD_ID overrides; warns when not from the runner and it differs", () => {
  const { dir, sha } = repo();
  const warnings = [];
  const warn = (m) => warnings.push(m);
  assert.strictEqual(buildId(dir, { ULTRAVIOLET_BUILD_ID: "abc1234" }, warn), "abc1234");
  assert.strictEqual(warnings.length, 1);
  assert.strictEqual(buildId(dir, { ULTRAVIOLET_BUILD_ID: sha }, warn), sha);
  assert.strictEqual(buildId(dir, { ULTRAVIOLET_BUILD_ID: "abc1234", ULTRAVIOLET_BUILD_ID_SOURCE: "runner" }, warn), "abc1234");
  assert.strictEqual(warnings.length, 1);
});
