#!/usr/bin/env node
/*
  Publishes a release to GitHub (where Obtainium picks it up), in one go:

    node scripts/release.js <version | beta | rc | release | patch | minor | major> [--local] [--ask]

  On an up-to-date, clean main branch it: sets the version (scripts/version.js), folds changelog.d/ into
  CHANGELOG.md (scripts/changelog.js release), commits, tags vX.Y.Z and pushes. The tag starts the Release workflow
  (.github/workflows/release.yml), which builds the signed APK and publishes the GitHub Release; beta/rc versions
  become pre-releases.

  --local ("Publish release.cmd"): this PC runs the tests and builds the signed APK (scripts/run.ps1 test and
  build release, with your release key), then pushes and publishes the GitHub Release itself with the GitHub CLI (gh). The tag's
  message carries [local-build], so the Release workflow skips it. The release commit and tag are made before the
  build, so the APK's build ID is the release commit; if the tests or build fail, they are undone (nothing was pushed
  yet). Run it again after a failed push or upload: it finds the unfinished release (its [local-build] tag at HEAD,
  not pushed yet, or pushed while its GitHub Release lacks the APK) and finishes that one (gh release upload
  --clobber) instead of making a new tag.

  --ask (run.ps1 publish passes it): asks for the version, suggesting a patch bump of the higher of
  version.properties and the newest v* tag here or on GitHub (Enter takes it; an existing tag is refused and the
  next free version suggested). With --local it also sets up the JDK and Android SDK (run.ps1 setup) and creates
  a missing release key after a warning (run.ps1 make-key -IfMissing). Then it shows what it will do and asks to
  go ahead. Without --ask it asks nothing (the documented release step).
*/
var cp = require("child_process");
var fs = require("fs");
var os = require("os");
var path = require("path");
var version = require("./version.js");

var root = path.join(__dirname, "..");
var win = process.platform === "win32";
function git(args) { return cp.execFileSync("git", args, { cwd: root, encoding: "utf8" }).trim(); }
// True when the command exits 0 (output hidden).
function ok(cmd, args) { return cp.spawnSync(cmd, args, { cwd: root, stdio: "ignore" }).status === 0; }
function gitOk(args) { return ok("git", args); }
// The finished process (status, stdout as text), for commands whose failure the caller handles.
function capture(cmd, args) { return cp.spawnSync(cmd, args, { cwd: root, encoding: "utf8" }); }
function fail(msg) { console.error(msg); process.exit(1); }
// Runs a command with its output on the console; stops with `why` if it fails.
function run(cmd, args, why) {
  var r = cp.spawnSync(cmd, args, { cwd: root, stdio: "inherit" });
  if (r.status !== 0) fail(why || "\n" + cmd + " " + args.join(" ") + " failed, see above.");
}
// Asks on the console and returns the answer (Enter gives `def`). Read synchronously and, on Windows, by a
// PowerShell, so node never holds the console input that the build started later reads. No console: stops.
function ask(question, def) {
  process.stdout.write(question + " ");
  var line = null;
  if (win) {
    var r = cp.spawnSync("powershell", ["-NoProfile", "-Command", "$l = [Console]::In.ReadLine(); if ($null -eq $l) { exit 3 }; $l"],
      { stdio: ["inherit", "pipe", "inherit"], encoding: "utf8" });
    if (r.status === 0) line = r.stdout;
  } else {
    var buf = Buffer.alloc(1), got = "";   // a byte at a time: never reads past this answer
    while (got.indexOf("\n") < 0) {
      var n = 0;
      try { n = fs.readSync(0, buf, 0, 1, null); } catch (e) {
        if (e.code !== "EAGAIN") break;
        Atomics.wait(new Int32Array(new SharedArrayBuffer(4)), 0, 0, 50);
        continue;
      }
      if (!n) break;
      got += String.fromCharCode(buf[0]);
    }
    if (got.indexOf("\n") >= 0) line = got;
  }
  if (line === null) fail("\nNo answer could be read from the console. Run this in a console window (Publish release.cmd).");
  return line.split(/\r?\n/)[0].trim() || def;
}

var args = process.argv.slice(2);
var local = args.indexOf("--local") >= 0;
var interactive = args.indexOf("--ask") >= 0;
var arg = args.filter(function (a) { return a.indexOf("--") !== 0; })[0];
if (!arg && !interactive) fail("Usage: node scripts/release.js <version | beta | rc | release | patch | minor | major> [--local] [--ask]");
if (local) {
  if (!ok("gh", ["--version"]))
    fail("The GitHub CLI (gh) is needed for --local: winget install GitHub.cli, then gh auth login.");
  if (!ok("gh", ["auth", "status"]))
    fail("The GitHub CLI isn't signed in: run gh auth login.");
}
var branch = git(["rev-parse", "--abbrev-ref", "HEAD"]);
if (branch !== "main") {
  // As in run.ps1's Update-FromGitHub: a branch whose work is all in GitHub's main already (merged) can be left for main
  // without losing anything; anything else is left alone.
  run("git", ["fetch", "-q", "--prune", "origin"], "\nCouldn't reach GitHub (see above). Check the connection, then run this again.");
  var merged = gitOk(["merge-base", "--is-ancestor", "HEAD", "origin/main"]);
  if (!merged || git(["status", "--porcelain"])) fail("Releases are made from main. Switch to main first.");
  console.log(branch + " holds nothing that isn't in main on GitHub already; switching to main.");
  run("git", ["checkout", "-q", "main"]);
}
if (git(["status", "--porcelain"])) fail("There are uncommitted changes. Commit or stash them first.");
run("git", ["pull", "--ff-only", "origin", "main"],
  "\nCouldn't bring main up to date with GitHub (offline, or main has local commits that differ; see above). Fix that, then run this again.");

var ls = capture("git", ["ls-remote", "--tags", "--refs", "origin"]);
if (ls.status !== 0) fail("Couldn't read GitHub's tags (see above). Check the connection, then run this again.");
var remoteTags = ls.stdout.split("\n").map(function (l) { return l.replace(/^.*refs\/tags\//, "").trim(); }).filter(Boolean);
var taken = git(["tag", "--list", "v*"]).split("\n").filter(Boolean).concat(remoteTags);
function isTaken(v) { return taken.indexOf("v" + v) >= 0; }
var current = version.read();
function apkOf(v) { return path.join(root, "apk", "Ultraviolet-" + v + ".apk"); }

// --local: test and build here with scripts/run.ps1 (Windows PowerShell or pwsh; pwsh elsewhere). UV_PULLED: no
// pull (done above); -NoInstall: no USB install.
var env = Object.assign({}, process.env, { UV_PULLED: "1" });
function runPs(runArgs) {
  var ps = win && !ok("pwsh", ["-v"]) ? "powershell" : "pwsh";
  var r = cp.spawnSync(ps, ["-NoProfile"].concat(win ? ["-ExecutionPolicy", "Bypass"] : [])
    .concat(["-File", path.join(__dirname, "run.ps1")], runArgs), { cwd: root, stdio: "inherit", env: env });
  if (r.error && r.error.code === "ENOENT") fail("PowerShell 7 (pwsh) is needed for --local: https://aka.ms/install-powershell");
  return r.status === 0;
}
function build(mode) {
  return runPs({ test: ["test"], release: ["build", "release", "-NoInstall"], setup: ["setup"] }[mode]);
}
// What a build here needs, before anything changes: the JDK and SDK, and the release key.
function prepareLocal() {
  var jks = path.join(os.homedir(), ".android", "ultraviolet-release.jks");
  if (interactive && !build("setup")) fail("Setting up the JDK or Android SDK failed, see above. Nothing was changed.");
  if (!fs.existsSync(jks) && interactive) runPs(["make-key", "-IfMissing"]);
  if (!fs.existsSync(jks)) {
    fail("Release key not found at " + jks + ". Copy yours there, or create one: run Publish release (or Build " +
      "Ultraviolet, Release) and answer y, or: pwsh scripts/run.ps1 make-key. Nothing was changed.");
  }
}
function push(tag) {
  run("git", ["push", "--atomic", "origin", "main", tag],
    "\nPushing failed, see above. The release commit and tag " + tag + " are only on this PC. Run Publish release.cmd " +
    "(or this command) again to push and publish them, or drop them with: git tag -d " + tag + "  then: git reset --keep HEAD~1");
}
// Creates the GitHub Release of `tag` with the APK, or uploads the APK into it if it exists (replacing a partial one).
function publish(tag, v) {
  var apk = apkOf(v);
  // Notes: this version's CHANGELOG.md section, as the Release workflow takes it.
  var notes = [], on = false;
  fs.readFileSync(path.join(root, "CHANGELOG.md"), "utf8").split(/\r?\n/).some(function (line) {
    if (line.indexOf("## [" + v + "]") === 0) { on = true; return false; }
    if (on && line.indexOf("## ") === 0) return true;
    if (on) notes.push(line);
    return false;
  });
  var notesFile = path.join(os.tmpdir(), "ultraviolet-" + v + "-notes.md");
  fs.writeFileSync(notesFile, notes.join("\n").trim() ? notes.join("\n") + "\n" : "Ultraviolet " + v + "\n");
  var exists = ok("gh", ["release", "view", tag]);
  var ghArgs = exists ? ["release", "upload", tag, apk, "--clobber"]
    : ["release", "create", tag, apk, "--verify-tag", "--title", "Ultraviolet " + v, "--notes-file", notesFile];
  if (!exists && v.indexOf("-") >= 0) ghArgs.push("--prerelease");
  if (cp.spawnSync("gh", ghArgs, { cwd: root, stdio: "inherit" }).status !== 0) {
    fail("\n" + tag + " is pushed, but uploading to its GitHub Release failed, see above. Run Publish release.cmd (or this " +
      "command) again: it finishes " + tag + " without making a new tag. By hand:\n  gh " + ghArgs.map(function (a) {
        return /[\s"]/.test(a) ? '"' + a + '"' : a; }).join(" ") + (exists ? "" : "\n  (if the release exists by then: gh release upload " + tag + ' "' + apk + '" --clobber)'));
  }
  console.log("\nPublished " + tag + " with " + apk);
}

// An unfinished release from an earlier --local run: its [local-build] tag is at HEAD, and either not pushed yet
// (GitHub's main is behind HEAD) or pushed while its GitHub Release is missing or lacks the APK.
if (local) {
  var curTag = "v" + current;
  var tagMessage = capture("git", ["tag", "--list", "--format=%(contents)", curTag]).stdout || "";
  var resume = "";
  if (/\[local-build\]/.test(tagMessage) && git(["tag", "--points-at", "HEAD"]).split("\n").indexOf(curTag) >= 0) {
    if (remoteTags.indexOf(curTag) < 0 && gitOk(["merge-base", "--is-ancestor", "origin/main", "HEAD"])) {
      resume = "push";
      console.log(curTag + " was made on this PC but isn't on GitHub yet (an earlier run stopped before pushing).");
    } else if (remoteTags.indexOf(curTag) >= 0 && git(["rev-parse", "HEAD"]) === git(["rev-parse", "origin/main"])) {
      var assets = capture("gh", ["release", "view", curTag, "--json", "assets", "--jq", ".assets[].name"]);
      if (assets.status !== 0 || assets.stdout.split(/\r?\n/).indexOf(path.basename(apkOf(current))) < 0) {
        resume = "upload";
        console.log(curTag + " is on GitHub, but its GitHub Release is missing or has no APK (an earlier upload failed).");
      }
    }
  }
  if (resume && interactive && /^n/i.test(ask("Finish publishing " + curTag + " now? [Y/n]", "y"))) {
    if (resume === "push") fail("Stopped. To drop the unpushed release instead: git tag -d " + curTag + "  then: git reset --keep HEAD~1");
    resume = "";
  }
  if (resume) {
    if (arg && !interactive) console.log("Finishing " + curTag + " first; run this again for " + arg + ".");
    if (fs.existsSync(apkOf(current))) {
      console.log("Using the APK built earlier: " + apkOf(current));
    } else {
      prepareLocal();
      if (!build("release") || !fs.existsSync(apkOf(current))) fail("\nThe build failed, see above. Nothing was pushed or uploaded; run this again to retry.");
    }
    if (resume === "push") push(curTag);
    publish(curTag, current);
    process.exit(0);
  }
}

// The version: what was passed or typed (a version or beta / rc / release / patch / minor / major, relative to
// version.properties), or the suggestion: a patch bump of the newest of version.properties and the v* tags.
function nextFree(v) {
  while (isTaken(v)) v = version.next(v, version.parse(v).kind || "patch");
  return v;
}
function resolve(input) {
  var target;
  try {
    // "1.3.0-beta" / "1.3.0-rc" mean the first one: 1.3.0-beta.1 / 1.3.0-rc.1.
    target = version.next(current, input.replace(/^v(?=\d)/, "").replace(/^(\d+\.\d+\.\d+-(?:beta|rc))$/, "$1.1"));
    version.parse(target);
  } catch (e) {
    return { problem: e.message + ". Use a version like 1.2.0, 1.2.0-beta.1 or 1.2.0-rc.1, or beta / rc / release / patch / minor / major." };
  }
  if (version.versionCode(target) <= version.versionCode(current) && target !== current) {
    var hint = "";
    try { hint = " Next test build: beta (" + version.next(current, "beta") + ")."; } catch (e) { /* at an rc: no beta */ }
    return { problem: "Version must go up (" + current + " -> " + target + "): a lower version doesn't install over the one on the phone." + hint };
  }
  if (isTaken(target)) {
    var free = nextFree(target);
    return { problem: "Tag v" + target + " already exists; the next free version is " + free + ".", next: free };
  }
  return { target: target };
}
var newest = current;
taken.forEach(function (t) {
  try { if (version.versionCode(t.replace(/^v/, "")) > version.versionCode(newest)) newest = t.replace(/^v/, ""); } catch (e) { /* not a version tag */ }
});
var suggest = nextFree(version.next(newest, "patch"));
var target, input = arg;
for (;;) {
  if (!input) input = ask("Version to publish (now " + current + "; or a version, beta, rc, release, minor, major) [Enter = " + suggest + "]:", suggest);
  var r = resolve(input);
  if (r.target) { target = r.target; break; }
  if (!interactive) fail(r.problem);
  console.log(r.problem);
  if (r.next) suggest = r.next;
  input = "";
}
var tag = "v" + target;
var apk = apkOf(target);

if (local) prepareLocal();
if (interactive) {
  var fragments = fs.readdirSync(path.join(root, "changelog.d")).filter(function (f) { return /\.md$/.test(f) && f !== "README.md"; }).length;
  console.log("\nReady to publish Ultraviolet " + target + ":");
  console.log("  version  " + current + " -> " + target + " (versionCode " + version.versionCode(current) + " -> " +
    version.versionCode(target) + "); CHANGELOG.md gets " + fragments + " changelog fragment(s)");
  console.log("  tag      " + tag + (target.indexOf("-") >= 0 ? " (a pre-release)" : "") +
    (local ? ", marked [local-build] so GitHub Actions doesn't build it again" : "; GitHub Actions builds and publishes the APK"));
  if (local) {
    console.log("  build    the tests, then the signed release APK on this PC");
    console.log("  upload   " + apk + " to a new GitHub Release " + tag + " (notes from CHANGELOG.md)");
    console.log("  Nothing is pushed unless the tests and the build pass.");
  }
  if (/^n/i.test(ask("Go ahead? [Y/n]", "y"))) { console.log("Nothing changed."); process.exit(0); }
}

// Changelog first, so a refusal leaves nothing changed. Nothing new in it doesn't stop the release: it goes out
// without a CHANGELOG.md section (the release notes then just name the version).
var cl = capture("node", [path.join(__dirname, "changelog.js"), "release", target]);
process.stdout.write(cl.stdout || "");
if (cl.status !== 0) {
  if (!/Nothing to release/.test(cl.stderr || "")) fail((cl.stderr || "").trim() || "scripts/changelog.js release failed.");
  console.log("The changelog has nothing new since the last release; releasing without release notes.");
}
if (target !== current) version.write(target);
run("git", ["add", "-A", "version.properties", "CHANGELOG.md", "changelog.d"]);
run("git", ["commit", "-m", "Release " + target]);
run("git", ["tag", "-a", tag, "-m", "Ultraviolet " + target + (local ? "\n\n[local-build]" : "")]);
if (!local) {
  run("git", ["push", "origin", "main", tag], "\nPushing failed, see above. The release commit and tag " + tag +
    " are only here: retry with  git push origin main " + tag + "  or drop them with  git tag -d " + tag + "  then  git reset --keep HEAD~1");
  console.log("\nPushed " + tag + ". GitHub Actions now builds and publishes it (Actions tab > Release).");
  process.exit(0);
}

// --local: test and build here; on failure undo the (unpushed) release commit and tag.
if (!build("test") || !build("release") || !fs.existsSync(apk)) {
  run("git", ["tag", "-d", tag]);
  run("git", ["reset", "-q", "--keep", "HEAD~1"]);
  fail("\nTests or build failed, see above. The release commit and tag " + tag + " were undone; nothing was pushed.");
}
push(tag);
publish(tag, target);
