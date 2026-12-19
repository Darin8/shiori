"""Builds app/src/main/assets/kanji/kanji-facts.tsv.gzip, the per-kanji facts behind the KanjiInfo card field.

One line per kanji that has a KanjiVG stroke diagram: kanji, stroke-order SVG, fact rows (HTML), tab-separated.

Usage: python scripts/gen-kanji-facts.py <data-dir> <out.tsv.gzip>
<data-dir> holds kanjidic2.xml.gz (www.edrdg.org/kanjidic/kanjidic2.xml.gz), krad/kradfile and krad/kradfile2
(ftp.edrdg.org/pub/Nihongo/kradzip.zip) and kvg/kanji/*.svg (KanjiVG release kanjivg-<date>-main.zip).
"""
import gzip
import html
import re
import sys
import unicodedata
import xml.etree.ElementTree as ET
from pathlib import Path

SVG_NS = "{http://www.w3.org/2000/svg}"

# KRADFILE's character set lacks these radical forms, so it writes a kanji containing the form (or a kana) instead.
RADICAL_FORMS = dict(zip(
    "化个并刈込尚忙扎汁犯艾邦阡老杰礼疔禹初買滴乞｜ノハヨ",
    "亻𠆢丷刂⻌⺌忄扌氵犭艹阝阝耂灬礻疒禸衤罒啇𠂉丨丿八彐",
))


def read_kradfile(data):
    parts = {}
    for name in ("kradfile", "kradfile2"):
        for line in (data / "krad" / name).read_bytes().decode("euc_jp", errors="replace").splitlines():
            if line.startswith("#") or " : " not in line:
                continue
            kanji, rest = line.split(" : ", 1)
            parts[kanji.strip()] = rest.split()
    return parts


def stroke_svg(data, kanji):
    f = data / "kvg" / "kanji" / f"{ord(kanji):05x}.svg"
    if not f.exists():
        return ""
    root = ET.fromstring(re.sub(r"<!DOCTYPE[^\]]*\]>", "", f.read_text(encoding="utf-8")))
    paths = [p.get("d") for p in root.iter(SVG_NS + "path")]
    last = max(len(paths) - 1, 1)
    # Later strokes are lighter, so the order reads at a glance as well as from the numbers.
    body = "".join(f'<path d="{d}" style="opacity:{1 - 0.55 * i / last:.2f}"/>' for i, d in enumerate(paths))
    numbers = ""
    for t in root.iter(SVG_NS + "text"):
        m = re.search(r"matrix\(1 0 0 1 ([\d.]+) ([\d.]+)\)", t.get("transform", ""))
        if m:
            numbers += f'<text x="{m.group(1)}" y="{m.group(2)}">{t.text}</text>'
    return (
        '<svg class="ki-svg" viewBox="0 0 109 109" xmlns="http://www.w3.org/2000/svg">'
        f'<g class="ki-strokes">{body}</g><g class="ki-nums">{numbers}</g></svg>'
    )


def fact_rows(el, parts):
    kanji = el.findtext("literal")
    misc = el.find("misc")
    grade, jlpt, strokes = misc.findtext("grade"), misc.findtext("jlpt"), misc.findtext("stroke_count")
    radical = next((int(r.text) for r in el.iter("rad_value") if r.get("rad_type") == "classical"), None)
    on, kun, meanings = [], [], []
    for g in el.iter("rmgroup"):
        on += [r.text for r in g.iter("reading") if r.get("r_type") == "ja_on"]
        kun += [r.text for r in g.iter("reading") if r.get("r_type") == "ja_kun"]
        meanings += [m.text for m in g.iter("meaning") if m.get("m_lang") is None]
    nanori = [n.text for n in el.iter("nanori")]

    tags = [f"{strokes} strokes"]
    if grade:
        g = int(grade)
        tags.append(("Jōyō " + (f"grade {g}" if g <= 6 else "secondary")) if g <= 8 else "Jinmeiyō")
    if jlpt:
        tags.append(f"old JLPT {jlpt}")
    e = html.escape

    def row(label, value):
        return f'<div class="ki-row"><span class="ki-label">{label}</span>{value}</div>'

    rows = [f'<div class="ki-tags">{" · ".join(tags)}</div>']
    if meanings:
        rows.append(row("Meaning", e(", ".join(meanings))))
    if on:
        rows.append(row("On", f'<span lang="ja">{e("、".join(on))}</span>'))
    if kun:
        rows.append(row("Kun", f'<span lang="ja">{e("、".join(kun))}</span>'))
    if not on and not kun and nanori:
        rows.append(row("Names", f'<span lang="ja">{e("、".join(nanori))}</span>'))
    if radical:
        # The Kangxi Radicals block holds the 214 classical radicals in order; NFKC gives the ordinary kanji (⼧ → 宀),
        # which every Japanese font has.
        value = f'<span lang="ja">{unicodedata.normalize("NFKC", chr(0x2F00 + radical - 1))}</span> (#{radical})'
        forms = [RADICAL_FORMS.get(p, p) for p in parts.get(kanji, [])]
        others = [p for p in dict.fromkeys(forms) if p != kanji]
        if others:
            value += f'<span class="ki-label ki-label--inline">Parts</span><span lang="ja">{e(" ".join(others))}</span>'
        rows.append(row("Radical", value))
    return "".join(rows)


def main():
    data, out = Path(sys.argv[1]), Path(sys.argv[2])
    parts = read_kradfile(data)
    lines = []
    with gzip.open(data / "kanjidic2.xml.gz") as f:
        for _, el in ET.iterparse(f):
            if el.tag != "character":
                continue
            kanji = el.findtext("literal")
            svg = stroke_svg(data, kanji)
            if svg:
                line = f"{kanji}\t{svg}\t{fact_rows(el, parts)}"
                assert line.count("\t") == 2 and "\n" not in line, kanji
                lines.append(line)
            el.clear()
    out.parent.mkdir(parents=True, exist_ok=True)
    # mtime=0 keeps the file byte-identical between runs on the same data.
    out.write_bytes(gzip.compress(("\n".join(lines) + "\n").encode("utf-8"), mtime=0))
    print(f"{len(lines)} kanji, {out.stat().st_size // 1024} KiB")


if __name__ == "__main__":
    main()
