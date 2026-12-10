"""Writes an unpacked sample book to argv[1]: 3 chapters with ruby, emphasis dots, an internal link, a script and an
inline style element to strip, and a book stylesheet written the way Japanese EPUBs write them (-epub- prefixes,
html/body rules, writing-mode, line-height) for ttsu's formatter to clean."""
import os, sys

out = sys.argv[1]
os.makedirs(os.path.join(out, "OEBPS", "text"), exist_ok=True)
os.makedirs(os.path.join(out, "OEBPS", "style"), exist_ok=True)
with open(os.path.join(out, "OEBPS", "style", "book.css"), "w", encoding="utf-8") as f:
    f.write("""@charset "UTF-8";
html { writing-mode: horizontal-tb; }
body { background: rgb(255, 0, 0); margin: 77px; }
.vrtl { -epub-writing-mode: vertical-rl; writing-mode: vertical-rl; }
.em-sesame { -epub-text-emphasis-style: filled sesame; }
.gothic { font-family: sans-serif; }
.red { color: rgb(200, 0, 0); }
p { line-height: 3; text-indent: 3em; }
""")
# Natsume Sōseki, 吾輩は猫である (1905), public domain.
paras = [
    "吾輩は<ruby>猫<rt>ねこ</rt></ruby>である。名前はまだ無い。",
    "どこで生れたかとんと<ruby>見当<rt>けんとう</rt></ruby>がつかぬ。何でも薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。",
    "吾輩はここで始めて人間というものを見た。しかもあとで聞くとそれは書生という人間中で一番獰悪な種族であったそうだ。",
    "この書生というのは時々我々を捕えて煮て食うという話である。しかしその当時は何という考もなかったから別段恐しいとも思わなかった。",
    "ただ彼の掌に載せられてスーと持ち上げられた時何だかフワフワした感じがあったばかりである。",
]

def chapter(n, title, count):
    # Chapter 3 is laid out the way most EPUBs are: a newline between paragraphs, a whitespace text node the reader skips.
    sep = "\n" if n == 3 else ""
    body = f'<h2 id="c{n}">{title}</h2>' + sep.join(f"<p>{paras[i % len(paras)]}</p>" for i in range(count))
    if n == 1:
        body += '<p>これは<span class="em-sesame">傍点</span>と<span class="red">赤字</span>の段落。</p>'
        body += '<p>次は<a href="ch2.xhtml#c2">第二章</a>へ。</p>'
    return ('<?xml version="1.0" encoding="UTF-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml" class="vrtl"><head>'
            f'<title>{title}</title><link rel="stylesheet" href="../style/book.css"/><script>alert(1)</script></head>'
            f'<body class="p-text" id="b{n}"><style>p{{color:red}}</style>{body}</body></html>')

for n, title, count in [(1, "第一章", 40), (2, "第二章", 8), (3, "第三章", 30)]:
    with open(os.path.join(out, "OEBPS", "text", f"ch{n}.xhtml"), "w", encoding="utf-8") as f:
        f.write(chapter(n, title, count))
