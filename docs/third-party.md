# Third-party components

| Component | Use | Licence |
|---|---|---|
| MeikiOCR (github.com/rtr46/meikiocr, commit 52aa607) | Pipeline logic ported to Kotlin in `ocr/MeikiOcrEngine.kt` | Apache-2.0 |
| Meiki OCR ONNX models: meiki.text.detect.v0, meiki.txt.recognition.v0 (Hugging Face rtr46) | Bundled in `app/src/main/assets/meiki/` | LGPL-3.0 per the model cards |
| ONNX Runtime Android 1.22.0 | Runs the Meiki models | MIT |
| ML Kit text-recognition-japanese 16.0.1 | ML Kit OCR engine | ML Kit terms |
| IBM Plex Sans JP | Bundled UI fonts | SIL Open Font License 1.1 |
| Yomitan japanese-transforms data (github.com/yomidevs/yomitan, commit ee81f8dcf13e985bb4d7961009fb49a764b4d924) | `ext/js/language/ja/japanese-transforms.js` converted to `app/src/main/assets/japanese-transforms.json` by `scripts/gen-transforms.mjs`; `language-transformer.js` logic ported to `dict/Deinflector.kt` | GPL-3.0 (repo `LICENSE`) |
| ッツ Ebook Reader (github.com/ttu-ttu/ebook-reader, commit e7ec1d2) | `format-style-sheet.ts` and `css-parser/` bundled unchanged as `app/src/main/assets/reader/ttu-css.js`; reader typography rules, defaults, chapter wrappers and auto-bookmark behaviour copied into `assets/reader/`; the character-count rule (`get-character-count.ts`, with its not-Japanese regex) ported to `countChars` in `reader.js` for the bottom-right counter | BSD-3-Clause (notice in `ttu-css.js`) |
| balanced-match 3.0.1 | Bundled in `ttu-css.js` (dependency of the ttsu CSS parser) | MIT |
| PlayTranslate (github.com/dominostars/playtranslate, commit 8129740) | `ocr/core/FlowGraphStrategy.kt` and `CharClassCoverage.kt` ported to `layout/` with their tests; `translationlog/ContextRing.kt` and the reading-order join adapted in `translate/ContextRing.kt` and `layout/TextBlocks.kt` | GPL-3.0 |
| PlayTranslate :bergamot module and slimt fork (github.com/dominostars/slimt, branch playtranslate-android) | `bergamot/` (JNI + CMake, package `com.playtranslate.bergamot` kept for the JNI names); `translation/bergamot/BergamotTranslator.kt` copied and `BergamotModelManager.kt` adapted into `translate/bergamot/` | GPL-3.0 (PlayTranslate); slimt GPL-2.0-or-later, with parts under Apache-2.0 and MPL-2.0 (see its COPYRIGHT) |
| Firefox Translations models (Mozilla, base-memory: ja-en, en-ja/zh/ko/es/fr/de) | Not bundled: downloaded on the phone from Mozilla's public bucket. `assets/translate/bergamot-catalog.json` (from `scripts/gen-bergamot-catalog.mjs`) lists URLs, sizes and SHA-256 | MPL-2.0 |
| PlayTranslate downloader (`OnDeviceLlmDownloader.runMultiFile`, `LanguagePackStore.safeSwap`) | Adapted in `translate/ModelDownloader.kt` | GPL-3.0 |
| PlayTranslate :mnn module and MNN fork (github.com/dominostars/MNN, branch playtranslate-android) | `mnn/` (JNI + CMake, package `com.playtranslate.mnn` kept for the JNI names); the fork is the `mnn/third-party/MNN` submodule | GPL-3.0 (PlayTranslate); MNN Apache-2.0 (Alibaba) |
| PlayTranslate `MnnTranslator` and `HyMtChatTemplate` | Adapted in `translate/mnn/MnnTranslator.kt` and `translate/mnn/HyMtChatTemplate.kt` | GPL-3.0 |
| PlayTranslate `GemmaE2BChatTemplate` and the default translation prompt of `LlmPromptTemplates` | Adapted in `translate/mnn/GemmaChatTemplate.kt` (the Gemma 4 envelope, system and user prose, language naming) | GPL-3.0 |
| Hy-MT2 1.8B (Tencent), MNN conversion by starsharp06sharp (huggingface.co/starsharp06sharp/Hy-MT2-1.8B-MNN, commit 1f4534b) | Not bundled: downloaded on the phone from Hugging Face. Pinned file list in `translate/mnn/HyMt2Engine.kt` | Apache-2.0 |
| Gemma 4 E2B Instruct (Google, google/gemma-4-E2B-it), MNN conversion by the MNN team (huggingface.co/taobao-mnn/gemma-4-E2B-it-MNN, commit ce18884) | Not bundled: downloaded on the phone from Hugging Face (2.9 GB; the vision and audio encoders are skipped). Pinned file list in `translate/mnn/GemmaE2BEngine.kt` | Apache-2.0 |

Model files and SHA-256:

- `meiki.text.detect.v0.1.960x544.onnx` 40b6a016667745cae7d3055929ae3b8b1e7716aac795f5904cd3c2c7c3b8404b
- `meiki.text.rec.v0.960x32.onnx` 3e96bc772fbee9717e536a6353032bb944c3382dd2f6960ef4890decda43b000
- `meiki.text.rec.v0.vertical.32x480.onnx` 2c2a83a23bc3b7e6c63962175f507ecc6c5e85cc174f17bdec37d9bbd0bf895a

Total about 46 MB, committed to git (each under 20 MB). `scripts/fetch-models.ps1` re-downloads them.
The LGPL models are unmodified separate files in the app assets. If the app is distributed with Meiki as the
shipped engine, include the licence text and source links.
