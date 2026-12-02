# Reader tests

Drives `app/src/main/assets/reader` in headless Chromium with a fake `ShioriBridge`, the way the app's WebView runs it:
tap-to-look-up (paragraph text without furigana, index), highlight, paging and chapter changes, progress, settings,
contents, internal links and restoring a saved position, at a 1280x960 handheld size and a 412x915 phone size.
Screenshots land in the shots directory for eyeballing.

```bash
python3 tools/reader-test/make-book.py /tmp/book
node tools/reader-test/run.js app/src/main/assets /tmp/book /tmp/shots   # needs playwright 1.63 and Noto CJK fonts
```

CI runs it in `.github/workflows/build.yml`.
