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
    window.pend = null;
    window.ShioriBridge = {
      ready: () => window.calls.push(['ready']),
      tap: (...a) => window.calls.push(['tap', ...a]),
      // Like the app: a save drops the pending place, pending(-1, ...) means none.
      progress: (...a) => { window.pend = null; window.calls.push(['progress', ...a]); },
      pending: (...a) => { window.pend = a[0] < 0 ? null : a; window.calls.push(['pending', ...a]); },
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

/** Explored characters by the plain rule (count the chapter's text before the first visible offset), for the counter to match. */
const slowExplored = (page) => page.evaluate(() => {
  const R = window.Reader, pos = R._firstVisibleOffset(), c = R._state.chapters[pos.chapter];
  const re = /[^0-9A-Z○◯々-〇〻ぁ-ゖゝ-ゞァ-ヺー０-９Ａ-Ｚｦ-ﾝ\p{Radical}\p{Unified_Ideograph}]+/gimu;
  return c.before + Array.from(c.text.slice(0, pos.offset).replace(re, '')).length;
});

const lastCall = (page, kind) => page.evaluate((k) => window.calls.filter((c) => c[0] === k).pop(), kind);
const settle = (page) => page.waitForTimeout(400);
const fvo = (page) => page.evaluate(() => window.Reader._firstVisibleOffset());
const offsetNow = async (page) => (await fvo(page)).offset;
const counter = async (page) => {
  const t = await page.evaluate(() => document.getElementById('counter').textContent);
  const m = /^(\d+) \/ (\d+) \((\d+\.\d\d)%\)$/.exec(t);
  return { text: t, ok: !!m, explored: m ? +m[1] : -1, total: m ? +m[2] : -1, pct: m ? +m[3] : -1 };
};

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
    check(`${label}: starts at chapter start (offset 0)`, (await offsetNow(page)) <= 2, JSON.stringify(await fvo(page)));
    check(`${label}: whole book loaded as one document, in order`, await page.evaluate(() => {
      const cs = Array.from(document.querySelectorAll('#content > .ttu-chapter'));
      return cs.length === 3 && cs.every((c, i) => c.dataset.chapter === String(i) && c.querySelector('.ttu-book-html-wrapper'));
    }));
    const c0 = await counter(page);
    check(`${label}: counter text format`, c0.ok, c0.text);
    check(`${label}: counter starts at 0 and is bottom right, unobtrusive`, c0.explored === 0 && c0.total > 1000 && await page.evaluate(() => {
      const e = document.getElementById('counter'), r = e.getBoundingClientRect(), cs = getComputedStyle(e);
      return r.width > 0 && Math.abs(innerWidth - r.right) < 24 && Math.abs(innerHeight - r.bottom) < 12 && cs.pointerEvents === 'none' &&
        cs.fontVariantNumeric.includes('tabular-nums') && cs.fontSize === '12px';
    }), c0.text);
    check(`${label}: bottom bar shows the chapter position`, (await page.evaluate(() => document.getElementById('progress').textContent)) === '1 / 3');
    await page.evaluate(() => { document.querySelector('.ttu-chapter').dataset.mark = 'kept'; });
    await page.screenshot({ path: `${shots}/${label}-vertical-dark.png` });

    // Tap 猫 (body text, not its ruby): the bridge gets the paragraph text without ruby and the index of 猫.
    const p = await charCenter(page, '猫');
    await page.mouse.click(p.x, p.y);
    const tap = await lastCall(page, 'tap');
    check(`${label}: tap reports paragraph and index`, tap && tap[1] === '吾輩は猫である。名前はまだ無い。' && tap[2] === 3, JSON.stringify(tap?.slice(0, 3)));
    check(`${label}: tap reports the text before (the heading, no furigana)`, tap && tap[3] === '第一章', JSON.stringify(tap?.[3]));
    check(`${label}: tap rect follows the context`, tap && tap.length === 8 && tap[6] > tap[4], JSON.stringify(tap?.slice(4)));
    await page.evaluate(() => window.Reader.highlight(1));
    await page.screenshot({ path: `${shots}/${label}-highlight.png` });

    // Context before a tap: the previous paragraphs, no furigana, block breaks as \n, at most 400 characters.
    const p2 = await charCenter(page, 'ど');
    await page.mouse.click(p2.x, p2.y);
    const tap2 = await lastCall(page, 'tap');
    check(`${label}: tap context holds the previous blocks, furigana free`, tap2 && tap2[3] === '第一章\n吾輩は猫である。名前はまだ無い。' && !/ねこ|けんとう/.test(tap2[3]), JSON.stringify(tap2?.[3]));
    const p4 = await page.evaluate(async () => {
      // A paragraph far into the chapter, scrolled into view.
      const n = window.Reader._state.chapters[0].nodes.filter((x) => x.data.startsWith('この書生'))[3];
      n.parentElement.scrollIntoView({ inline: 'center', block: 'center' });
      await new Promise((r) => setTimeout(r, 300));
      const r = document.createRange(); r.setStart(n, 0); r.setEnd(n, 1);
      const b = r.getBoundingClientRect();
      return { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2 };
    });
    await page.mouse.click(p4.x, p4.y);
    const tap4 = await lastCall(page, 'tap');
    check(`${label}: tap context is capped at 400 characters, from the end`, tap4 && tap4[3].length === 400 && tap4[3].endsWith('それは書生という人間中で一番獰悪な種族であったそうだ。'), `${tap4?.[3].length}`);
    // The first block of a chapter: the context comes from the end of the chapter before.
    const cross = await page.evaluate(async () => {
      window.Reader.goTo(1, 0);
      await new Promise((r) => setTimeout(r, 400));
      const t = window.Reader._state.chapters[1].nodes[0];
      const r = document.createRange(); r.setStart(t, 0); r.setEnd(t, 1);
      const b = r.getBoundingClientRect();
      return { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2, head: t.data };
    });
    await page.mouse.click(cross.x, cross.y);
    const tap5 = await lastCall(page, 'tap');
    check(`${label}: tap context crosses into the previous chapter`, tap5 && tap5[1] === cross.head && /次は第二章へ。$/.test(tap5[3]) && tap5[3].includes('赤字') && tap5[3].length <= 400, JSON.stringify(tap5?.slice(0, 4)));
    if (await page.evaluate(() => !document.getElementById('topbar').classList.contains('hidden'))) await page.evaluate(() => window.Reader.toggleBars());
    await page.evaluate(() => window.Reader.goTo(0, 0));
    await settle(page);

    // Tap on furigana: no lookup.
    const before = (await page.evaluate(() => window.calls.length));
    const rt = await page.evaluate(() => { const b = document.querySelector('#content rt').getBoundingClientRect(); return { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2 }; });
    const tapsBefore = await page.evaluate(() => window.calls.filter((c) => c[0] === 'tap').length);
    await page.mouse.click(rt.x, rt.y);
    const taps = await page.evaluate(() => window.calls.filter((c) => c[0] === 'tap').length);
    check(`${label}: tapping ruby does not look up`, taps === tapsBefore, `taps=${taps} before=${tapsBefore}`);
    // That tap toggled the bars instead; close them again.
    if (await page.evaluate(() => !document.getElementById('topbar').classList.contains('hidden'))) {
      await page.screenshot({ path: `${shots}/${label}-bars.png` });
      await page.evaluate(() => window.Reader.toggleBars());
    }

    // Selecting book text: the selection's text has no furigana, selection of ruby is off, a long press selects the sentence.
    const sel = await page.evaluate(() => {
      const R = window.Reader, c = R._state.chapters[0];
      const first = c.nodes.find((n) => n.data.startsWith('吾輩は'));
      const last = c.nodes.find((n) => n.data.startsWith('である'));
      const r = document.createRange();
      r.setStart(first, 0); r.setEnd(last, 3);
      const s = getSelection(); s.removeAllRanges(); s.addRange(r);
      const spanning = R.selectedText();
      const raw = s.toString();
      s.removeAllRanges();
      const info = JSON.parse((() => { s.addRange(r); return R.selectionInfo(); })());
      s.removeAllRanges();
      return { spanning, raw, empty: R.selectedText(), info,
        rtSelectable: getComputedStyle(document.querySelector('#content rt')).userSelect, textSelectable: getComputedStyle(document.getElementById('content')).userSelect,
        barSelectable: getComputedStyle(document.getElementById('topbar')).userSelect, bounds: R._sentenceBounds('吾輩は猫である。名前はまだ無い。', 3),
        quote: R._sentenceBounds('「行こう。」と彼は言った。', 7) };
    });
    check(`${label}: selectedText drops furigana across a ruby`, sel.spanning === '吾輩は猫である', JSON.stringify(sel.spanning));
    check(`${label}: selectedText is empty without a selection`, sel.empty === '');
    const selBefore = await page.evaluate(() => {
      const R = window.Reader, c = R._state.chapters[0];
      const node = c.nodes.find((n) => n.data.startsWith('どこで'));
      const s = getSelection(), r = document.createRange();
      r.setStart(node, 3); r.setEnd(node, 6);
      s.removeAllRanges(); s.addRange(r);
      const mid = JSON.parse(R.selectionInfo());
      const h = document.createRange(); h.setStart(c.nodes[0], 0); h.setEnd(c.nodes[0], 2);
      s.removeAllRanges(); s.addRange(h);
      const head = JSON.parse(R.selectionInfo());
      s.removeAllRanges();
      return { mid, head };
    });
    check(`${label}: selectionInfo.before holds the text before the selection`, selBefore.mid.before === '第一章\n吾輩は猫である。名前はまだ無い。\nどこで' && selBefore.head.before === '', JSON.stringify(selBefore));
    check(`${label}: selectionInfo has text and a box`, sel.info.text === '吾輩は猫である' && sel.info.right > sel.info.left && sel.info.bottom > sel.info.top, JSON.stringify(sel.info));
    check(`${label}: book text is selectable, furigana and bars are not`, /text/.test(sel.textSelectable) && sel.rtSelectable === 'none' && sel.barSelectable === 'none', JSON.stringify([sel.textSelectable, sel.rtSelectable, sel.barSelectable]));
    check(`${label}: sentence bounds follow Sentences.kt`, JSON.stringify(sel.bounds) === '[0,8]' && JSON.stringify(sel.quote) === '[6,13]', JSON.stringify([sel.bounds, sel.quote]));
    const word = await page.evaluate(async () => {
      const R = window.Reader, c = R._state.chapters[0];
      const node = c.nodes.find((n) => n.data === '猫');
      const pick = (n, a, b) => { const r = document.createRange(); r.setStart(n, a); r.setEnd(n, b); const s = getSelection(); s.removeAllRanges(); s.addRange(r); };
      const wait = () => new Promise((r) => setTimeout(r, 150));
      // Long press (contextmenu, then the word selection): expanded once to the sentence.
      document.getElementById('viewport').dispatchEvent(new Event('contextmenu', { bubbles: true }));
      pick(node, 0, 1);
      await wait();
      const expanded = R.selectedText();
      // A handle drag afterwards: not expanded again.
      const next = c.nodes.find((n) => n.data.startsWith('である'));
      pick(next, 0, 2);
      await wait();
      const dragged = R.selectedText();
      // Without a long press nothing is expanded.
      pick(node, 0, 1);
      await wait();
      const plain = R.selectedText();
      getSelection().removeAllRanges();
      return { expanded, dragged, plain };
    });
    check(`${label}: long press selects the whole sentence`, word.expanded === '吾輩は猫である。', JSON.stringify(word));
    const pause = await page.evaluate(async () => {
      const R = window.Reader, c = R._state.chapters[0];
      const p = document.createElement('p');
      p.textContent = 'それは……たしかに。そうか……　次は';
      document.getElementById('content').appendChild(p);
      const node = p.firstChild;
      const pick = (a, b) => { const r = document.createRange(); r.setStart(node, a); r.setEnd(node, b); const s = getSelection(); s.removeAllRanges(); s.addRange(r); };
      const wait = () => new Promise((r) => setTimeout(r, 150));
      document.getElementById('viewport').dispatchEvent(new Event('contextmenu', { bubbles: true }));
      pick(0, 3);
      await wait();
      const whole = R.selectedText();
      document.getElementById('viewport').dispatchEvent(new Event('contextmenu', { bubbles: true }));
      pick(11, 12);
      await wait();
      const second = R.selectedText();
      getSelection().removeAllRanges();
      const b = [R._sentenceBounds('それは……たしかに', 0), R._sentenceBounds('そうか……', 0), R._sentenceBounds('そうか……。次は', 0), R._sentenceBounds('待って……\n次', 0)];
      p.remove();
      return { whole, second, b };
    });
    check(`${label}: long press inside それは……たしかに selects the whole sentence`, pause.whole === 'それは……たしかに。', JSON.stringify(pause));
    check(`${label}: …… before whitespace ends a sentence, before a line break too`, pause.second === 'そうか……' && JSON.stringify(pause.b) === '[[0,9],[0,5],[0,6],[0,5]]', JSON.stringify(pause));
    check(`${label}: dragging the selection afterwards is not re-expanded`, word.dragged === 'であ' && word.plain === '猫', JSON.stringify(word));
    await page.evaluate(() => { const n = window.Reader._state.chapters[0].nodes.find((x) => x.data === '猫'); const r = document.createRange(); r.selectNodeContents(n); getSelection().addRange(r); });
    const tp = await charCenter(page, '名');
    await page.mouse.click(tp.x, tp.y);
    check(`${label}: a tap clears the selection`, await page.evaluate(() => getSelection().isCollapsed));
    if (await page.evaluate(() => !document.getElementById('topbar').classList.contains('hidden'))) await page.evaluate(() => window.Reader.toggleBars());

    // The counter follows the scroll frame by frame, not only once it stops.
    await page.evaluate(() => window.Reader.goTo(0, 0));
    await settle(page);
    const live = await page.evaluate(async () => {
      const v = document.getElementById('viewport'), el = document.getElementById('counter');
      const before = el.textContent;
      const t0 = performance.now();
      if (window.Reader._state.settings.vertical) v.scrollBy({ left: -v.clientWidth * 3, behavior: 'smooth' }); else v.scrollBy({ top: v.clientHeight * 3, behavior: 'smooth' });
      let changedAt = -1;
      while (performance.now() - t0 < 140) {
        await new Promise((r) => requestAnimationFrame(r));
        if (el.textContent !== before) { changedAt = Math.round(performance.now() - t0); break; }
      }
      const scrolling = !!document.getElementById('viewport').scrollLeft || !!v.scrollTop;
      return { before, after: el.textContent, changedAt, scrolling };
    });
    check(`${label}: counter changes during a smooth scroll, before the debounce`, live.changedAt >= 0 && live.scrolling, JSON.stringify(live));
    await page.waitForTimeout(900);
    const cl = await counter(page);
    check(`${label}: counter after the scroll equals the plain count`, cl.explored === (await slowExplored(page)), `${cl.text} vs ${await slowExplored(page)}`);

    await page.evaluate(() => window.Reader.goTo(0, 0));
    await settle(page);

    // Page forward until the chapter changes; offsets must grow monotonically.
    let last = -1, monotonic = true, pages = 0;
    while ((await page.evaluate(() => window.Reader._state.chapter)) === 0 && pages < 60) {
      const o = await offsetNow(page);
      if (o <= last) monotonic = false;
      last = o;
      await page.evaluate(() => window.Reader.next());
      await page.waitForTimeout(30);
      pages++;
    }
    check(`${label}: paging moves forward through chapter 1`, monotonic && pages > 1, `pages=${pages}`);
    check(`${label}: next past chapter 1's end continues into chapter 2 in the same document`,
      (await page.evaluate(() => window.Reader._state.chapter)) === 1 && await page.evaluate(() => document.querySelector('.ttu-chapter').dataset.mark === 'kept'));
    const c1 = await counter(page);
    check(`${label}: counter explored grows with paging`, c1.ok && c1.explored > c0.explored && c1.total === c0.total && c1.pct > 0, `${c0.text} -> ${c1.text}`);
    await page.evaluate(() => window.Reader.prev());
    await settle(page);
    check(`${label}: prev from chapter 2's start returns to chapter 1's end`,
      (await page.evaluate(() => window.Reader._state.chapter)) === 0 && (await offsetNow(page)) > 300);
    const c2 = await counter(page);
    check(`${label}: counter explored shrinks when paging back`, c2.explored < c1.explored, `${c1.text} -> ${c2.text}`);

    // Plain scrolling (a swipe), not next(): from the last screen of chapter 1 one more screen shows chapter 2's text.
    const swipe = await page.evaluate(async () => {
      const R = window.Reader, v = document.getElementById('viewport');
      const ch = R._state.chapters;
      R.goTo(0, ch[0].text.length);
      await new Promise((r) => setTimeout(r, 100));
      const startedIn = R._firstVisibleOffset().chapter;
      // Half a screen on: chapter 1's tail has left the start edge and chapter 2 (short in this book) fills the screen.
      if (R._state.settings.vertical) v.scrollBy({ left: -v.clientWidth / 2, behavior: 'instant' }); else v.scrollBy({ top: v.clientHeight / 2, behavior: 'instant' });
      await new Promise((r) => setTimeout(r, 300));
      const pos = R._firstVisibleOffset();
      const el = ch[1].el.getBoundingClientRect();
      return { startedIn, pos, chapter2Visible: el.right > 0 && el.left < innerWidth && el.bottom > 0 && el.top < innerHeight,
        bar: document.getElementById('chapter-title').textContent };
    });
    check(`${label}: scrolling past chapter 1's last screen shows chapter 2's text`,
      swipe.startedIn === 0 && swipe.pos.chapter === 1 && swipe.chapter2Visible && swipe.bar === '第二章', JSON.stringify(swipe));
    await page.evaluate(() => window.Reader.goTo(0, 600));
    await settle(page);

    // Auto bookmark: not straight away, then once the page has been left alone (1 s here).
    const n0 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.evaluate(() => window.Reader.next());
    await page.waitForTimeout(300);
    const n1 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.waitForTimeout(1000);
    const prog = await lastCall(page, 'progress');
    const here = await offsetNow(page);
    const chapterNow = await page.evaluate(() => window.Reader._state.chapter);
    check(`${label}: auto bookmark waits, then saves the page`, n1 === n0 && prog && prog[1] === chapterNow && prog[2] === here && prog[3] > 0,
      `before=${n1 - n0} ${JSON.stringify(prog)} here=${here}`);
    check(`${label}: bookmark button shows the page is bookmarked`, await page.evaluate(() => document.getElementById('bookmark-btn').classList.contains('set')));
    // Paging back before the timer fires and leaving: the app's onPause flush saves it.
    await page.evaluate(() => window.Reader.prev());
    await page.evaluate(() => window.Reader.flushAutoBookmark());
    const flushed = await lastCall(page, 'progress');
    check(`${label}: pending auto bookmark is flushed on pause`, flushed[2] === (await offsetNow(page)) && flushed[2] !== prog[2]);
    await page.evaluate(() => window.Reader.next());
    // The app is told the place the pending auto bookmark would save, so it can save it on leaving.
    await page.waitForTimeout(300);
    const pend = await page.evaluate(() => window.pend);
    const hereP = await offsetNow(page);
    const chP = await page.evaluate(() => window.Reader._state.chapter);
    check(`${label}: app is told the pending place after a move`, pend && pend[0] === chP && pend[1] === hereP && pend[2] > 0 && pend[2] <= 1, JSON.stringify(pend));
    await page.waitForTimeout(1300);
    check(`${label}: pending place is cleared once the bookmark fires`, (await page.evaluate(() => window.pend)) === null && (await lastCall(page, 'progress'))[2] === hereP);
    await page.evaluate(() => window.Reader.prev());
    await page.waitForTimeout(300);
    check(`${label}: a new move reports a pending place again`, (await page.evaluate(() => window.pend)) !== null);
    await page.evaluate(() => { window.Reader.toggleBars(); document.getElementById('bookmark-btn').click(); window.Reader.toggleBars(); });
    check(`${label}: the 栞 button leaves nothing pending`, (await page.evaluate(() => window.pend)) === null);
    // A reader who leaves mid-scroll (before the page settles) has already been reported.
    await page.evaluate(() => {
      window.pend = null;
      const v = document.getElementById('viewport');
      v.dispatchEvent(new Event('touchstart')); // the reader's finger, so the scroll counts as theirs
      if (window.Reader._state.settings.vertical) v.scrollBy({ left: -120, behavior: 'instant' }); else v.scrollBy({ top: 120, behavior: 'instant' });
    });
    await page.waitForTimeout(80);
    check(`${label}: the pending place is reported while still scrolling`, (await page.evaluate(() => window.pend)) !== null);
    await page.waitForTimeout(300);
    await page.evaluate(() => window.Reader.next());

    // Switch to horizontal keeps the place (within a line or two).
    const keepPos = await fvo(page);
    const keep = keepPos.offset;
    await page.evaluate(() => window.Reader.toggleBars());
    await page.click('#settings-btn');
    await page.screenshot({ path: `${shots}/${label}-settings.png` });
    await page.click('[data-act=horizontal]');
    await settle(page);
    const afterPos = await fvo(page);
    check(`${label}: direction change keeps the place`, afterPos.chapter === keepPos.chapter && Math.abs(afterPos.offset - keep) < 80, `${JSON.stringify(keepPos)} -> ${JSON.stringify(afterPos)}`);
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
    check(`${label}: contents scrolls to chapter 3 without reloading`, (await page.evaluate(() => window.Reader._state.chapter)) === 2 &&
      await page.evaluate(() => document.querySelector('.ttu-chapter').dataset.mark === 'kept'));
    // Chapter buttons scroll too.
    await page.evaluate(() => window.Reader.toggleBars());
    await page.click('#prev-ch');
    await settle(page);
    check(`${label}: 前章 scrolls to chapter 2's start`, (await page.evaluate(() => window.Reader._state.chapter)) === 1 && (await offsetNow(page)) <= 2, JSON.stringify(await fvo(page)));
    await page.click('#next-ch');
    await settle(page);
    check(`${label}: 次章 scrolls to chapter 3's start`, (await page.evaluate(() => window.Reader._state.chapter)) === 2 && (await page.evaluate(() => document.getElementById('progress').textContent)) === '3 / 3');
    await page.evaluate(() => window.Reader.toggleBars());

    // End of book: the last screen has the counter near 100% and next() says so.
    await page.evaluate(() => window.Reader.goTo(2, 1e9));
    await settle(page);
    for (let i = 0; i < 3; i++) await page.evaluate(() => window.Reader.next());
    const cEnd = await counter(page);
    check(`${label}: end of book flashes a message and the counter is near 100%`, cEnd.pct > 80 &&
      (await page.evaluate(() => { const m = document.getElementById('message'); return !m.classList.contains('hidden') && m.textContent === 'End of book'; })), cEnd.text);

    // In-book link follows to its chapter.
    await page.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme: 'dark' } }));
    await settle(page);
    const linkPos = await page.evaluate(() => { const a = document.querySelector('#content a'); a.scrollIntoView(); const b = a.getBoundingClientRect(); return { x: b.left + 2, y: b.top + 2 }; });
    // Links are text too: a tap on their text looks the word up, so follow via a tap just outside the glyph box.
    await page.evaluate(() => { const a = document.querySelector('#content a'); a.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: -100, clientY: -100 })); });
    await settle(page);
    check(`${label}: internal link opens its chapter`, (await page.evaluate(() => window.Reader._state.chapter)) === 1);

    // Auto bookmark off: paging never saves; the 栞 button does, at once.
    await page.evaluate(() => window.Reader.next());
    await page.waitForTimeout(250);
    const pendBeforeOff = await page.evaluate(() => window.pend);
    await page.evaluate(() => { window.Reader.toggleBars(); document.getElementById('settings-btn').click(); document.querySelector('[data-act=auto-off]').click(); window.Reader.back(); window.Reader.toggleBars(); });
    const m0 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    const pc0 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'pending').length);
    await page.evaluate(() => window.Reader.next());
    await page.waitForTimeout(1300);
    check(`${label}: auto bookmark off: switching it off cleared the pending place and moves report none`,
      pendBeforeOff !== null && (await page.evaluate(() => window.pend)) === null && (await page.evaluate((n) => window.calls.filter((c) => c[0] === 'pending').length === n, pc0)));
    const m1 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    await page.evaluate(() => { window.Reader.toggleBars(); document.getElementById('bookmark-btn').click(); });
    const m2 = await page.evaluate(() => window.calls.filter((c) => c[0] === 'progress').length);
    const saved = JSON.parse((await lastCall(page, 'settings'))[1]);
    check(`${label}: auto bookmark off saves only on 栞`, m1 === m0 && m2 === m0 + 1 && saved.autoBookmark === false, `${m0} ${m1} ${m2}`);
    await page.evaluate(() => window.Reader.toggleBars());

    // Restore a saved position: (chapter 2, offset 150) of this 3-chapter book is the 2nd chapter's own text.
    const fresh = await open(browser, size);
    const charVisible = (p, ch, off) => p.evaluate(([ch, off]) => {
      const R = window.Reader, c = R._state.chapters[ch];
      let node = null, o = 0;
      for (const n of c.nodes) { const s = c.offs.get(n); if (off <= s + n.data.length) { node = n; o = off - s; break; } }
      const r = document.createRange(); r.setStart(node, o); r.setEnd(node, Math.min(node.data.length, o + 1));
      const b = r.getBoundingClientRect();
      return b.right > 0 && b.left < innerWidth && b.bottom > 0 && b.top < innerHeight;
    }, [ch, off]);
    await fresh.evaluate((c) => window.Reader.init(c), config({ chapter: 1, offset: 150 }));
    await settle(fresh);
    const r1 = await fresh.evaluate(() => window.Reader._firstVisibleOffset());
    {
      const cr = await fresh.evaluate(() => document.getElementById('counter').textContent);
      const m = /^(\d+) /.exec(cr);
      check(`${label}: counter for a restored bookmark equals the plain count`, m && +m[1] === (await slowExplored(fresh)) && +m[1] > 0, `${cr} vs ${await slowExplored(fresh)}`);
    }
    check(`${label}: bookmark (chapter 2, offset 150) restores to chapter 2's text`, r1.chapter === 1 && Math.abs(r1.offset - 150) < 60 &&
      (await charVisible(fresh, 1, 150)) && (await fresh.evaluate(() => document.getElementById('chapter-title').textContent)) === '第二章', JSON.stringify(r1));
    await fresh.evaluate((c) => window.Reader.init(c), config({ chapter: 2, offset: 900 }));
    await settle(fresh);
    const restored = await fresh.evaluate(() => window.Reader._firstVisibleOffset());
    // Near the end of the book the page cannot scroll further, so it may show from earlier than the target.
    const clampedAtEnd = await fresh.evaluate(() => { const v = document.getElementById('viewport'); return Math.abs(v.scrollLeft) >= v.scrollWidth - v.clientWidth - 2; });
    check(`${label}: saved position restores`, restored.chapter === 2 && (await charVisible(fresh, 2, 900)) &&
      (Math.abs(restored.offset - 900) < 80 || (clampedAtEnd && restored.offset < 900)), `${JSON.stringify(restored)} clampedAtEnd=${clampedAtEnd}`);
    // And mid-chapter, exactly (within a line).
    await fresh.evaluate((c) => window.Reader.init(c), config({ chapter: 0, offset: 700 }));
    await settle(fresh);
    const mid = await fresh.evaluate(() => window.Reader._firstVisibleOffset());
    check(`${label}: mid-chapter position restores`, mid.chapter === 0 && Math.abs(mid.offset - 700) < 60, JSON.stringify(mid));
    await fresh.screenshot({ path: `${shots}/${label}-restored.png` });
    await fresh.close();
    await page.close();
  }
  await browser.close();
  for (const r of results) console.log(r.join('  '));
  process.exit(results.some((r) => r[0] === 'FAIL') ? 1 : 0);
})();
