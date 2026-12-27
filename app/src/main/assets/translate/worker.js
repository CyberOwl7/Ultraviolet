// The worker of page.html; eld.js (the language detector) is put in front of it. The engine's own API is in
// https://github.com/browsermt/bergamot-translator (wasm/bindings).
'use strict';

/** The engine's matrix functions under the names it looks for: Firefox has faster ones of its own, a web view hasn't. */
const GEMM = {
  int8_prepare_a: 'int8PrepareAFallback',
  int8_prepare_b: 'int8PrepareBFallback',
  int8_prepare_b_from_transposed: 'int8PrepareBFromTransposedFallback',
  int8_prepare_b_from_quantized_transposed: 'int8PrepareBFromQuantizedTransposedFallback',
  int8_prepare_bias: 'int8PrepareBiasFallback',
  int8_multiply_and_add_bias: 'int8MultiplyAndAddBiasFallback',
  int8_select_columns_of_b: 'int8SelectColumnsOfBFallback',
};

/** As Firefox runs these models; the workspace (MB) is small, because a chat message is. */
const CONFIG = `beam-size: 1
normalize: 1.0
word-penalty: 0
max-length-break: 128
mini-batch-words: 1024
workspace: 32
max-length-factor: 2.0
skip-cost: true
cpu-threads: 0
quiet: true
quiet-translation: true
gemm-precision: int8shiftAlphaAll
alignment: soft
`;

let engine = null;
let service = null;
const models = new Map();

function memory(buffer, alignment) {
  const m = new engine.AlignedMemory(buffer.byteLength, alignment);
  m.getByteArrayView().set(new Int8Array(buffer));
  return m;
}

const ops = {
  /** Every language the text may be in, with how well it fits (0 to 1). */
  detect: ({ text }) => eld.detect(text).getScores(),

  start: ({ glue, wasm }) => new Promise((resolve, reject) => {
    self.Module = {
      instantiateWasm: (info, accept) => {
        const gemm = Object.fromEntries(Object.entries(GEMM).map(([name, own]) => [name, (...args) => self.Module.asm[own](...args)]));
        WebAssembly.instantiate(wasm, { ...info, wasm_gemm: gemm }).then(({ instance }) => accept(instance)).catch(reject);
        return {};
      },
      onRuntimeInitialized: () => {
        engine = self.Module;
        service = new engine.BlockingService({ cacheSize: 0 });
        resolve(true);
      },
      onAbort: (why) => reject(new Error(`engine: ${why}`)),
    };
    importScripts(glue);
  }),

  load: ({ key, model, shortlist, vocabs }) => {
    const list = new engine.AlignedMemoryList();
    vocabs.forEach((v) => list.push_back(memory(v, 64)));
    models.set(key, new engine.TranslationModel(CONFIG, memory(model, 256), memory(shortlist, 64), list, null));
    return true;
  },

  free: ({ key }) => {
    models.get(key)?.delete();
    return models.delete(key);
  },

  translate: ({ text, keys }) => {
    const input = new engine.VectorString();
    const options = new engine.VectorResponseOptions();
    input.push_back(text);
    options.push_back({ alignment: false, html: false, qualityScores: false });
    const chain = keys.map((k) => models.get(k));
    const answers = chain.length > 1 ? service.translateViaPivoting(...chain, input, options) : service.translate(...chain, input, options);
    try {
      return answers.get(0).getTranslatedText();
    } finally {
      answers.delete();
      input.delete();
      options.delete();
    }
  },
};

self.onmessage = async ({ data }) => {
  const { call, op } = data;
  try {
    self.postMessage({ call, result: await ops[op](data) });
  } catch (e) {
    self.postMessage({ call, error: String(e?.message ?? e) });
  }
};
