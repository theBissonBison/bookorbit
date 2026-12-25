#!/usr/bin/env python3
"""Makes books that are broken in every way a real one can be, and some that no honest tool would write.

Usage: damaged.py <folder>
"""
import io, os, random, struct, sys, zipfile, zlib
from pathlib import Path
OUT = Path(sys.argv[1]); OUT.mkdir(parents=True, exist_ok=True); R = random.Random(4)
CONTAINER = '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="{}" media-type="application/oebps-package+xml"/></rootfiles></container>'
def page(body, head=""): return f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml"><head><title>x</title>{head}</head><body>{body}</body></html>'
def opf(items, spine, title="Broken", extra=""):
    return f'<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>{title}</dc:title><dc:language>en</dc:language>{extra}</metadata><manifest>{"".join(items)}</manifest><spine>{"".join(spine)}</spine></package>'
def item(i, href, kind="application/xhtml+xml", props=""): return f'<item id="{i}" href="{href}" media-type="{kind}" {props}/>'
NAV = item("nav", "nav.xhtml", props='properties="nav"'); NAVPAGE = page('<nav xmlns:epub="http://www.idpf.org/2007/ops" epub:type="toc"><ol><li><a href="c1.xhtml">One</a></li></ol></nav>')
def epub(name, files, stored=False):
    with zipfile.ZipFile(OUT / name, "w", zipfile.ZIP_STORED if stored else zipfile.ZIP_DEFLATED) as z:
        z.writestr("mimetype", "application/epub+zip", zipfile.ZIP_STORED)
        for n, d in files.items(): z.writestr(n, d)
def simple(body="<p>Words.</p>", **more): return {"META-INF/container.xml": CONTAINER.format("b.opf"), "b.opf": opf([NAV, item("c1", "c1.xhtml")], ['<itemref idref="c1"/>']), "nav.xhtml": NAVPAGE, "c1.xhtml": page(body), **more}
TEXT = "<p>" + "It was a dark and quiet night, and nobody spoke. " * 60 + "</p>"

epub("good.epub", simple(TEXT * 5)); good = (OUT / "good.epub").read_bytes()
(OUT / "zero.epub").write_bytes(b""); (OUT / "noise.epub").write_bytes(bytes(R.randrange(256) for _ in range(60000)))
(OUT / "half.epub").write_bytes(good[:len(good) // 2]); (OUT / "text.epub").write_text("This is not a book at all.\n" * 50)
b = bytearray(good); [b.__setitem__(R.randrange(200, len(b)), R.randrange(256)) for _ in range(60)]; (OUT / "bitrot.epub").write_bytes(bytes(b))
epub("no-container.epub", {"b.opf": "x"}); epub("missing-opf.epub", {"META-INF/container.xml": CONTAINER.format("gone.opf")}); epub("empty-opf.epub", {"META-INF/container.xml": CONTAINER.format("b.opf"), "b.opf": ""})
epub("no-spine.epub", {**simple(), "b.opf": opf([NAV], [])}); epub("spine-of-ghosts.epub", {**simple(), "b.opf": opf([NAV, item("c1", "gone.xhtml")], ['<itemref idref="c1"/>', '<itemref idref="nobody"/>'])})
epub("bad-xml.epub", {**simple(), "c1.xhtml": "<html><body><p>never <b>closed <i>properly &nbsp; &unknown; <</body>"}); epub("empty-chapter.epub", {**simple(), "c1.xhtml": ""}); epub("blank-chapter.epub", simple(""))
epub("huge-chapter.epub", simple(TEXT * 2500)); epub("one-long-word.epub", simple("<p>" + "x" * 300000 + "</p>")); epub("deep.epub", simple("<div>" * 3000 + "deep" + "</div>" * 3000))
epub("many-chapters.epub", {**simple(), "b.opf": opf([NAV] + [item(f"k{i}", f"k{i}.xhtml") for i in range(1500)], [f'<itemref idref="k{i}"/>' for i in range(1500)]), **{f"k{i}.xhtml": page(f"<h1>{i}</h1><p>Short.</p>") for i in range(1500)}})
epub("scripts.epub", simple("<script>while(true){}</script><img src='x' onerror='document.body.remove()'/><iframe src='https://example.com'></iframe><p>Safe?</p>" + TEXT))
epub("outside.epub", simple("<img src='https://example.com/spy.png'/><link rel='stylesheet' href='https://example.com/x.css'/><p>Calls home.</p>" + TEXT))
epub("wild-css.epub", {**simple(TEXT * 4), "c1.xhtml": page(TEXT * 4, "<style>*{position:fixed!important;width:99999px!important;font-size:900px!important;animation:x 1ms infinite}html{writing-mode:vertical-rl;columns:900!important}@import url(loop.css);</style>"), "loop.css": "@import url(loop.css);"})
epub("many-pictures.epub", simple("".join(f"<img src='p{i}.png' alt=''/>" for i in range(400)) + TEXT)); epub("rtl.epub", simple("<p dir='rtl'>" + "كان الليل هادئا ولم يتكلم أحد. " * 300 + "</p>")); epub("emoji.epub", simple("<p>" + "👩‍👩‍👧‍👦🏳️‍🌈é̷̛͂ " * 3000 + "</p>"))
epub("title-bomb.epub", {**simple(TEXT), "b.opf": opf([NAV, item("c1", "c1.xhtml")], ['<itemref idref="c1"/>'], title="T" * 200000)}); epub("climber.epub", {**simple(TEXT), "../../../../evil.txt": "x", "/abs.xhtml": "x"})
epub("same-names.epub", simple(TEXT)); epub("loop-toc.epub", {**simple(TEXT), "nav.xhtml": page('<nav xmlns:epub="http://www.idpf.org/2007/ops" epub:type="toc"><ol>' + '<li><a href="c1.xhtml#gone">x</a><ol>' * 300 + '</ol></li>' * 300 + '</ol></nav>')})
bomb = io.BytesIO()
with zipfile.ZipFile(bomb, "w", zipfile.ZIP_DEFLATED, compresslevel=9) as z:
    z.writestr("mimetype", "application/epub+zip"); z.writestr("META-INF/container.xml", CONTAINER.format("b.opf")); z.writestr("b.opf", opf([item("c1", "c1.xhtml")], ['<itemref idref="c1"/>'])); z.writestr("c1.xhtml", page("<p>" + "a " * 60_000_000 + "</p>"))
(OUT / "bomb.epub").write_bytes(bomb.getvalue())

def pdf(objects, name, tail=True):
    o = b"%PDF-1.7\n"; at = []
    for i, x in enumerate(objects, 1): at.append(len(o)); o += f"{i} 0 obj\n".encode() + x + b"\nendobj\n"
    s = len(o); o += f"xref\n0 {len(objects) + 1}\n0000000000 65535 f \n".encode() + b"".join(f"{a:010d} 00000 n \n".encode() for a in at) + f"trailer<</Size {len(objects) + 1}/Root 1 0 R>>\nstartxref\n{s}\n".encode() + (b"%%EOF" if tail else b""); (OUT / name).write_bytes(o); return o
def words(t): c = f"BT /F1 24 Tf 72 700 Td ({t}) Tj ET".encode(); return b"<</Length " + str(len(c)).encode() + b">>stream\n" + c + b"\nendstream"
FONT = b"<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>"
p = pdf([b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[3 0 R]/Count 1>>", b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]/Contents 4 0 R/Resources<</Font<</F1 5 0 R>>>>>>", words("Hello"), FONT], "good.pdf")
(OUT / "zero.pdf").write_bytes(b""); (OUT / "half.pdf").write_bytes(p[:len(p) // 2]); (OUT / "noise.pdf").write_bytes(b"%PDF-1.7\n" + bytes(R.randrange(256) for _ in range(40000)))
pdf([b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[]/Count 0>>"], "no-pages.pdf"); pdf([b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[2 0 R]/Count 9999999>>"], "loop.pdf")
pdf([b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[3 0 R]/Count 1>>", b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 2000000 2000000]>>"], "giant-page.pdf"); pdf([b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[3 0 R]/Count 1>>", b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 0 0]>>"], "flat-page.pdf")
pdf([b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Kids[" + b" ".join(b"3 0 R" for _ in range(20000)) + b"]/Count 20000>>", b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 612 792]>>"], "many-pages.pdf")

def png(w, h, claim=None):
    raw = b"".join(b"\0" + bytes((x * 5 + y) % 256 for x in range(w * 3)) for y in range(h)); c = lambda t, d: struct.pack(">I", len(d)) + t + d + struct.pack(">I", zlib.crc32(t + d)); a, b = claim or (w, h)
    return b"\x89PNG\r\n\x1a\n" + c(b"IHDR", struct.pack(">IIBBBBB", a, b, 8, 2, 0, 0, 0)) + c(b"IDAT", zlib.compress(raw)) + c(b"IEND", b"")
def cbz(name, files):
    with zipfile.ZipFile(OUT / name, "w") as z: [z.writestr(n, d) for n, d in files.items()]
cbz("good.cbz", {f"p{i}.png": png(60, 90) for i in range(1, 6)}); cbz("no-pictures.cbz", {"readme.txt": "none"}); cbz("lies.cbz", {"1.png": b"not a picture", "2.png": png(40, 60), "3.jpg": b"\xff\xd8\xff" + bytes(200), "4.png": b""})
cbz("giant-claim.cbz", {"1.png": png(40, 60, (60000, 60000)), "2.png": png(40, 60)}); cbz("long-strip.cbz", {"1.png": png(30, 20000), "2.png": png(9000, 8)}); cbz("odd-names.cbz", {"../../x.png": png(9, 9), "ü/ñ 10.png": png(9, 9), "ü/ñ 9.png": png(9, 9), "__MACOSX/._1.png": b"x"})
g = (OUT / "good.cbz").read_bytes(); (OUT / "half.cbz").write_bytes(g[:len(g) // 2]); (OUT / "zero.cbz").write_bytes(b"")
(OUT / "zero.m4b").write_bytes(b""); (OUT / "noise.m4b").write_bytes(b"\0\0\0\x20ftypM4B " + bytes(R.randrange(256) for _ in range(50000))); (OUT / "noise.mp3").write_bytes(b"ID3\x04\0\0\x7f\x7f\x7f\x7f" + bytes(R.randrange(256) for _ in range(30000)))
print(len(list(OUT.iterdir())), "damaged books,", sum(f.stat().st_size for f in OUT.iterdir()) // 1024, "kB")
