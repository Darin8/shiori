<h3 align="center">Shiori</h3>
<p align="center">Look up Japanese words in any game on your Android handheld with Anki integration.</p>

<p align="center">
  <img src="docs/images/popup.png" width="49%">
  <img src="docs/images/setup.png" width="49%">
</p>
<p align="center">
  <img src="docs/images/regions.png" width="49%">
  <img src="docs/images/card.png" width="49%">
</p>

## Features

### Books

- An EPUB reader built in (Read tab), styled like ッツ Ebook Reader: the book's own styles apply (emphasis dots, gothic passages, colours), with vertical or horizontal text, furigana, mincho or gothic, dark or light, adjustable size and line height, and contents.
- Bookmarks work like ttsu's: 栞 sets one, and auto bookmark (on by default) sets it once you have stayed on a page for 3 seconds (adjustable). Books reopen at their bookmark.
- Tap a word for the same dictionary popup as in games, with Anki export (sentence plus a picture of the page) and a translation of the sentence you tapped in.
- Turn pages with swipes, the D-pad, shoulder buttons or volume keys. Y (or Menu) opens the toolbar.

### Games

- Reads the text on screen while you play. The game is never paused or covered by a screenshot.
- Tap a word for its reading, meanings and frequency, with deinflection (食べなかった finds 食べる).
- One tap adds a card to AnkiDroid with the sentence and the game frame as the picture.
- Two ways to read:
  - **Hotkey**: press a controller button to read the screen once.
  - **Live**: reads your chosen regions every few seconds, so the words stay tappable as the dialogue moves on.
- Per-game OCR regions you draw, move and resize.
- Works with Yomitan dictionaries: term dictionaries such as Jitendex and JMdict, and frequency lists such as JPDB.
- OCR runs on the device (Meiki OCR, with ML Kit as fallback). Nothing leaves your device.
- Optional translation on the phone: the popup shows a translation of the dialogue box you tapped in.

## Getting started

1. Install the APK and open Shiori.
2. Allow the accessibility service. It catches the hotkey and draws the tap layer and popup over your game.
3. Import your dictionary zips with **Import**.
4. Pick **Hotkey** or **Live**, then set a hotkey. For Live, set an OCR region on the game's dialogue box.
5. Press **Start session** and allow screen capture.
6. Open your game, press the hotkey (or wait for Live), and tap a word.

## Exporting to AnkiDroid

- Install AnkiDroid and allow Shiori access when asked.
- Cards use the JP Mining Note type and go to the Default deck.
- The button reads **In Anki** when the word already has a card, so you don't add it twice.

## Translating lines

Tap **Set up** next to **Translate lines**, pick the language to translate into and tap **Download**. Translation runs on the phone with Firefox Translations models (Mozilla), downloaded from Mozilla's servers: about 55 MB for Japanese → English. Other languages go through English, so they need a second model of 35-50 MB. After that it works offline and nothing is sent anywhere.

The popup then shows a translation of the whole text block you tapped in (the dialogue box or speech bubble, grouped the way PlayTranslate does it), or of the sentence you tapped in a book.

The on-phone model needs an ARM device (most Android phones and handhelds). Under **Advanced** you can also add an OpenAI-compatible server, such as llama-server, LM Studio or Ollama on a PC, or a hosted API. It is optional and only used when the phone's model can't translate. You can also download two larger models that run on the phone and are used instead of Firefox Translations once downloaded: Gemma 4 E2B, from Google (about 2.9 GB, needs 6 GB of RAM), the most accurate and the slowest, which also reads the text before a sentence when you read a book; and Hy-MT2 1.8B, from Tencent (about 1 GB, needs 5 GB of RAM), which sounds more natural than Firefox Translations but is slower. Gemma is tried first, then Hy-MT2.

## Building

Needs JDK 17 (Android Studio's bundled JBR works) and the Android SDK.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

`scripts/install.ps1` builds, installs over the existing app and opens it.

## License

GPL-3.0. See [LICENSE](LICENSE). Bundled fonts, models and data are listed in [docs/third-party.md](docs/third-party.md).
