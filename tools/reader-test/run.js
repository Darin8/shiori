// Drives the Shiori reader in Chromium with a fake ShioriBridge. Args: <assetsDir> <bookDir> <shotsDir>
const { chromium } = require('playwright');
const fs = require('fs');
const path = require('path');
const [assets, bookDir, shots] = process.argv.slice(2);
const types = { '.html': 'text/html', '.css': 'text/css', '.js': 'application/javascript', '.xhtml': 'application/xhtml+xml', '.ttf': 'font/ttf' };
const results = [];
const check = (name, ok, detail = '') => { results.push([ok ? 'PASS' : 'FAIL', name, detail]); };

async function open(browser, size) {
  const page = await browser.newPage({ viewport: size, deviceScaleFactor: 1 });
  page.on('pageerror', (e) => results.push(['FAIL', 'page error', e.message]));
  page.on('console', (m) => { if (m.type() === 'error') results.push(['FAIL', 'console error', m.text()]); });
  await page.route('https://appassets.shiori/**', (r) => {
    const rel = decodeURIComponent(new URL(r.request().url()).pathname);
    // The app serves its font at /res/font (from res/font, next to the assets directory); the page asks for it by @font-face.
    const p = rel.startsWith('/res/font/') ? path.join(assets, '..', rel) : path.join(assets, rel);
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
      bars: (on) => window.calls.push(['bars', on]),
      haptic: () => window.calls.push(['haptic']),
      picking: (on) => window.calls.push(['picking', on]),
      translateWith: (t) => window.calls.push(['translateWith', t]),
      explainGrammar: (t, b) => window.calls.push(['explainGrammar', t, b]),
      copyText: (t) => window.calls.push(['copyText', t]),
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

/** The reader's chrome: theme System, the bottom sheets, the auto bookmark switch, the one-time hint, the mirrored bottom bar, the pick bar. */
async function chromeTests(browser, label, size) {
  const hid = (page, id) => page.evaluate((i) => document.getElementById(i).classList.contains('hidden'), id);
  const bodyClass = (page) => page.evaluate(() => document.body.className);
  const waitHidden = (page, id) => page.waitForFunction((i) => document.getElementById(i).classList.contains('hidden'), id, { timeout: 2000 }).then(() => true, () => false);
  const longPress = async (page, pt) => { await page.mouse.move(pt.x, pt.y); await page.mouse.down(); await page.waitForTimeout(500); await page.mouse.up(); };
  const t = `${label} chrome`;

  // Theme System resolves from the phone's mode, both ways; fixed themes ignore it.
  for (const [systemDark, theme, want] of [[true, 'system', 'dark'], [false, 'system', 'light'], [true, 'light', 'light'], [false, 'dark', 'dark']]) {
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), config({ systemDark, settings: { vertical: true, fontSize: 24, theme, hintShown: true } }));
    await settle(p);
    const cls = await bodyClass(p);
    const bg = await p.evaluate(() => getComputedStyle(document.body).backgroundColor);
    check(`${t}: theme ${theme} with systemDark=${systemDark} is ${want}`, cls.split(' ').includes(want) && !cls.split(' ').includes(want === 'dark' ? 'light' : 'dark') &&
      bg === (want === 'dark' ? 'rgb(21, 23, 28)' : 'rgb(248, 249, 252)'), `${cls} ${bg}`);
    await p.close();
  }
  {
    // The default for new installs is System, and the setting is saved as such.
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), { ...config({ systemDark: false }), settings: { vertical: true } });
    await settle(p);
    check(`${t}: new installs default to theme System`, (await p.evaluate(() => window.Reader._state.settings.theme)) === 'system' && (await bodyClass(p)).includes('light'));
    await p.evaluate(() => { window.Reader.toggleBars(); document.getElementById('settings-btn').click(); });
    await p.waitForTimeout(400);
    const pressed = await p.evaluate(() => Array.from(document.querySelectorAll('#settings [data-on=system],#settings [data-on=dark],#settings [data-on=light]')).map((b) => b.getAttribute('aria-pressed')).join());
    check(`${t}: the Theme segmented button marks System`, pressed === 'true,false,false', pressed);
    await p.click('[data-act=dark]');
    check(`${t}: choosing Dark applies it whatever the phone says and saves it`, (await bodyClass(p)).includes('dark') && JSON.parse((await lastCall(p, 'settings'))[1]).theme === 'dark');
    await p.click('[data-act=system]');
    check(`${t}: choosing System again follows the phone`, (await bodyClass(p)).includes('light') && JSON.parse((await lastCall(p, 'settings'))[1]).theme === 'system');
    await p.close();
  }

  // Bottom sheets: settings and contents open, close by scrim, Escape, back and a drag, and focus goes in and back out.
  for (const theme of ['dark', 'light']) {
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme, hintShown: true } }));
    await settle(p);
    await p.evaluate(() => window.Reader.toggleBars());
    await p.waitForTimeout(100);
    await p.screenshot({ path: `${shots}/chrome-${label}-${theme}-bars.png` });

    if (theme === 'dark') {
      const bars = await p.evaluate(() => {
        const r = (id) => document.getElementById(id).getBoundingClientRect();
        const cs = (id) => getComputedStyle(document.getElementById(id));
        const btns = ['back', 'toc-btn', 'bookmark-btn', 'settings-btn', 'prev-ch', 'next-ch'].map((id) => [r(id).width, r(id).height]);
        return { top: r('topbar').height, bottom: r('bottombar').height, btns, bg: cs('topbar').backgroundColor, rootSc: getComputedStyle(document.body).getPropertyValue('--surface-container').trim(),
          labels: ['back', 'toc-btn', 'bookmark-btn', 'settings-btn', 'prev-ch', 'next-ch'].map((id) => document.getElementById(id).getAttribute('aria-label')),
          title: cs('book-title').fontSize + '/' + cs('book-title').lineHeight + '/' + cs('book-title').fontWeight, chap: cs('chapter-title').fontSize + '/' + cs('chapter-title').lineHeight,
          prog: cs('progress').fontSize, border: cs('topbar').borderTopWidth + cs('topbar').borderBottomWidth, svgs: document.querySelectorAll('#topbar svg').length };
      });
      check(`${t}: bars are 64px, icon buttons are 48px targets with labels`, bars.top === 64 && bars.bottom === 64 && bars.btns.every(([w, h]) => w === 48 && h === 48) && bars.labels.every(Boolean), JSON.stringify(bars));
      check(`${t}: bars use the surface-container role and the title type`, bars.bg === 'rgb(31, 35, 43)' && bars.title === '16px/24px/500' && bars.chap === '12px/16px' && bars.prog === '14px' && bars.border === '0px0px', JSON.stringify(bars));
    }

    // Settings sheet.
    await p.click('#settings-btn');
    await p.waitForTimeout(450);
    const geo = await p.evaluate(() => {
      const pn = document.querySelector('#settings .panel').getBoundingClientRect();
      const cs = getComputedStyle(document.querySelector('#settings .panel'));
      const sc = getComputedStyle(document.getElementById('settings'), '::before');
      return { bottom: Math.round(pn.bottom - innerHeight), w: Math.round(pn.width), vw: innerWidth, left: Math.round(pn.left), r: cs.borderTopLeftRadius, bg: cs.backgroundColor,
        scrim: sc.backgroundColor, op: sc.opacity, h: pn.height, ih: innerHeight, focus: document.activeElement && document.activeElement.dataset.act,
        modal: document.getElementById('settings').getAttribute('aria-modal') };
    });
    check(`${t} (${theme}): settings is a bottom sheet, anchored at the bottom, capped at 640px, 28px corners, scrim`, geo.bottom === 0 && geo.w === Math.min(640, geo.vw) && geo.r === '28px' &&
      geo.h <= geo.ih * 0.8 + 1 && /(rgba\(0, 0, 0, 0\.32\)|srgb 0 0 0 \/ 0\.32)/.test(geo.scrim) && geo.op === '1' && geo.modal === 'true', JSON.stringify(geo));
    check(`${t} (${theme}): opening the sheet focuses its first control`, geo.focus === 'size-', JSON.stringify(geo.focus));
    await p.screenshot({ path: `${shots}/chrome-${label}-${theme}-settings.png` });

    if (theme === 'dark') {
      const ui = await p.evaluate(() => {
        const q = (s) => document.querySelector(s), cs = (e) => getComputedStyle(e), r = (e) => e.getBoundingClientRect();
        const sw = q('#auto-switch');
        const rows = Array.from(document.querySelectorAll('#settings .row')).map((e) => r(e).height);
        return {
          swW: r(sw).width, swH: r(sw).height, swHit: Math.round(r(sw).height + 16), rows, segH: r(q('#settings .seg')).height,
          segs: Array.from(document.querySelectorAll('#settings .seg')).map((g) => Array.from(g.children).map((b) => b.textContent.trim()).join('|')),
          stepper: Array.from(document.querySelectorAll('#settings .ctl .icon-btn')).map((b) => b.getAttribute('aria-label') + ':' + r(b).width + 'x' + r(b).height),
          vals: [q('#size-val').textContent, q('#line-val').textContent, q('#time-val').textContent],
          selBg: cs(q('#settings .seg .on')).backgroundColor, tips: q('.tips').textContent.replace(/\s+/g, ' ').trim(),
          fonts: cs(q('#settings .panel')).fontFamily, handle: [r(q('#settings .handle')).width, r(q('#settings .handle')).height],
          scroll: q('#settings .sheet-body').scrollHeight, client: q('#settings .sheet-body').clientHeight,
        };
      });
      check(`${t}: settings rows are at least 56px, segmented buttons 40px, switch 52x32`, ui.rows.every((h) => h >= 56) && ui.segH === 40 && ui.swW === 52 && ui.swH === 32, JSON.stringify(ui));
      check(`${t}: settings labels are English and the segments are Vertical|Horizontal, Mincho|Gothic, System|Dark|Light`,
        ui.segs.join(' / ') === 'Vertical|Horizontal / Mincho|Gothic / System|Dark|Light', JSON.stringify(ui.segs));
      check(`${t}: steppers have labelled 48px buttons and values with units`, ui.stepper.length === 6 && ui.stepper.every((x) => x.endsWith(':48x48')) && ui.vals.join() === '24 px,1.65,3 s', JSON.stringify([ui.stepper, ui.vals]));
      check(`${t}: the selected segment uses secondary-container`, ui.selBg === 'rgb(46, 53, 66)', ui.selBg);
      check(`${t}: the drag handle is 32x4`, ui.handle.join('x') === '32x4', ui.handle.join('x'));
      check(`${t}: settings has a How to read section with the three tips`, /How to read/.test(ui.tips) && /Tap a word to look it up/.test(ui.tips) && /Long-press a sentence to pick sentences to translate/.test(ui.tips) && /Tap empty space on the page to show or hide the bars/.test(ui.tips), ui.tips);
    }

    // Auto bookmark switch.
    const sw0 = await p.evaluate(() => document.getElementById('auto-switch').getAttribute('aria-checked'));
    const rowVisible0 = !(await hid(p, 'auto-time-row'));
    await p.click('#auto-switch');
    const sw1 = await p.evaluate(() => ({ c: document.getElementById('auto-switch').getAttribute('aria-checked'), role: document.getElementById('auto-switch').getAttribute('role'), auto: window.Reader._state.settings.autoBookmark }));
    const rowVisible1 = !(await hid(p, 'auto-time-row'));
    check(`${t} (${theme}): the auto bookmark switch turns off (aria-checked, setting, saved, Bookmark after hidden)`, sw0 === 'true' && rowVisible0 && sw1.c === 'false' && sw1.role === 'switch' && sw1.auto === false && !rowVisible1 &&
      JSON.parse((await lastCall(p, 'settings'))[1]).autoBookmark === false, JSON.stringify([sw0, sw1, rowVisible1]));
    await p.keyboard.press('Space');
    const sw2 = await p.evaluate(() => document.getElementById('auto-switch').getAttribute('aria-checked'));
    check(`${t} (${theme}): the switch turns on again from the keyboard`, sw2 === 'true' && (await p.evaluate(() => window.Reader._state.settings.autoBookmark)) === true && !(await hid(p, 'auto-time-row')), sw2);

    // Closing: scrim, Escape, app back, drag.
    const closes = {};
    const reopen = async () => { await p.click('#settings-btn'); await p.waitForTimeout(400); };
    await p.mouse.click(size.width / 2, 20);
    closes.scrim = await waitHidden(p, 'settings');
    closes.scrimFocus = await p.evaluate(() => document.activeElement.id);
    await reopen();
    await p.keyboard.press('Escape');
    closes.escape = await waitHidden(p, 'settings');
    await reopen();
    await p.evaluate(() => window.Reader.back());
    closes.back = await waitHidden(p, 'settings');
    await reopen();
    const hd = await p.evaluate(() => { const r = document.querySelector('#settings .handle').getBoundingClientRect(); return { x: r.left + r.width / 2, y: r.top + 2 }; });
    await p.mouse.move(hd.x, hd.y); await p.mouse.down(); await p.mouse.move(hd.x, hd.y + 40, { steps: 4 });
    const mid = await p.evaluate(() => document.querySelector('#settings .panel').style.transform);
    await p.mouse.move(hd.x, hd.y + 200, { steps: 6 }); await p.mouse.up();
    closes.drag = await waitHidden(p, 'settings');
    await reopen();
    await p.mouse.move(hd.x, hd.y); await p.mouse.down(); await p.mouse.move(hd.x, hd.y + 20, { steps: 3 }); await p.waitForTimeout(300); await p.mouse.up();
    await p.waitForTimeout(400);
    closes.smallDragStays = !(await hid(p, 'settings')) && (await p.evaluate(() => document.querySelector('#settings .panel').style.transform)) === '';
    await p.evaluate(() => window.Reader.back());
    await waitHidden(p, 'settings');
    check(`${t} (${theme}): the settings sheet closes on scrim tap, Escape, back and a drag (a short drag keeps it open)`,
      closes.scrim && closes.escape && closes.back && closes.drag && closes.smallDragStays && /translateY\(4\dpx\)/.test(mid), JSON.stringify({ ...closes, mid }));
    check(`${t} (${theme}): closing the sheet returns focus to the button that opened it`, closes.scrimFocus === 'settings-btn', closes.scrimFocus);

    // Contents sheet.
    await p.evaluate(() => window.Reader.goTo(1, 0));
    await settle(p);
    await p.click('#toc-btn');
    await p.waitForTimeout(450);
    const toc = await p.evaluate(() => {
      const list = document.getElementById('toc-list'), cur = list.querySelector('.current'), items = Array.from(list.children);
      const cs = getComputedStyle(cur), pn = document.querySelector('#toc .panel').getBoundingClientRect();
      return { n: items.length, minH: Math.min(...items.map((b) => b.getBoundingClientRect().height)), cur: cur.textContent, bg: cs.backgroundColor, w: cs.fontWeight, fs: cs.fontSize,
        focus: document.activeElement === cur, h: pn.height, ih: innerHeight, title: document.getElementById('toc-title').textContent, bottom: Math.round(pn.bottom - innerHeight) };
    });
    check(`${t} (${theme}): contents is a sheet with 56px rows, the current chapter highlighted and focused`, toc.n === 3 && toc.minH >= 56 && toc.cur === '第二章' && toc.bg === (theme === 'dark' ? 'rgb(46, 53, 66)' : 'rgb(218, 226, 245)') &&
      toc.w === '500' && toc.fs === '16px' && toc.focus && toc.title === 'Contents' && toc.bottom === 0 && toc.h <= toc.ih * 0.85 + 1, JSON.stringify(toc));
    await p.screenshot({ path: `${shots}/chrome-${label}-${theme}-toc.png` });
    await p.evaluate(() => window.Reader.back());
    await waitHidden(p, 'toc');
    check(`${t} (${theme}): contents closes on back and focus returns to its button`, (await p.evaluate(() => document.activeElement.id)) === 'toc-btn');
    await p.close();
  }

  // The bottom bar mirrors in vertical mode and the buttons keep working.
  {
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme: 'dark', hintShown: true } }));
    await settle(p);
    await p.evaluate(() => window.Reader.toggleBars());
    const pos = () => p.evaluate(() => {
      const x = (id) => { const r = document.getElementById(id).getBoundingClientRect(); return (r.left + r.right) / 2; };
      return { prev: x('prev-ch'), next: x('next-ch'), prog: x('progress'), flip: getComputedStyle(document.querySelector('#prev-ch svg')).transform };
    });
    const v = await pos();
    check(`${t}: vertical mode puts next chapter on the left and mirrors the icons`, v.next < v.prog && v.prog < v.prev && v.flip === 'matrix(-1, 0, 0, 1, 0, 0)', JSON.stringify(v));
    await p.screenshot({ path: `${shots}/chrome-${label}-vertical-bottombar.png`, clip: { x: 0, y: size.height - 80, width: size.width, height: 80 } });
    await p.evaluate(() => { document.getElementById('settings-btn').click(); });
    await p.waitForTimeout(400);
    await p.click('[data-act=horizontal]');
    await p.evaluate(() => window.Reader.back());
    await p.waitForTimeout(300);
    const h = await pos();
    check(`${t}: horizontal mode puts previous chapter on the left, icons unmirrored`, h.prev < h.prog && h.prog < h.next && h.flip === 'none', JSON.stringify(h));
    await p.close();
  }

  // The hint: shown the first time, saved, and not again (same page, new page with the saved flag).
  {
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme: 'dark' } }));
    await settle(p);
    const m = await p.evaluate(() => { const e = document.getElementById('message'), cs = getComputedStyle(e), r = e.getBoundingClientRect(); return { shown: !e.classList.contains('hidden'), text: e.textContent, role: e.getAttribute('role'),
      bg: cs.backgroundColor, color: cs.color, fs: cs.fontSize, radius: cs.borderRadius, minH: r.height, centre: Math.round((r.left + r.right) / 2), vw: innerWidth, w: r.width, bottom: Math.round(innerHeight - r.bottom) }; });
    check(`${t}: the first open shows the tips as a snackbar, and saves hintShown`, m.shown && m.text === 'Tap a word to look it up. Long-press a sentence to pick sentences to translate.' &&
      JSON.parse((await lastCall(p, 'settings'))[1]).hintShown === true, JSON.stringify(m));
    check(`${t}: the snackbar is inverse-surface, 14px, 4px radius, 48px+, centred, max 560px, role=status`, m.role === 'status' && m.bg === 'rgb(233, 236, 242)' && m.fs === '14px' && m.radius === '4px' &&
      m.minH >= 48 && Math.abs(m.centre - m.vw / 2) <= 1 && m.w <= 560 && m.bottom >= 64, JSON.stringify(m));
    await p.screenshot({ path: `${shots}/chrome-${label}-hint.png` });
    const settingsCalls = await p.evaluate(() => window.calls.filter((c) => c[0] === 'settings').length);
    await p.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme: 'dark' } }));
    await settle(p);
    check(`${t}: the hint does not come back when the book is opened again`, (await hid(p, 'message')) && (await p.evaluate(() => window.calls.filter((c) => c[0] === 'settings').length)) === settingsCalls);
    await p.waitForTimeout(6000);
    check(`${t}: a shown hint goes away by itself`, await hid(p, 'message'));
    await p.close();
    const q = await open(browser, size);
    await q.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme: 'dark', hintShown: true } }));
    await settle(q);
    check(`${t}: no hint when the saved settings say it was shown`, await hid(q, 'message'));
    await q.close();
  }

  // The pick bar, in both themes.
  for (const theme of ['dark', 'light']) {
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), config({ settings: { vertical: true, fontSize: 24, theme, hintShown: true } }));
    await settle(p);
    await longPress(p, await charCenter(p, '猫'));
    await p.waitForTimeout(100);
    const pb = await p.evaluate(() => {
      const bar = document.getElementById('pickbar'), cs = getComputedStyle(bar), r = bar.getBoundingClientRect();
      const kids = Array.from(bar.children).map((e) => e.id + ':' + Math.round(e.getBoundingClientRect().width));
      return { radius: cs.borderTopLeftRadius, bg: cs.backgroundColor, shadow: cs.boxShadow, labels: ['pick-translate', 'pick-grammar', 'pick-copy'].map((i) => document.getElementById(i).getAttribute('aria-label')),
        icons: ['pick-translate', 'pick-grammar', 'pick-copy', 'pick-close'].map((i) => document.querySelectorAll('#' + i + ' svg').length), close: document.getElementById('pick-close').getAttribute('aria-label'),
        right: r.right <= innerWidth && r.left >= 0, h: r.height, kids, count: document.getElementById('pick-count').textContent };
    });
    check(`${t} (${theme}): pick bar is a pill toolbar with Translate, Grammar and Copy buttons and a Close icon, inside the window`, pb.radius === '9999px' && pb.bg === (theme === 'dark' ? 'rgb(34, 38, 47)' : 'rgb(230, 232, 238)') &&
      /rgba\(0, 0, 0, 0\.3\)/.test(pb.shadow) && pb.labels.join() === 'Translate,Explain grammar,Copy' && pb.icons.join() === '1,1,1,1' && pb.close === 'Stop picking' && pb.right && pb.count === '1 sentence', JSON.stringify(pb));
    await p.screenshot({ path: `${shots}/chrome-${label}-${theme}-pickbar.png` });
    await p.close();
  }
}


/** The bookmark marker: where it sits, that it is not book text, that it follows reflows. */
async function markerTests(browser, label, size) {
  /** The marker's geometry against the bookmarked character, and every text line box in the book. */
  const geo = (p) => p.evaluate(() => {
    const R = window.Reader, st = R._state, b = st.bookmark, c = st.chapters[b.chapter];
    const m = document.getElementById('bookmark-marker');
    const mr = m.getBoundingClientRect();
    // The first drawn character at or after the bookmark offset.
    let ch = null;
    outer: for (const n of c.nodes) {
      const o = c.offs.get(n);
      if (b.offset >= o + n.data.length) continue;
      for (let k = Math.max(0, b.offset - o); k < n.data.length; k++) {
        const r = document.createRange(); r.setStart(n, k); r.setEnd(n, k + 1);
        const x = r.getBoundingClientRect();
        if (x.width || x.height) { ch = x; break outer; }
      }
    }
    const content = document.getElementById('content');
    const box = content.getBoundingClientRect(), cs = getComputedStyle(content);
    // Overlap with text: any client rect of any counted text node that meets the marker.
    let overlaps = 0;
    for (const chap of st.chapters) for (const n of chap.nodes) {
      const r = document.createRange(); r.selectNodeContents(n);
      for (const q of r.getClientRects()) {
        if (q.right > mr.left + 0.5 && q.left < mr.right - 0.5 && q.bottom > mr.top + 0.5 && q.top < mr.bottom - 0.5) overlaps++;
      }
    }
    return { hidden: m.classList.contains('hidden'), vertical: st.settings.vertical, m: { l: mr.left, t: mr.top, r: mr.right, b: mr.bottom, w: mr.width },
      ch: ch && { l: ch.left, t: ch.top, r: ch.right, b: ch.bottom }, textTop: box.top + parseFloat(cs.paddingTop), textLeft: box.left + parseFloat(cs.paddingLeft),
      overlaps, bm: b, vw: innerWidth, vh: innerHeight };
  });
  /** Whether the marker sits where it should: centred on the column above its top margin edge, or on the line left of the text edge. */
  const placed = (g) => {
    if (g.hidden || !g.ch) return false;
    const mcx = (g.m.l + g.m.r) / 2, mcy = (g.m.t + g.m.b) / 2;
    if (g.vertical) return Math.abs(mcx - (g.ch.l + g.ch.r) / 2) <= 3 && g.m.b <= g.textTop + 0.5 && g.m.b >= g.textTop - 8 && g.m.w >= 10 && g.m.w <= 20;
    return Math.abs(mcy - (g.ch.t + g.ch.b) / 2) <= 3 && g.m.r <= g.textLeft + 0.5 && g.m.r >= g.textLeft - 8 && g.m.w >= 10 && g.m.w <= 20;
  };
  const wait = (p) => p.waitForTimeout(250);
  const clickAct = (p, act) => p.evaluate((a) => document.querySelector(`#settings [data-act="${a}"]`).click(), act);

  for (const vertical of [true, false]) {
    const dir = vertical ? 'vertical' : 'horizontal';
    const t = `${label} ${dir} marker`;
    const p = await open(browser, size);
    // Hidden while the book loads.
    const duringLoad = await p.evaluate((c) => { window.Reader.init(c); return document.getElementById('bookmark-marker').classList.contains('hidden'); },
      config({ chapter: 0, offset: 700, settings: { vertical, fontSize: 24, theme: 'dark', hintShown: true, autoBookmarkTime: 1 } }));
    check(`${t}: hidden while the book is loading`, duringLoad === true);
    await settle(p);
    let g = await geo(p);
    check(`${t}: after init it sits in the margin at the restored bookmark`, placed(g), JSON.stringify(g));
    check(`${t}: it overlaps no text`, g.overlaps === 0, String(g.overlaps));
    check(`${t}: it is outside the book's text, aria-hidden, and ignores pointers`, await p.evaluate(() => {
      const R = window.Reader, m = document.getElementById('bookmark-marker');
      const sum = R._state.chapters.map((c) => c.text).join('');
      return !document.getElementById('content').contains(m) && m.getAttribute('aria-hidden') === 'true' && getComputedStyle(m).pointerEvents === 'none' &&
        R._textOf() === sum && !R._textOf().includes('M17,3');
    }));
    // A tap on it reaches the page (blank margin: the bars toggle) and finds no word.
    const tapsBefore = await p.evaluate(() => window.calls.filter((c) => c[0] === 'tap').length);
    const barsBefore = await p.evaluate(() => window.calls.filter((c) => c[0] === 'bars').length);
    const under = await p.evaluate(([x, y]) => { const e = document.elementFromPoint(x, y); return e && !e.closest('#bookmark-marker') ? e.id || e.tagName : null; }, [(g.m.l + g.m.r) / 2, (g.m.t + g.m.b) / 2]);
    await p.mouse.click((g.m.l + g.m.r) / 2, (g.m.t + g.m.b) / 2);
    await p.waitForTimeout(100);
    check(`${t}: a tap on it reaches the page and finds no word`, under !== null &&
      (await p.evaluate(() => window.calls.filter((c) => c[0] === 'tap').length)) === tapsBefore &&
      (await p.evaluate(() => window.calls.filter((c) => c[0] === 'bars').length)) === barsBefore + 1, `under=${under}`);
    await p.evaluate(() => window.Reader.toggleBars(false));

    // A manual bookmark moves it.
    const first = JSON.stringify(g.bm);
    await p.evaluate(() => window.Reader.goTo(1, 120));
    await settle(p);
    await p.evaluate(() => window.Reader.bookmark());
    await wait(p);
    g = await geo(p);
    check(`${t}: it moves to a manual bookmark`, JSON.stringify(g.bm) !== first && g.bm.chapter === 1 && placed(g) && g.overlaps === 0, JSON.stringify(g));
    // An auto bookmark moves it.
    await p.evaluate(() => window.Reader.goTo(0, 300));
    await settle(p);
    await p.evaluate(() => window.Reader.next());
    await p.waitForTimeout(1700);
    const second = JSON.stringify(g.bm);
    g = await geo(p);
    check(`${t}: it moves to an auto bookmark`, JSON.stringify(g.bm) !== second && g.bm.chapter === 0 && placed(g) && g.overlaps === 0, JSON.stringify(g));
    // It follows a font-size change and a direction change.
    const w0 = g.ch.r - g.ch.l;
    for (let i = 0; i < 4; i++) await clickAct(p, 'size+');
    await p.waitForTimeout(400);
    g = await geo(p);
    check(`${t}: it follows a font-size change`, g.ch.r - g.ch.l > w0 && placed(g) && g.overlaps === 0, JSON.stringify(g));
    await clickAct(p, vertical ? 'horizontal' : 'vertical');
    await p.waitForTimeout(400);
    g = await geo(p);
    check(`${t}: it follows a direction change`, g.vertical === !vertical && placed(g) && g.overlaps === 0, JSON.stringify(g));
    await clickAct(p, vertical ? 'vertical' : 'horizontal');
    await p.waitForTimeout(400);
    g = await geo(p);
    check(`${t}: it follows the direction back`, g.vertical === vertical && placed(g) && g.overlaps === 0, JSON.stringify(g));
    await p.close();

    if (label === 'phone') {
      for (const theme of ['dark', 'light']) {
        const q = await open(browser, size);
        await q.evaluate((c) => window.Reader.init(c), config({ chapter: 0, offset: 700, settings: { vertical, fontSize: 24, theme, hintShown: true } }));
        await settle(q);
        await q.screenshot({ path: `${shots}/marker-${dir}-${theme}.png` });
        const gg = await geo(q);
        check(`${t} (${theme}): it is placed in the screenshot state`, placed(gg) && gg.overlaps === 0, JSON.stringify(gg));
        await q.close();
      }
    }
  }
}

/** Auto bookmark fires only once the reader has stopped: not during a scroll, not while a finger or button is down. */
async function autoStopTests(browser, label, size) {
  const n = (p, kind) => p.evaluate((k) => window.calls.filter((c) => c[0] === k).length, kind);
  for (const vertical of [true, false]) {
    const dir = vertical ? 'vertical' : 'horizontal';
    const t = `${label} ${dir} auto bookmark`;
    const p = await open(browser, size);
    await p.evaluate((c) => window.Reader.init(c), config({ chapter: 0, offset: 100, settings: { vertical, fontSize: 24, theme: 'dark', hintShown: true, autoBookmarkTime: 1 } }));
    await settle(p);
    // A scroll step as the reader's wheel would make it.
    const stepScroll = (kind) => p.evaluate(([k, vertical]) => {
      const v = document.getElementById('viewport');
      if (k === 'wheel') v.dispatchEvent(new Event('wheel', { bubbles: true }));
      if (vertical) v.scrollBy({ left: -30, behavior: 'instant' }); else v.scrollBy({ top: 30, behavior: 'instant' });
    }, [kind, vertical]);

    // 1. A continuous scroll longer than the delay: nothing during it, a bookmark about the delay after it stops.
    const prog0 = await n(p, 'progress'), pend0 = await n(p, 'pending');
    for (let i = 0; i < 16; i++) { await stepScroll('wheel'); await p.waitForTimeout(100); }
    const lastStep = Date.now();
    check(`${t}: a scroll longer than the delay bookmarks nothing and reports nothing while it lasts`, (await n(p, 'progress')) === prog0 && (await n(p, 'pending')) === pend0, `${prog0}->${await n(p, 'progress')} ${pend0}->${await n(p, 'pending')}`);
    await p.waitForTimeout(450);
    check(`${t}: the pending place is reported once the scroll settles`, (await n(p, 'pending')) > pend0 && (await p.evaluate(() => window.pend)) !== null && (await n(p, 'progress')) === prog0);
    let saved = null;
    while (Date.now() - lastStep < 3500) { if ((await n(p, 'progress')) > prog0) { saved = Date.now() - lastStep; break; } await p.waitForTimeout(40); }
    check(`${t}: it bookmarks about the delay after the scroll stops`, saved !== null && saved >= 1100 && saved <= 2200, `saved after ${saved} ms`);
    const here = await offsetNow(p);
    const pr = await lastCall(p, 'progress');
    check(`${t}: and the saved place is where the reader stopped`, pr && pr[2] === here, `${JSON.stringify(pr)} here=${here}`);

    // 2. A scroll that resumes just before the timer fires cancels it.
    await p.evaluate(() => window.Reader.next());
    await p.waitForTimeout(800); // timer (1 s) still running
    const prog1 = await n(p, 'progress');
    await stepScroll('wheel');
    await p.waitForTimeout(450); // past where the first timer would have fired
    check(`${t}: resuming a scroll cancels the running timer`, (await n(p, 'progress')) === prog1, `${prog1} -> ${await n(p, 'progress')}`);
    await p.waitForTimeout(1500);
    check(`${t}: and the new page is bookmarked after it stops`, (await n(p, 'progress')) === prog1 + 1);

    // 3. A held mouse button: no bookmark, however long; after the release and settle, one.
    await p.mouse.move(2, 2);
    await p.mouse.down();
    await stepScroll('pointer');
    const prog2 = await n(p, 'progress'), pend2 = await n(p, 'pending');
    await p.waitForTimeout(1700);
    check(`${t}: a held pointer bookmarks nothing and reports nothing`, (await n(p, 'progress')) === prog2 && (await n(p, 'pending')) === pend2);
    await p.mouse.up();
    await p.waitForTimeout(450);
    check(`${t}: after the pointer is released and the page settles, the place is pending`, (await n(p, 'pending')) > pend2 && (await n(p, 'progress')) === prog2);
    await p.waitForTimeout(1300);
    check(`${t}: and then it is bookmarked`, (await n(p, 'progress')) === prog2 + 1);

    // 4. A finger down, the same.
    await p.evaluate(() => { window.Reader.toggleBars(false); window.Reader.next(); });
    await p.waitForTimeout(1400); // the page turn is bookmarked
    const prog3 = await n(p, 'progress'), pend3 = await n(p, 'pending');
    await p.evaluate(() => document.getElementById('viewport').dispatchEvent(new Event('touchstart', { bubbles: true })));
    await stepScroll('touch');
    await p.waitForTimeout(1700);
    check(`${t}: a finger held down bookmarks nothing and reports nothing`, (await n(p, 'progress')) === prog3 && (await n(p, 'pending')) === pend3);
    await p.evaluate(() => document.getElementById('viewport').dispatchEvent(new Event('touchend', { bubbles: true })));
    await p.waitForTimeout(1700);
    check(`${t}: after the finger lifts and the page settles, it is bookmarked`, (await n(p, 'progress')) === prog3 + 1);
    await p.close();
  }
}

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

    // Picking sentences: no native selection (user-select off), a long press picks the sentence, taps add or remove.
    const bounds = await page.evaluate(() => ({
      bounds: window.Reader._sentenceBounds('吾輩は猫である。名前はまだ無い。', 3),
      quote: window.Reader._sentenceBounds('「行こう。」と彼は言った。', 7),
      b: [window.Reader._sentenceBounds('それは……たしかに', 0), window.Reader._sentenceBounds('そうか……', 0), window.Reader._sentenceBounds('そうか……。次は', 0), window.Reader._sentenceBounds('待って……\n次', 0)],
      sel: ['#content', '#content rt', '#topbar'].map((q) => getComputedStyle(document.querySelector(q)).userSelect),
    }));
    check(`${label}: sentence bounds follow Sentences.kt`, JSON.stringify(bounds.bounds) === '[0,8]' && JSON.stringify(bounds.quote) === '[6,13]', JSON.stringify(bounds));
    check(`${label}: …… before whitespace ends a sentence, before a line break too`, JSON.stringify(bounds.b) === '[[0,9],[0,5],[0,6],[0,5]]', JSON.stringify(bounds.b));
    check(`${label}: book text, furigana and bars are not natively selectable`, bounds.sel.every((v) => v === 'none'), JSON.stringify(bounds.sel));

    const count = (name) => page.evaluate((n) => window.calls.filter((c) => c[0] === n).length, name);
    const pickState = () => page.evaluate(() => {
      const bar = document.getElementById('pickbar');
      const h = CSS.highlights.get('shiori-pick');
      return {
        shown: !bar.classList.contains('hidden'), label: document.getElementById('pick-count').textContent,
        painted: h ? [...h].map((r) => { const d = r.cloneContents(); d.querySelectorAll('rt,rp').forEach((e) => e.remove()); return d.textContent.replace(/\s+/g, ''); }).join('|') : '',
        text: window.Reader._pickedText(), selection: getSelection().isCollapsed,
        barsOpen: !document.getElementById('topbar').classList.contains('hidden'),
      };
    });
    const longPress = async (pt) => { await page.mouse.move(pt.x, pt.y); await page.mouse.down(); await page.waitForTimeout(500); await page.mouse.up(); };
    const clickBtn = async (id) => { const b = await page.evaluate((i) => { const r = document.getElementById(i).getBoundingClientRect(); return { x: (r.left + r.right) / 2, y: (r.top + r.bottom) / 2 }; }, id); await page.mouse.click(b.x, b.y); };

    await page.evaluate(() => window.Reader.goTo(0, 0));
    await settle(page);
    if ((await pickState()).barsOpen) await page.evaluate(() => window.Reader.toggleBars());
    const T0 = await count('tap');
    const cat = await charCenter(page, '猫'), name = await charCenter(page, '名'), dou = await charCenter(page, 'ど');
    await longPress(cat);
    let ps = await pickState();
    check(`${label}: long press picks the whole sentence and shows the bar`, ps.shown && ps.label === '1 sentence' && ps.text === '吾輩は猫である。' && ps.painted === '吾輩は猫である。', JSON.stringify(ps));
    check(`${label}: long press makes no native selection, and its release is not a tap`, ps.selection && (await count('tap')) === T0, JSON.stringify(ps));
    check(`${label}: pick mode asks the app for a haptic tick and reports itself`, (await count('haptic')) === 1 && (await lastCall(page, 'picking'))[1] === true);
    await page.screenshot({ path: `${shots}/${label}-pick-1.png` });
    await page.mouse.click(name.x, name.y);
    ps = await pickState();
    check(`${label}: tapping another sentence adds it, joined directly in the same paragraph`, ps.label === '2 sentences' && ps.text === '吾輩は猫である。名前はまだ無い。' && (await count('tap')) === T0, JSON.stringify(ps));
    await page.mouse.click(dou.x, dou.y);
    ps = await pickState();
    check(`${label}: a sentence of another paragraph is joined with a line break, no furigana`, ps.label === '3 sentences' && ps.text === '吾輩は猫である。名前はまだ無い。\nどこで生れたかとんと見当がつかぬ。' && !/ねこ|けんとう/.test(ps.text) && (await count('tap')) === T0, JSON.stringify(ps));
    await page.screenshot({ path: `${shots}/${label}-pick-3.png` });
    await page.mouse.click(dou.x, dou.y);
    ps = await pickState();
    check(`${label}: tapping a picked sentence removes it`, ps.label === '2 sentences' && ps.text === '吾輩は猫である。名前はまだ無い。', JSON.stringify(ps));
    await page.mouse.click(cat.x, cat.y);
    await page.mouse.click(cat.x, cat.y);
    ps = await pickState();
    check(`${label}: picks stay in document order whatever the order they were tapped`, ps.label === '2 sentences' && ps.text === '吾輩は猫である。名前はまだ無い。' && ps.painted === '吾輩は猫である。|名前はまだ無い。', JSON.stringify(ps));
    check(`${label}: pick mode never toggles the reader bars or opens them`, !ps.barsOpen && (await page.evaluate(() => { window.Reader.toggleBars(); return document.getElementById('topbar').classList.contains('hidden'); })));
    const scrolled = await page.evaluate(async () => {
      const v = document.getElementById('viewport');
      v.scrollBy({ left: window.Reader._state.settings.vertical ? -200 : 0, top: window.Reader._state.settings.vertical ? 0 : 200 });
      await new Promise((r) => setTimeout(r, 400));
      return document.getElementById('pick-count').textContent;
    });
    check(`${label}: scrolling keeps the picks`, scrolled === '2 sentences', scrolled);
    await page.evaluate(() => window.Reader.goTo(0, 0));
    await settle(page);
    const text2 = (await pickState()).text;
    await clickBtn('pick-translate');
    const tr = await lastCall(page, 'translateWith');
    check(`${label}: Translate hands the picked text to the app, and pick mode stays on`, tr && tr[1] === text2 && (await pickState()).shown, JSON.stringify(tr));
    await clickBtn('pick-grammar');
    const gr = await lastCall(page, 'explainGrammar');
    check(`${label}: Grammar hands the picked text and the book text before it to the app, and pick mode stays on`,
      gr && gr[1] === text2 && typeof gr[2] === 'string' && (await pickState()).shown, JSON.stringify(gr));
    await clickBtn('pick-copy');
    const cp = await lastCall(page, 'copyText');
    const copied = (await pickState()).label;
    check(`${label}: Copy hands the picked text to the app and the bar says Copied`, cp && cp[1] === text2 && copied === 'Copied', JSON.stringify([cp, copied]));
    await page.waitForTimeout(1500);
    check(`${label}: the count comes back after Copied`, (await pickState()).label === '2 sentences');
    // Blank space (the page margin) ends pick mode; it neither toggles the bars nor looks anything up.
    const barsCalls = await count('bars');
    const blank = await page.evaluate(() => {
      const content = document.getElementById('content');
      const onText = (x, y) => {
        const c = document.caretRangeFromPoint(x, y);
        if (!c || c.startContainer.nodeType !== Node.TEXT_NODE || !content.contains(c.startContainer)) return false;
        for (const o of [c.startOffset, c.startOffset - 1]) {
          if (o < 0 || o >= c.startContainer.data.length) continue;
          const r = document.createRange(); r.setStart(c.startContainer, o); r.setEnd(c.startContainer, o + 1);
          const b = r.getBoundingClientRect();
          if (x >= b.left - 6 && x <= b.right + 6 && y >= b.top - 6 && y <= b.bottom + 6) return true;
        }
        return false;
      };
      for (let y = 40; y < innerHeight - 100; y += 8) for (let x = 4; x < innerWidth - 4; x += 8) if (!onText(x, y)) return { x, y };
      return null;
    });
    check(`${label}: the page has blank space to tap`, !!blank, JSON.stringify(blank));
    await page.mouse.click(blank.x, blank.y);
    ps = await pickState();
    check(`${label}: tapping blank space ends pick mode without touching the bars`, !ps.shown && ps.painted === '' && !ps.barsOpen && (await count('bars')) === barsCalls && (await count('tap')) === T0 && (await lastCall(page, 'picking'))[1] === false, JSON.stringify(ps));
    await page.mouse.click(cat.x, cat.y);
    const tapAfter = await lastCall(page, 'tap');
    check(`${label}: after pick mode a normal tap looks up a word again`, (await count('tap')) === T0 + 1 && tapAfter[2] === 3, JSON.stringify(tapAfter?.slice(0, 3)));
    await page.evaluate(() => window.Reader.clearHighlight());
    // Back ends pick mode first; ✕ ends it too; the last removal ends it.
    await longPress(name);
    const back1 = await page.evaluate(() => window.Reader.back());
    const afterBack = await pickState();
    const back2 = await page.evaluate(() => window.Reader.back());
    check(`${label}: Reader.back() ends pick mode first`, back1 === true && !afterBack.shown && back2 === false, JSON.stringify([back1, afterBack, back2]));
    await longPress(name);
    await clickBtn('pick-close');
    check(`${label}: ✕ ends pick mode`, !(await pickState()).shown && (await lastCall(page, 'picking'))[1] === false);
    await longPress(name);
    await page.mouse.click(name.x, name.y);
    check(`${label}: removing the last picked sentence ends pick mode`, !(await pickState()).shown);
    // A long press with the bars open closes them first and picks.
    const barsOpen = await page.evaluate(async (pt) => {
      window.Reader.toggleBars(true);
      const v = document.getElementById('viewport');
      const ev = (type, x, y) => v.dispatchEvent(new PointerEvent(type, { bubbles: true, clientX: x, clientY: y, button: 0, pointerType: 'touch', isPrimary: true }));
      ev('pointerdown', pt.x, pt.y);
      await new Promise((r) => setTimeout(r, 500));
      ev('pointerup', pt.x, pt.y);
      v.dispatchEvent(new MouseEvent('click', { bubbles: true, clientX: pt.x, clientY: pt.y }));
      return { bars: !document.getElementById('topbar').classList.contains('hidden'), label: document.getElementById('pick-count').textContent };
    }, cat);
    check(`${label}: a long press hides the reader bars, and the click after it is no tap`, barsOpen.bars === false && barsOpen.label === "1 sentence" && (await count("tap")) === T0 + 1, JSON.stringify(barsOpen));
    await page.evaluate(() => window.Reader.back());

    // それは……たしかに inside 『』: picked whole, from any character in it.
    const pause = await page.evaluate(async () => {
      const p = document.createElement('p');
      p.id = 'pause-test';
      p.textContent = '『それは……たしかに』';
      document.getElementById('content').appendChild(p);
      p.scrollIntoView({ inline: 'center', block: 'center' });
      await new Promise((r) => setTimeout(r, 400));
      const node = p.firstChild;
      return [3, 6].map((i) => { const r = document.createRange(); r.setStart(node, i); r.setEnd(node, i + 1); const b = r.getBoundingClientRect(); return { x: (b.left + b.right) / 2, y: (b.top + b.bottom) / 2 }; });
    });
    const pauseTexts = [];
    for (const pt of pause) { await longPress(pt); pauseTexts.push((await pickState()).text); await page.evaluate(() => window.Reader.back()); }
    check(`${label}: long press inside 『それは……たしかに』 picks it whole`, pauseTexts.every((t) => t === '『それは……たしかに』'), JSON.stringify(pauseTexts));
    await page.evaluate(() => document.getElementById('pause-test').remove());

    // A touch long press (CDP touch events, so pointerType is touch): the same.
    const cdp = await page.context().newCDPSession(page);
    await page.evaluate(() => window.Reader.goTo(0, 0));
    await settle(page);
    const cat2 = await charCenter(page, '猫');
    const T1 = await count('tap');
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: cat2.x, y: cat2.y }] });
    await page.waitForTimeout(600);
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    await page.waitForTimeout(200);
    ps = await pickState();
    check(`${label}: a touch long press picks the sentence and its release is not a tap`, ps.shown && ps.text === '吾輩は猫である。' && (await count('tap')) === T1, JSON.stringify(ps));
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchStart', touchPoints: [{ x: name.x, y: name.y }] });
    await cdp.send('Input.dispatchTouchEvent', { type: 'touchEnd', touchPoints: [] });
    await page.waitForTimeout(200);
    ps = await pickState();
    check(`${label}: a touch tap adds a sentence`, ps.label === '2 sentences' && (await count('tap')) === T1, JSON.stringify(ps));
    await cdp.detach();
    await page.evaluate(() => window.Reader.back());
    await page.evaluate(() => window.Reader.clearHighlight());
    if ((await pickState()).barsOpen) await page.evaluate(() => window.Reader.toggleBars());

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
    // The place is reported only once the scroll settles and the finger is up.
    check(`${label}: nothing is reported while the finger is down and the page is scrolling`, (await page.evaluate(() => window.pend)) === null);
    await page.evaluate(() => document.getElementById('viewport').dispatchEvent(new Event('touchend', { bubbles: true })));
    await page.waitForTimeout(450);
    check(`${label}: the pending place is reported once the reader has stopped`, (await page.evaluate(() => window.pend)) !== null);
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
    await page.evaluate(() => { window.Reader.toggleBars(); document.getElementById('settings-btn').click(); document.querySelector('[data-act=auto-toggle]').click(); window.Reader.back(); window.Reader.toggleBars(); });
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
    // Positions saved at the start of a text node or on whitespace between paragraphs have no box of their own.
    const edges = await fresh.evaluate(() => {
      const c = window.Reader._state.chapters[2];
      const starts = c.nodes.filter((n) => n.data.trim()).map((n) => c.offs.get(n)).filter((o) => o > 300);
      const blank = c.nodes.find((n) => c.offs.get(n) > 300 && !n.data.trim());
      return { start: starts[0], blank: blank ? c.offs.get(blank) : null };
    });
    for (const [kind, off] of [['text node start', edges.start], ['whitespace', edges.blank]]) {
      if (off == null) { check(`${label}: position at a ${kind} restores`, false, 'the test book has no such offset past 300'); continue; }
      await fresh.evaluate((c) => window.Reader.init(c), config({ chapter: 2, offset: off }));
      await settle(fresh);
      const at = await fresh.evaluate(() => window.Reader._firstVisibleOffset());
      check(`${label}: position at a ${kind} (${off}) restores there, not at the chapter start`, at.chapter === 2 && Math.abs(at.offset - off) < 60, JSON.stringify(at));
    }
    await fresh.screenshot({ path: `${shots}/${label}-restored.png` });
    await fresh.close();
    await page.close();
    await chromeTests(browser, label, size);
    await markerTests(browser, label, size);
    await autoStopTests(browser, label, size);
  }
  await browser.close();
  for (const r of results) console.log(r.join('  '));
  process.exit(results.some((r) => r[0] === 'FAIL') ? 1 : 0);
})();
