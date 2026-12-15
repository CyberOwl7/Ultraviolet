#!/usr/bin/env node
/*
  Changelog fragments: every branch writes its own file in changelog.d/ instead of editing CHANGELOG.md, so
  branches that run at the same time never conflict over the changelog. The fragments are folded into
  CHANGELOG.md once, on main, when a version is released.

    node scripts/changelog.js new              create changelog.d/<current-branch>.md (if missing) and print its path
    node scripts/changelog.js                  show what the next release section would contain
    node scripts/changelog.js release [x.y.z]  fold [Unreleased] and all fragments into "## [x.y.z] – <today>"
                                               (version defaults to the one in version.properties),
                                               then delete the fragments. Run on main, commit, then tag.

  A fragment uses the same headings as CHANGELOG.md:

    ### Added
    - **Something new.** What the user sees.

    ### Fixed
    - Something that was broken.

  No dependencies; copy this file into any repository that has a CHANGELOG.md with a "## [Unreleased]" heading.
*/

var fs = require("fs");
var path = require("path");
var cp = require("child_process");

var root = path.join(__dirname, "..");
var dir = path.join(root, "changelog.d");
var changelog = path.join(root, "CHANGELOG.md");
var ORDER = ["Added", "Changed", "Deprecated", "Removed", "Fixed", "Security", "Developer"];
var TEMPLATE = "### Added\n- \n\n### Changed\n- \n\n### Fixed\n- \n";

function fragments() {
    if (!fs.existsSync(dir)) return [];
    return fs.readdirSync(dir)
        .filter(function (f) { return /\.md$/.test(f) && f.toLowerCase() !== "readme.md"; })
        .sort()
        .map(function (f) { return path.join(dir, f); });
}

// Split markdown into { intro, sections: [[heading, body]] } at "### " headings.
function parse(text) {
    var out = { intro: [], sections: [] };
    var current = null;
    text.replace(/\r\n/g, "\n").split("\n").forEach(function (line) {
        var m = /^###\s+(.+?)\s*$/.exec(line);
        if (m) {
            current = [m[1], []];
            out.sections.push(current);
        } else (current ? current[1] : out.intro).push(line);
    });
    return out;
}

function trimLines(lines) {
    var a = 0, b = lines.length;
    while (a < b && !lines[a].trim()) a++;
    while (b > a && !lines[b - 1].trim()) b--;
    return lines.slice(a, b);
}

// Bodies that only hold the template's empty bullets count as empty.
function isEmpty(lines) {
    return lines.every(function (l) { return !l.trim() || /^\s*[-*]\s*$/.test(l); });
}

// Merge several parsed texts into one body, grouped by heading in ORDER (unknown headings after, in first-seen order).
function merge(parsedList) {
    var intro = [];
    var groups = {};
    var seen = [];
    parsedList.forEach(function (p) {
        var i = trimLines(p.intro);
        if (i.length && !isEmpty(i)) intro.push(i.join("\n"));
        p.sections.forEach(function (s) {
            var body = trimLines(s[1]);
            if (isEmpty(body)) return;
            if (!groups[s[0]]) { groups[s[0]] = []; seen.push(s[0]); }
            groups[s[0]].push(body.join("\n"));
        });
    });
    var names = ORDER.filter(function (n) { return groups[n]; })
        .concat(seen.filter(function (n) { return ORDER.indexOf(n) < 0; }));
    var parts = intro.slice();
    names.forEach(function (n) { parts.push("### " + n + "\n" + groups[n].join("\n")); });
    return parts.join("\n\n");
}

// Locate the "## [Unreleased]" section: returns { before, body, after } as strings.
function splitChangelog(text) {
    var m = /^## \[Unreleased\][^\n]*\n/m.exec(text);
    if (!m) throw new Error("CHANGELOG.md has no \"## [Unreleased]\" heading");
    var start = m.index + m[0].length;
    var next = /^## /m.exec(text.slice(start));
    var end = next ? start + next.index : text.length;
    return { before: text.slice(0, start), body: text.slice(start, end), after: text.slice(end) };
}

function branchName() {
    var b = cp.execSync("git rev-parse --abbrev-ref HEAD", { cwd: root, encoding: "utf8" }).trim();
    if (!b || b === "HEAD") throw new Error("Not on a branch");
    return b.replace(/^[^/]+\//, "").replace(/[^A-Za-z0-9._-]+/g, "-");
}

function pending() {
    var files = fragments();
    var parts = splitChangelog(fs.readFileSync(changelog, "utf8"));
    var parsed = [parse(parts.body)].concat(files.map(function (f) { return parse(fs.readFileSync(f, "utf8")); }));
    return { files: files, parts: parts, body: merge(parsed) };
}

var cmd = process.argv[2];

if (cmd === "new") {
    var file = path.join(dir, branchName() + ".md");
    if (!fs.existsSync(dir)) fs.mkdirSync(dir);
    if (!fs.existsSync(file)) fs.writeFileSync(file, TEMPLATE);
    console.log(path.relative(root, file));
} else if (cmd === "release") {
    var version = process.argv[3] || require("./version.js").read();
    var p = pending();
    if (!p.body.trim()) {
        console.error("Nothing to release: [Unreleased] and changelog.d/ are empty.");
        process.exit(1);
    }
    if (new RegExp("^## \\[" + version.replace(/[.*+?^${}()|[\]\\]/g, "\\$&") + "\\]", "m").test(p.parts.after)) {
        console.error("CHANGELOG.md already has a section for " + version + ".");
        process.exit(1);
    }
    var today = new Date().toISOString().slice(0, 10);
    var text = p.parts.before + "\n## [" + version + "] – " + today + "\n\n" + p.body + "\n\n" + p.parts.after;
    fs.writeFileSync(changelog, text);
    p.files.forEach(function (f) { fs.unlinkSync(f); });
    console.log("CHANGELOG.md: [" + version + "] – " + today + " from [Unreleased] and " + p.files.length + " fragment(s).");
} else if (!cmd) {
    var q = pending();
    console.log(q.body.trim() ? q.body : "(nothing unreleased)");
    console.error("\n" + q.files.length + " fragment(s) in changelog.d/");
} else {
    console.error("Usage: node scripts/changelog.js [new | release [version]]");
    process.exit(1);
}
