# Third-party components

| Component | Use | Licence |
|---|---|---|
| MeikiOCR (github.com/rtr46/meikiocr, commit 52aa607) | Pipeline logic ported to Kotlin in `ocr/MeikiOcrEngine.kt` | Apache-2.0 |
| Meiki OCR ONNX models: meiki.text.detect.v0, meiki.txt.recognition.v0 (Hugging Face rtr46) | Bundled in `app/src/main/assets/meiki/` | LGPL-3.0 per the model cards |
| ONNX Runtime Android 1.22.0 | Runs the Meiki models | MIT |
| ML Kit text-recognition-japanese 16.0.1 | Benchmark-only OCR engine in `androidTest` (`MlKitOcrEngine`); not shipped in the app | ML Kit terms |
| IBM Plex Sans JP | Bundled UI fonts | SIL Open Font License 1.1 |
| Yomitan japanese-transforms data (github.com/yomidevs/yomitan, commit ee81f8dcf13e985bb4d7961009fb49a764b4d924) | `ext/js/language/ja/japanese-transforms.js` converted to `app/src/main/assets/japanese-transforms.json` by `scripts/gen-transforms.mjs`; `language-transformer.js` logic ported to `dict/Deinflector.kt` | GPL-3.0 (repo `LICENSE`) |
| ッツ Ebook Reader (github.com/ttu-ttu/ebook-reader, commit e7ec1d2) | `format-style-sheet.ts` and `css-parser/` bundled unchanged as `app/src/main/assets/reader/ttu-css.js`; reader typography rules, defaults, chapter wrappers and auto-bookmark behaviour copied into `assets/reader/`; the character-count rule (`get-character-count.ts`, with its not-Japanese regex) ported to `countChars` in `reader.js` for the bottom-right counter | BSD-3-Clause (notice in `ttu-css.js`) |
| balanced-match 3.0.1 | Bundled in `ttu-css.js` (dependency of the ttsu CSS parser) | MIT |
| KANJIDIC2 and KRADFILE (EDRDG, www.edrdg.org) | Meanings, readings, radicals and parts in `app/src/main/assets/kanji/kanji-facts.tsv.gzip`, built by `scripts/gen-kanji-facts.py` | CC BY-SA 4.0 (EDRDG licence) |
| KanjiVG (Ulrich Apel, kanjivg.tagaini.net, release r20260714) | Stroke-order diagrams in `kanji-facts.tsv.gzip`, built by `scripts/gen-kanji-facts.py` | CC BY-SA 3.0 |
| PlayTranslate (github.com/dominostars/playtranslate, commit 8129740) | `ocr/core/FlowGraphStrategy.kt` and `CharClassCoverage.kt` ported to `layout/` with their tests; `translationlog/ContextRing.kt` and the reading-order join adapted in `translate/ContextRing.kt` and `layout/TextBlocks.kt` | GPL-3.0 |

Model files and SHA-256:

- `meiki.text.detect.v0.1.960x544.onnx` 40b6a016667745cae7d3055929ae3b8b1e7716aac795f5904cd3c2c7c3b8404b
- `meiki.text.rec.v0.960x32.onnx` 3e96bc772fbee9717e536a6353032bb944c3382dd2f6960ef4890decda43b000
- `meiki.text.rec.v0.vertical.32x480.onnx` 2c2a83a23bc3b7e6c63962175f507ecc6c5e85cc174f17bdec37d9bbd0bf895a

Total about 46 MB, committed to git (each under 20 MB). `scripts/fetch-models.ps1` re-downloads them.
The LGPL models are unmodified separate files in the app assets. If the app is distributed with Meiki as the
shipped engine, include the licence text and source links.

## Dictionaries offered for download

Settings › Dictionaries lists these under "Recommended". Shiori links to them and downloads them only when the user taps
Download; nothing is bundled. The URLs are the upstream "latest release" files, as in PlayTranslate's Yomitan settings.

| Dictionary | Source | Licence |
|---|---|---|
| Jitendex.org | github.com/stephenmk/stephenmk.github.io (`jitendex-yomitan.zip`) | CC BY-SA 4.0 |
| JMdict (English) | github.com/yomidevs/jmdict-yomitan (`JMdict_english.zip`), data from the EDRDG | EDRDG licence (CC BY-SA 4.0) |
| JMnedict | github.com/yomidevs/jmdict-yomitan (`JMnedict.zip`), data from the EDRDG | EDRDG licence (CC BY-SA 4.0) |
| Jiten | api.jiten.moe/api/frequency-list/download, frequency data from jiten.moe | Data from jiten.moe |
