"""Writes an unpacked sample book (3 chapters, ruby, an internal link, a script and a style to strip) to argv[1]."""
import os, sys

out = sys.argv[1]
os.makedirs(os.path.join(out, "OEBPS", "text"), exist_ok=True)
# Natsume Sōseki, 吾輩は猫である (1905), public domain.
paras = [
    "吾輩は<ruby>猫<rt>ねこ</rt></ruby>である。名前はまだ無い。",
    "どこで生れたかとんと<ruby>見当<rt>けんとう</rt></ruby>がつかぬ。何でも薄暗いじめじめした所でニャーニャー泣いていた事だけは記憶している。",
    "吾輩はここで始めて人間というものを見た。しかもあとで聞くとそれは書生という人間中で一番獰悪な種族であったそうだ。",
    "この書生というのは時々我々を捕えて煮て食うという話である。しかしその当時は何という考もなかったから別段恐しいとも思わなかった。",
    "ただ彼の掌に載せられてスーと持ち上げられた時何だかフワフワした感じがあったばかりである。",
]

def chapter(n, title, count):
    body = f'<h2 id="c{n}">{title}</h2>' + "".join(f"<p>{paras[i % len(paras)]}</p>" for i in range(count))
    if n == 1:
        body += '<p>次は<a href="ch2.xhtml#c2">第二章</a>へ。</p>'
    return ('<?xml version="1.0" encoding="UTF-8"?>\n<html xmlns="http://www.w3.org/1999/xhtml"><head>'
            f'<title>{title}</title><script>alert(1)</script><style>p{{color:red}}</style></head><body>{body}</body></html>')

for n, title, count in [(1, "第一章", 40), (2, "第二章", 8), (3, "第三章", 30)]:
    with open(os.path.join(out, "OEBPS", "text", f"ch{n}.xhtml"), "w", encoding="utf-8") as f:
        f.write(chapter(n, title, count))
