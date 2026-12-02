// Drives the Shiori reader in Chromium with a fake ShioriBridge. Args: <assetsDir> <bookDir> <shotsDir>
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const [assets, bookDir, shots] = process.argv.slice(2);
const types = { '.html': 'text/html', '.css': 'text/css', '.js': 'application/javascript', '.xhtml': 'application/xhtml+xml' };
const results = [];
const check = (name, ok, detail = '') => { results.push([ok ? 'PASS' : 'FAIL', name, detail]); };

async function open(browser, size) {
  const page = await browser.newPage({ viewport: size, deviceScaleFactor: 1 });
  page.on('pageerror', (e) => results.push(['FAIL', 'page error', e.message]));
  page.on('console', (m) => { if (m.type() === 'error') results.push(['FAIL', 'console error', m.text()]); });
  await page.route('https://appassets.shiori/**', (r) => {
    const p = path.join(assets, decodeURIComponent(new URL(r.request().url()).pathname));
    if (!fs.existsSync(p)) { results.push(['FAIL', 'unexpected asset request', p]); return r.fulfill({ status: 404, body: 'missing' }); }
    r.fulfill({ path: p, contentType: types[path.extname(p)] || 'application/octet-stream' });
  });
  await page.route('https://book.shiori/**', (r) => {
    const p = path.join(bookDir, decodeURIComponent(new URL(r.request().url()).pathname));
    if (!fs.existsSync(p)) return r.fulfill({ status: 404, body: 'missing' });
    r.fulfill({ path: p, contentType: types[path.extname(p)] || 'application/octet-stream' });
  });
  await page.addInitScript(() => {
    window.calls = [];
    window.ShioriBridge = {
      ready: () => window.calls.push(['ready']),
      tap: (...a) => window.calls.push(['tap', ...a]),
      progress: (...a) => window.calls.push(['progress', ...a]),
      saveSettings: (s) => window.calls.push(['settings', s]),
      close: () => window.calls.push(['close']),
    };
  });
  await page.goto('https://appassets.shiori/reader/reader.html');
  return page;
}

const config = (extra = {}) => ({
  base: 'https://book.shiori/', title: '吾輩は猫である',
  spine: ['OEBPS/text/ch1.xhtml', 'OEBPS/text/ch2.xhtml', 'OEBPS/text/ch3.xhtml'],
  styles: ['OEBPS/style/book.css'],
  toc: [{ title: '第一章', spineIndex: 0, fragment: null, depth: 0 }, { title: '第二章', spineIndex: 1, fragment: 'c2', depth: 0 }, { title: '第三章', spineIndex: 2, fragment: null, depth: 0 }],
  chapter: 0, offset: 0, settings: { vertical: true, fontSize: 24, theme: 'dark', autoBookmarkTime: 1 }, ...extra,
});

/** Viewport-centre of the [n]th occurrence of [ch] in the content. */
async function charCenter(page, ch, n = 0) {
  return page.evaluate(([ch, n]) => {
    const w = document.createTreeWalker(document.getElementById('content'), NodeFilter.SHOW_TEXT);
    let seen = 0;
    for (let t = w.nextNode(); t; t = w.nextNode()) {
      if (t.parentElement.closest('rt')) continue;
      for (let i = 0; i < t.data.length; i++) {
        if (t.data[i] !== ch) continue;
        if (seen++ < n) continue;
        const r = document.createRange(); r.setStart(t, i); r.setEnd(t, i + 1);
        const b = r.getBoundingClientRect();
        return { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2 };
      }
    }
    return null;
  }, [ch, n]);
}

const lastCall = (page, kind) => page.evaluate((k) => window.calls.filter((c) => c[0] === k).pop(), kind);
const settle = (page) => page.waitForTimeout(400);

(async () => {
  const browser = await chromium.launch();
  for (const [label, size] of [['handheld', { width: 1280, height: 960 }], ['phone', { width: 412, height: 915 }]]) {
    const page = await open(browser, size);
    await page.evaluate((c) => window.Reader.init(c), config());
    await settle(page);
    check(`${label}: ready called`, (await page.evaluate(() => window.calls[0][0])) === 'ready');
    check(`${label}: scripts and inline style elements stripped`, await page.evaluate(() => !document.querySelector('#content script, #content style, #content link')));

    // Book CSS, the ttsu way.
    const css = await page.evaluate(() => {
      const st = (sel, prop) => { const e = document.querySelector(sel); return e ? getComputedStyle(e).getPropertyValue(prop) : null; };
      const w = document.querySelector('#content .ttu-book-html-wrapper');
      const b = document.querySelector('#content .ttu-book-body-wrapper');
      return {
        emphasis: st('#content .em-sesame', 'text-emphasis-style'),
        red: st('#content .red', 'color'),
        bodyBg: getComputedStyle(document.body).backgroundColor,
        pLine: st('#content p', 'line-height'),
        pIndent: st('#content p', 'text-indent'),
        mode: getComputedStyle(b).writingMode,
        wrappers: w && b && w.classList.contains('vrtl') && b.classList.contains('p-text') && b.id === 'b1',
      };
    });
    check(`${label}: emphasis dots from -epub-text-emphasis-style`, /sesame/.test(css.emphasis), css.emphasis);
    check(`${label}: book class styles apply`, css.red === 'rgb(200, 0, 0)', css.red);
    check(`${label}: book html/body rules do not touch the reader`, css.bodyBg !== 'rgb(255, 0, 0)', css.bodyBg);
    check(`${label}: book line-height and indent are the reader's`, css.pLine === (24 * 1.65).toFixed(1).replace(/\.0$/, '') + 'px' && css.pIndent === '0px', `${css.pLine} ${css.pIndent}`);
    check(`${label}: ttsu wrappers carry html/body class and id`, css.wrappers === true);
    check(`${label}: book writing-mode does not override the setting`, css.mode === 'vertical-rl', css.mode);
    check(`${label}: starts at chapter start (offset 0)`, (await page.evaluate(() => window.Reader._firstVisibleOffset())) <= 2,
      String(await page.evaluate(() => window.Reader._firstVisibleOffset())));
    await page.screenshot({ path: `${shots}/${label}-vertical-dark.png` });

    // Tap 猫 (body text, not its ruby): the bridge gets the paragraph text without ruby and the index of 猫.
    const p = await charCenter(page, '猫');
    await page.mouse.click(p.x, p.y);
    const tap = await lastCall(page, 'tap');
    check(`${label}: tap reports paragraph and index`, tap && tap[1] === '吾輩は猫である。名前はまだ無い。' && tap[2] === 3, JSON.stringify(tap?.slice(0, 3)));
    await page.evaluate(() => window.Reader.highlight(1));
    await page.screenshot({ path: `${shots}/${label}-highlight.png` });

    // Tap on furigana: no lookup.
    const before = (await page.evaluate(() => window.calls.length));
    const rt = await page.evaluate(() => { const b = document.querySelector('#content rt').getBoundingClientRect(); return { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2 }; });
    await page.mouse.click(rt.x, rt.y);
    const taps = await page.evaluate(() => window.calls.filter((c) => c[0] === 'tap').length);
    check(`${label}: tapping ruby does not look up`, taps === 1, `taps=${taps}`);
    // That tap toggled the bars instead; close them again.
    if (await page.evaluate(() => !document.getElementById('topbar').classList.contains('hidden'))) {
      await page.screenshot({ path: `${shots}/${label}-bars.png` });
      await page.evaluate(() => window.Reader.toggleBars());
    }

    // Page forward until the chapter changes; offsets must grow monotonically.
    let last = -1, monotonic = true, pages = 0;
    while ((await page.evaluate(() => window.Reader._state.chapter)) === 0 && pages < 60) {
      const o = await page.evaluate(() => window.Reader._firstVisibleOffset());
      if (o <= last) monotonic = false;
      last = o;
      await page.evaluate(() => window.Reader.next());
      await page.waitForTimeout(30);
      pages++;
    }
    check(`${label}: paging moves forward through chapter 1`, monotonic && pages > 1, `pages=${pages}`);
    check(`${label}: next at chapter end opens chapter 2`, (await page.evaluate(() => window.Reader._state.chapter)) === 1);
    await page.evaluate(() => window.Reader.prev());
    await settle(page);
    check(`${label}: prev at chapter start returns to chapter 1's end`,
      (await page.evaluate(() => window.Reader._state.chapter)) === 0 && (await page.evaluate(() => window.Reader._firstVisibleOffset())) > 300);

    // Auto bookmark: not straight away, then once the page has been left alone (1 s here).
    const n0 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.evaluate(() => window.Reader.next());
    await page.waitForTimeout(300);
    const n1 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.waitForTimeout(1000);
    const prog = await lastCall(page, 'progress');
    const here = await page.evaluate(() => window.Reader._firstVisibleOffset());
    const chapterNow = await page.evaluate(() => window.Reader._state.chapter);
    check(`${label}: auto bookmark waits, then saves the page`, n1 === n0 && prog && prog[1] === chapterNow && prog[2] === here && prog[3] > 0,
      `before=${n1 - n0} ${JSON.stringify(prog)} here=${here}`);
    check(`${label}: bookmark button shows the page is bookmarked`, await page.evaluate(() => document.getElementById('bookmark-btn').classList.contains('set')));
    // Paging back before the timer fires and leaving: the app's onPause flush saves it.
    await page.evaluate(() => window.Reader.prev());
    await page.evaluate(() => window.Reader.flushAutoBookmark());
    const flushed = await lastCall(page, 'progress');
    check(`${label}: pending auto bookmark is flushed on pause`, flushed[2] === (await page.evaluate(() => window.Reader._firstVisibleOffset())) && flushed[2] !== prog[2]);
    await page.evaluate(() => window.Reader.next());

    // Switch to horizontal keeps the place (within a line or two).
    const keep = await page.evaluate(() => window.Reader._firstVisibleOffset());
    await page.evaluate(() => window.Reader.toggleBars());
    await page.click('#settings-btn');
    await page.screenshot({ path: `${shots}/${label}-settings.png` });
    await page.click('[data-act=horizontal]');
    await settle(page);
    const after = await page.evaluate(() => window.Reader._firstVisibleOffset());
    check(`${label}: direction change keeps the place`, Math.abs(after - keep) < 80, `${keep} -> ${after}`);
    await page.screenshot({ path: `${shots}/${label}-horizontal-bars.png` });
    await page.click('[data-act=light]');
    await page.evaluate(() => window.Reader.back());
    await page.evaluate(() => window.Reader.toggleBars());
    await settle(page);
    await page.screenshot({ path: `${shots}/${label}-horizontal-light.png` });
    const st = await lastCall(page, 'settings');
    check(`${label}: settings saved`, st && JSON.parse(st[1]).vertical === false && JSON.parse(st[1]).theme === 'light', st && st[1]);

    // Contents dialog jumps to a chapter fragment.
    await page.evaluate(() => window.Reader.toggleBars());
    await page.click('#toc-btn');
    await page.screenshot({ path: `${shots}/${label}-toc.png` });
    await page.click('#toc-list button:nth-child(3)');
    await settle(page);
    check(`${label}: contents jumps to chapter 3`, (await page.evaluate(() => window.Reader._state.chapter)) === 2);

    // In-book link follows to its chapter.
    await page.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme: 'dark' } }));
    await settle(page);
    const linkPos = await page.evaluate(() => { const a = document.querySelector('#content a'); a.scrollIntoView(); const b = a.getBoundingClientRect(); return { x: b.left + 2, y: b.top + 2 }; });
    // Links are text too: a tap on their text looks the word up, so follow via a tap just outside the glyph box.
    await page.evaluate(() => { const a = document.querySelector('#content a'); a.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: -100, clientY: -100 })); });
    await settle(page);
    check(`${label}: internal link opens its chapter`, (await page.evaluate(() => window.Reader._state.chapter)) === 1);

    // Auto bookmark off: paging never saves; the 栞 button does, at once.
    await page.evaluate(() => { window.Reader.toggleBars(); document.getElementById('settings-btn').click(); document.querySelector('[data-act=auto-off]').click(); window.Reader.back(); window.Reader.toggleBars(); });
    const m0 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.evaluate(() => window.Reader.next());
    await page.waitForTimeout(1300);
    const m1 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.evaluate(() => { window.Reader.toggleBars(); document.getElementById('bookmark-btn').click(); });
    const m2 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    const saved = JSON.parse((await lastCall(page, 'settings'))[1]);
    check(`${label}: auto bookmark off saves only on 栞`, m1 === m0 && m2 === m0 + 1 && saved.autoBookmark === false, `${m0} ${m1} ${m2}`);
    await page.evaluate(() => window.Reader.toggleBars());

    // Restore a saved position.
    const fresh = await open(browser, size);
    await fresh.evaluate((c) => window.Reader.init(c), config({ chapter: 2, offset: 900 }));
    await settle(fresh);
    const restored = await fresh.evaluate(() => window.Reader._firstVisibleOffset());
    // Near a chapter's end the page cannot scroll further, so it may show from earlier than the target.
    const clampedAtEnd = await fresh.evaluate(() => { const v = document.getElementById('viewport'); return Math.abs(v.scrollLeft) >= v.scrollWidth - v.clientWidth - 2; });
    check(`${label}: saved position restores`, (await fresh.evaluate(() => window.Reader._state.chapter)) === 2 &&
      (Math.abs(restored - 900) < 80 || (clampedAtEnd && restored < 900)), `${restored} clampedAtEnd=${clampedAtEnd}`);
    // And mid-chapter, exactly (within a line).
    await fresh.evaluate((c) => window.Reader.init(c), config({ chapter: 0, offset: 700 }));
    await settle(fresh);
    const mid = await fresh.evaluate(() => window.Reader._firstVisibleOffset());
    check(`${label}: mid-chapter position restores`, Math.abs(mid - 700) < 60, String(mid));
    await fresh.screenshot({ path: `${shots}/${label}-restored.png` });
    await fresh.close();
    await page.close();
  }
  await browser.close();
  for (const r of results) console.log(r.join('  '));
  process.exit(results.some((r) => r[0] === 'FAIL') ? 1 : 0);
})();
