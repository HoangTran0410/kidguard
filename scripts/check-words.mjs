#!/usr/bin/env node
// Forms of address (rule `words`): the page's t.sw gives the same texts as the phone's Words.swap (WordsTest.kt, same
// cases). `--dump <who> <by>` prints every page text that changes, to read them after a big text change.
import fs from "node:fs";
import vm from "node:vm";
import assert from "node:assert/strict";

const at = p => new URL("../" + p, import.meta.url);
const src = fs.readFileSync(at("ui/assets/core.js"), "utf8");
const m = /^t\.EN = [\s\S]*?^t\.word = .*$/m.exec(src);
assert(m, "no t.EN ... t.word block in core.js");
const t = vm.runInNewContext(`const t = {}; let edit = null, lang = "vi"; ${m[0]}; t`);
const cases = JSON.parse(fs.readFileSync(at("android/app/src/test/resources/words-cases.json"), "utf8"));
for (const c of cases) assert.equal(t.sw(c.in, { who: c.who, by: c.by }, c.lang), c.out);
assert.equal(t.word(" bà  Năm<b>", "con"), "bà Nămb"); assert.equal(t.word("Con", "con"), "");
const i = process.argv.indexOf("--dump");
if (i > 0) for (const lang of ["vi", "en"]) {
  const L = vm.runInNewContext(`const L = {}; ${fs.readFileSync(at(`ui/assets/i18n-${lang}.js`), "utf8")}; L`);
  const walk = (k, v) => { if (typeof v === "string") { const o = t.sw(v, { who: process.argv[i + 1], by: process.argv[i + 2] }, lang); if (o !== v) console.log(lang, k, "|", o); } else if (v && typeof v === "object") for (const x in v) walk(k + "." + x, v[x]); };
  for (const k in L[lang]) walk(k, L[lang][k]);
}
console.log(`Words check ok: ${cases.length} cases`);
