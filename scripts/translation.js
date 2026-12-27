#!/usr/bin/env node
// What "Translate" in chat needs, put into app/src/main/assets/translate (docs/translation.md):
//   node scripts/translation.js engine   the translation engine and the language detector, from npm (versions below)
//   node scripts/translation.js models   the list of language files Mozilla offers now (models.json)
const { execFileSync } = require('node:child_process');
const fs = require('node:fs');
const os = require('node:os');
const path = require('node:path');

const ASSETS = path.join(__dirname, '..', 'app', 'src', 'main', 'assets', 'translate');
const ENGINE = '@browsermt/bergamot-translator@0.4.9';
const DETECTOR = 'eld@2.1.1';
const LIST = 'https://storage.googleapis.com/moz-fx-translations-data--303e-prod-translations-data/db/models.json';

/** The npm package [spec], unpacked in a folder of its own. */
function unpack(spec) {
  const dir = fs.mkdtempSync(path.join(os.tmpdir(), 'translation-'));
  const npm = process.platform === 'win32' ? 'npm.cmd' : 'npm';
  const tgz = execFileSync(npm, ['pack', '--silent', spec], { cwd: dir, encoding: 'utf8', shell: process.platform === 'win32' }).trim().split('\n').pop();
  execFileSync('tar', ['xzf', tgz], { cwd: dir });
  return path.join(dir, 'package');
}

function engine() {
  const bergamot = unpack(ENGINE);
  for (const [from, to] of [['bergamot-translator-worker.js', 'engine.js'], ['bergamot-translator-worker.wasm', 'engine.wasm']]) {
    fs.writeFileSync(path.join(ASSETS, to), fs.readFileSync(path.join(bergamot, 'worker', from)));
  }
  // The detector's modules as one plain script: `eld`, with its smallest list of languages.
  const detector = unpack(DETECTOR);
  const eld = path.join(detector, 'src');
  fs.writeFileSync(path.join(ASSETS, 'LICENSES.txt'), [
    `engine.js, engine.wasm: ${ENGINE}, unchanged; Mozilla Public License 2.0 (https://mozilla.org/MPL/2.0/).`,
    'Source: https://github.com/browsermt/bergamot-translator (v0.4.5+4917c11).',
    'The language files the app downloads: https://github.com/mozilla/translations, Mozilla Public License 2.0.',
    `eld.js: ${DETECTOR} (https://github.com/nitotm/efficient-language-detector-js), put into one file:`,
    '', fs.readFileSync(path.join(detector, 'LICENSE'), 'utf8'),
  ].join('\n'));
  const parts = [
    'languageData.js', 'regexPatterns.js', 'dictionary.js', 'isoLanguages.js', 'avgScore.js', 'LanguageResult.js',
    'saveLanguageSubset.dev.js', 'languageDetector.js', 'ngrams/extrasmall.js',
  ].map((f) => fs.readFileSync(path.join(eld, f), 'utf8')
    .replace(/^import .*$/gm, '')
    .replace(/^export (default .*|\{.*\};?)$/gm, '')
    .replace(/^export /gm, ''));
  fs.writeFileSync(path.join(ASSETS, 'eld.js'),
    `// ${DETECTOR}, put into one file by scripts/translation.js.\nconst eld = (() => {\n${parts.join('\n')}\nconst { instance, loadData } = createEld();\nloadData(ngramsData);\nreturn instance;\n})();\n`);
}

async function models() {
  const list = await (await fetch(LIST)).json();
  const out = {};
  const wanted = Object.entries(list.models).map(([pair, all]) => [pair, all.find((m) => ['Release', 'Release Android'].includes(m.releaseStatus))]);
  await Promise.all(wanted.filter(([, m]) => m).map(async ([pair, m]) => {
    const names = ['model', 'lexicalShortlist', 'vocab', 'srcVocab', 'trgVocab'].filter((n) => m.files[n]);
    out[pair] = await Promise.all(names.map(async (name) => {
      const file = m.files[name].path;
      const head = await fetch(`${list.baseUrl}/${file}`, { method: 'HEAD', headers: { 'Accept-Encoding': 'gzip' } });
      const md5 = /md5=([^,\s]+)/.exec(head.headers.get('x-goog-hash') ?? '')?.[1];
      const size = Number(head.headers.get('x-goog-stored-content-length'));
      if (!head.ok || !md5 || !size) throw new Error(`${file}: ${head.status}, no hash or size`);
      return { name, path: file, md5: Buffer.from(md5, 'base64').toString('hex'), size };
    }));
  }));
  const lines = Object.keys(out).sort().map((pair) => `  ${JSON.stringify(pair)}: ${JSON.stringify(out[pair])}`);
  fs.writeFileSync(path.join(ASSETS, 'models.json'), `{"baseUrl": ${JSON.stringify(list.baseUrl)}, "pairs": {\n${lines.join(',\n')}\n}}\n`);
  console.log(`${lines.length} language files listed`);
}

const jobs = { engine, models };
const job = jobs[process.argv[2]];
if (!job) {
  console.error('node scripts/translation.js engine | models');
  process.exit(2);
}
Promise.resolve(job()).catch((e) => { console.error(e.message); process.exit(1); });
