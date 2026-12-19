<h3 align="center">Shiori</h3>
<p align="center">Read Japanese books and games on your Android phone or handheld, look up any word, and send it to Anki.</p>

<p align="center">
  <img src="docs/images/library.png" width="32%" alt="Library with Continue reading">
  <img src="docs/images/dictionary.png" width="32%" alt="Dictionary search for to fly">
  <img src="docs/images/reader.png" width="32%" alt="Reader with a word popup">
</p>

<p align="center">
  <img src="docs/images/play.png" width="32%" alt="Play tab">
  <img src="docs/images/settings.png" width="32%" alt="Settings tab">
  <img src="docs/images/entry.png" width="32%" alt="Dictionary entry with numbered meanings">
</p>

<p align="center">
  <img src="docs/images/reader-settings.png" width="32%" alt="Reading settings">
  <img src="docs/images/dictionaries.png" width="32%" alt="Recommended dictionaries">
</p>

<p align="center">
  <img src="docs/images/unfolded.png" width="64%" alt="Unfolded layout with the side rail">
</p>

<p align="center"><sub>Library, Dictionary, reader, Play, Settings, a dictionary entry, reading settings and the Recommended dictionaries. The books shown are public-domain Aozora Bunko texts.</sub></p>

Shiori has four tabs: **Library** (your books), **Dictionary** (search), **Play** (reading text in games) and **Settings**. Folded phones get a bottom bar, and unfolded phones and tablets get a side rail. Colours follow the phone's light or dark mode.

## Features

### Library and reader

- An EPUB reader styled like ッツ Ebook Reader: the book's own styles apply (emphasis dots, gothic passages, colours), with vertical or horizontal text, furigana, mincho or gothic, adjustable size and line height, and contents.
- The Library opens with a **Continue reading** card above your shelf. **Add book** imports an EPUB. To delete a book, long-press it; you can Undo.
- Reading settings and contents slide up from the bottom. The theme can follow the phone, or be set to dark or light.
- Bookmarks work like ttsu's:
  - The bookmark button sets one.
  - Auto bookmark (on by default) sets one once you have stopped scrolling and stayed on a page for 3 seconds (adjustable).
  - A blue ribbon in the margin marks the bookmarked spot.
  - Books reopen at their bookmark.
- Tap a word for its dictionary popup. Every meaning is listed, numbered, and the popup scrolls inside a capped height. There is an Anki button (the card gets the sentence plus a picture of the page).
- Long-press a sentence to pick it, tap more sentences to add them, then **Translate** (opens the phone's translator) or **Copy**.
- Turn pages with swipes, the D-pad, shoulder buttons or volume keys.

### Dictionary

- Search in Japanese (猫, ねこ, conjugated forms like 食べた), romaji (neko, taberu) or English (cat, to fly). It works both ways, like jisho.org.
- One result per word under its main spelling (飛ぶ, "Also written 跳ぶ"). Results are ranked by how well your query matches the word's meanings and how common the word is. With a frequency list installed, the order is close to jisho's.
- Tap a result for the full entry, with every meaning and the Anki button.
- Recent searches show while the search box is empty.
- English search uses an index of the definitions. It is built once in the background the first time; Japanese and romaji search work meanwhile.

### Games

- Reads the text on screen while you play. The game is never paused or covered by a screenshot.
- Tap a word for its reading, meanings and frequency, with deinflection (食べなかった finds 食べる).
- One tap adds a card to AnkiDroid with the sentence and the game frame as the picture.
- Two ways to read:
  - **Hotkey**: press a controller button to read the screen once.
  - **Live**: watches your chosen regions and reads each new line of text as it appears, so the words stay tappable as the dialogue moves on.
- Per-game OCR regions you draw, move and resize.

<p align="center"><img src="docs/images/regions.png" width="60%" alt="OCR region editor"></p>
- OCR runs on the device (Meiki OCR). Nothing leaves your device.

### Dictionaries

- Works with Yomitan dictionaries: term dictionaries such as Jitendex and JMdict, and frequency lists such as Jiten or JPDB.
- **Settings › Dictionaries › Recommended** downloads and imports one of these with one tap:
  - Jitendex;
  - JMdict (English);
  - JMnedict (names);
  - the Jiten frequency list from jiten.moe.

  Downloads come straight from each project. You can also add any Yomitan zip yourself.
- Turn dictionaries on or off, and reorder or delete them.

## Install

Download the latest APK from [Releases](https://github.com/Darin8/shiori/releases) and open it on your phone. Each push to `main` publishes a new build; tagged versions are marked as full releases.

## Getting started

1. Open Shiori. In **Settings › Dictionaries**, download Jitendex or JMdict, and the Jiten frequency list, from **Recommended**.
2. To read books: go to **Library**, tap **Add book**, and pick an EPUB.
3. To read games: on **Play**, follow **Finish setting up**:
   - allow the accessibility service (it catches the hotkey and draws the popup over your game);
   - set a hotkey;
   - for Live, set an OCR region on the game's dialogue box.

   Then press **Start session** and allow screen capture.
4. Open your game, press the hotkey (or wait for Live), and tap a word.

## Exporting to AnkiDroid

- Install AnkiDroid and allow access from **Settings › Anki**.
- Cards use the JP Mining Note type and go to the Default deck. Definitions match what Yomitan with jp-mining-note produces: one item per meaning for dictionaries like JMdict.
- The button reads **In Anki** when the word already has a card, so you don't add it twice.
- If your note type has a **KanjiInfo** field, each card gets a breakdown of the word's kanji: meanings, on and kun readings, radical and parts, and a numbered stroke-order diagram. If you also have a Heisig-style kanji deck (fields `kanji`, `keyword`, `myStory`, `heisigStory`, `koohiiStory1`, `koohiiStory2`, as in the NihongoShark RTK deck), its keyword and story are added too: your own story first, else Heisig's, with the Koohii story after it when Heisig's is short. Show the field in a collapsible section on the back of the card.

<p align="center"><img src="docs/images/card.png" width="60%" alt="Anki card"></p>

## Translating

In the reader, pick sentences with a long-press and tap **Translate**. That opens the phone's own translator (Samsung's, or Google Translate) with the picked text.

Inside Shiori, translation needs an optional OpenAI-compatible server, such as llama-server, LM Studio or Ollama on a PC, or a hosted API. Set it up in **Settings › Translation**. The popup then shows a translation of the text block you tapped in a game, or of the sentence you tapped in a book.

## Building

Needs JDK 17 (Android Studio's bundled JBR works) and the Android SDK.

```bash
./gradlew :app:testDebugUnitTest :app:assembleDebug
```

`scripts/install.ps1` builds, installs over the existing app and opens it. Releases are built by GitHub Actions; see [docs/releasing.md](docs/releasing.md).

## License

GPL-3.0. See [LICENSE](LICENSE). Bundled fonts, models and data, and the recommended dictionaries, are listed in [docs/third-party.md](docs/third-party.md).
