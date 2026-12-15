#!/usr/bin/env node
/*
  Show or set the Ultraviolet version (version.properties). The Android versionCode follows from it in
  app/build.gradle.kts:  MAJOR*1000000 + MINOR*10000 + PATCH*100 + BUILD,  BUILD = N for beta.N (1..49),
  50+N for rc.N (1..48), 99 for the release. It always grows, so every build installs over the previous one.

    node scripts/version.js                 show the current version and versionCode
    node scripts/version.js 1.1.0-beta.2    set an exact version
    node scripts/version.js beta            next test build   (1.1.0-beta.1 -> 1.1.0-beta.2, 1.1.0 -> 1.2.0-beta.1)
    node scripts/version.js rc              release candidate (1.1.0-beta.3 -> 1.1.0-rc.1)
    node scripts/version.js release         finish            (1.1.0-rc.1 / beta.N -> 1.1.0)
    node scripts/version.js patch|minor|major   next release of that kind
*/
var fs = require("fs");
var path = require("path");

var file = path.join(__dirname, "..", "version.properties");

function parse(version) {
    var m = /^(\d+)\.(\d+)\.(\d+)(?:-(beta|rc)\.(\d+))?$/.exec(version || "");
    if (!m) throw new Error("Version '" + version + "' is not MAJOR.MINOR.PATCH, -beta.N or -rc.N");
    var p = { major: +m[1], minor: +m[2], patch: +m[3], kind: m[4], n: m[5] ? +m[5] : 0 };
    if (p.minor > 99 || p.patch > 99) throw new Error("MINOR and PATCH must be 0..99");
    if (p.kind === "beta" && (p.n < 1 || p.n > 49)) throw new Error("beta.N must be 1..49");
    if (p.kind === "rc" && (p.n < 1 || p.n > 48)) throw new Error("rc.N must be 1..48");
    p.build = p.kind === "beta" ? p.n : p.kind === "rc" ? 50 + p.n : 99;
    return p;
}

function versionCode(version) {
    var p = parse(version);
    return p.major * 1000000 + p.minor * 10000 + p.patch * 100 + p.build;
}

function read() {
    var m = /^\s*VERSION_NAME\s*=\s*(\S+)/m.exec(fs.readFileSync(file, "utf8"));
    if (!m) throw new Error("No VERSION_NAME in version.properties");
    return m[1];
}

function write(version) {
    var text = fs.readFileSync(file, "utf8").replace(/^(\s*VERSION_NAME\s*=\s*)\S+/m, "$1" + version);
    fs.writeFileSync(file, text);
}

function next(current, arg) {
    var p = parse(current);
    var base = p.major + "." + p.minor + "." + p.patch;
    switch (arg) {
        case "beta":
            if (p.kind === "rc") throw new Error("Already at a release candidate; use rc or release");
            return p.kind === "beta" ? base + "-beta." + (p.n + 1) : p.major + "." + (p.minor + 1) + ".0-beta.1";
        case "rc":
            return p.kind === "rc" ? base + "-rc." + (p.n + 1) : p.kind === "beta" ? base + "-rc.1" : p.major + "." + (p.minor + 1) + ".0-rc.1";
        case "release":
            if (!p.kind) throw new Error(current + " is already a release");
            return base;
        case "patch": return p.major + "." + p.minor + "." + (p.kind ? p.patch : p.patch + 1);
        case "minor": return p.major + "." + (p.kind && p.patch === 0 ? p.minor : p.minor + 1) + ".0";
        case "major": return (p.kind && p.minor === 0 && p.patch === 0 ? p.major : p.major + 1) + ".0.0";
        default: return arg;
    }
}

module.exports = { parse: parse, versionCode: versionCode, read: read, write: write, next: next };

if (require.main === module) {
    try {
        var current = read();
        var arg = process.argv[2];
        if (!arg) {
            console.log(current + "  (versionCode " + versionCode(current) + ")");
            process.exit(0);
        }
        var target = next(current, arg);
        var before = versionCode(current), after = versionCode(target);
        if (after <= before) throw new Error("versionCode would go from " + before + " to " + after + ": Android won't install that as an update.");
        write(target);
        console.log(current + " -> " + target + "  (versionCode " + before + " -> " + after + ")");
    } catch (e) {
        console.error(e.message);
        process.exit(1);
    }
}
