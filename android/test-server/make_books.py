#!/usr/bin/env python3
"""Makes a small library that covers every kind of file the app opens. Needs python3-pil and ffmpeg.

Usage: make_books.py <folder>
"""
import math, os, random, subprocess, sys, textwrap, zipfile
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

OUT = Path(sys.argv[1]); TMP = OUT.parent / "tmp"; TMP.mkdir(parents=True, exist_ok=True); OUT.mkdir(parents=True, exist_ok=True)
R = random.Random(7)
PEOPLE = ["Ada Quill", "Captain Orrin Vale", "Tobias Finch", "Mother Hesper"]
PLACES = ["Saltmarsh Light", "the harbour at Greywater", "the Long Causeway", "Pelham Station"]
OPEN = ["The wind had been at the shutters since before dawn", "Nobody in the village spoke of the lamp", "By noon the tide had taken the lower road", "A bell rang twice and then thought better of it",
        "The letter was three weeks old when it arrived", "Rain came sideways, as it always did in that month"]
MID = ["and {p} counted the boats twice to be sure", "so {p} walked to {l} with a lantern and no plan", "while {p} read the ledger by the window", "and at {l} the gulls had gone quiet",
       "which {p} took for a good sign, and {q} did not", "until {q} said what everyone had been thinking"]
END = ["It would be a long night.", "There was nothing to do but wait.", "The sea kept its own counsel.", "Somewhere below, a door closed.", "The candelabras were already lit.", "She wrote it down, in case it mattered later."]

def sentence():
    p, q = R.sample(PEOPLE, 2)
    return f"{R.choice(OPEN)}, {R.choice(MID).format(p=p, q=q, l=R.choice(PLACES))}. {R.choice(END)}"
def paragraphs(n): return [" ".join(sentence() for _ in range(R.randint(2, 4))) for _ in range(n)]

def font(size, bold=True):
    for f in ("/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf", "/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf"):
        if os.path.exists(f): return ImageFont.truetype(f, size)
    return ImageFont.load_default()

def cover(path, title, author, a, b, size=(800, 1200)):
    im = Image.new("RGB", size); d = ImageDraw.Draw(im); w, h = size
    for y in range(h):
        t = y / h; d.line([(0, y), (w, y)], fill=tuple(int(a[i] * (1 - t) + b[i] * t) for i in range(3)))
    d.ellipse([w * .55, h * .08, w * .9, h * .08 + w * .35], fill=(250, 235, 200))
    for i in range(4): d.polygon([(0, h * (.62 + i * .09)), (w * .3, h * (.5 + i * .1)), (w * .65, h * (.64 + i * .08)), (w, h * (.52 + i * .1)), (w, h), (0, h)], fill=tuple(int(c * (.7 - i * .15)) for c in b))
    y = h * .1
    for line in textwrap.wrap(title, 14): d.text((w * .07, y), line, font=font(int(w * .1)), fill=(255, 255, 255)); y += w * .12
    d.text((w * .07, h * .92), author, font=font(int(w * .05)), fill=(255, 255, 255)); im.save(path, quality=88)

def epub(path, title, author, chapters, art=None, series=None, lang="en", year="2019", subjects=("Adventure",), overlay=False, isbn=None, pages=True, desc=""):
    path.parent.mkdir(parents=True, exist_ok=True)
    z = zipfile.ZipFile(path, "w"); z.writestr("mimetype", "application/epub+zip", zipfile.ZIP_STORED)
    D = zipfile.ZIP_DEFLATED
    z.writestr("META-INF/container.xml", '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/></rootfiles></container>', D)
    items, spine, nav, plist, page = [], [], [], [], 1; total = 0.0
    for i, (name, paras) in enumerate(chapters, 1):
        f = f"c{i:02d}.xhtml"; body = [f'<h1 id="h{i}">{name}</h1>']
        for k, p in enumerate(paras):
            if pages and k % 3 == 0: body.append(f'<span id="p{page}" epub:type="pagebreak" title="{page}"></span>'); plist.append((page, f"{f}#p{page}")); page += 1
            body.append(f'<p id="s{i}_{k}">{p}</p>')
        extra = ""
        if overlay:
            smil = []; audio = TMP / f"ov{i}.mp3"; t = 0.0; parts = []
            for k, p in enumerate(paras):
                w = TMP / f"ov{i}_{k}.wav"; (TMP / "line.txt").write_text(p)
                subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", f"flite=textfile={TMP/'line.txt'}:voice=slt", str(w)], check=True)
                dur = float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(w)])); parts.append(w)
                smil.append(f'<par id="r{k}"><text src="{f}#s{i}_{k}"/><audio src="ov{i}.mp3" clipBegin="{t:.3f}s" clipEnd="{t+dur:.3f}s"/></par>'); t += dur
            (TMP / "list.txt").write_text("".join(f"file '{p}'\n" for p in parts))
            subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(TMP / "list.txt"), "-b:a", "48k", str(audio)], check=True)
            z.write(audio, f"OEBPS/ov{i}.mp3"); total += t
            z.writestr(f"OEBPS/c{i:02d}.smil", f'<smil xmlns="http://www.w3.org/ns/SMIL" xmlns:epub="http://www.idpf.org/2007/ops" version="3.0"><body><seq id="q" epub:textref="{f}">{"".join(smil)}</seq></body></smil>', D)
            items += [f'<item id="a{i}" href="ov{i}.mp3" media-type="audio/mpeg"/>', f'<item id="m{i}" href="c{i:02d}.smil" media-type="application/smil+xml"/>']; extra = f' media-overlay="m{i}"'
        z.writestr("OEBPS/" + f, f'<?xml version="1.0" encoding="utf-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" lang="{lang}"><head><title>{name}</title><link rel="stylesheet" href="s.css"/></head><body>{"".join(body)}</body></html>', D)
        items.append(f'<item id="c{i}" href="{f}" media-type="application/xhtml+xml"{extra}/>'); spine.append(f'<itemref idref="c{i}"/>'); nav.append(f'<li><a href="{f}">{name}</a></li>')
    z.writestr("OEBPS/s.css", "body{font-family:serif;margin:1em} p{text-indent:1.4em;margin:0} h1{text-align:center;page-break-before:always}", D)
    pl = "".join(f'<li><a href="{h}">{n}</a></li>' for n, h in plist)
    z.writestr("OEBPS/nav.xhtml", f'<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>{"".join(nav)}</ol></nav><nav epub:type="page-list"><ol>{pl}</ol></nav><nav epub:type="landmarks"><ol><li><a epub:type="bodymatter" href="c01.xhtml">Beginning</a></li></ol></nav></body></html>', D)
    meta = ""
    if art: z.write(art, "OEBPS/cover.jpg"); items.append('<item id="cover" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/>'); meta += '<meta name="cover" content="cover"/>'
    if series: meta += f'<meta name="calibre:series" content="{series[0]}"/><meta name="calibre:series_index" content="{series[1]}"/>'
    if overlay: meta += f'<meta property="media:duration">{total:.3f}s</meta><meta property="media:active-class">-epub-media-overlay-active</meta>'
    if isbn: meta += f'<dc:identifier opf:scheme="ISBN">{isbn}</dc:identifier>'
    z.writestr("OEBPS/content.opf", f'<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="id" xmlns:opf="http://www.idpf.org/2007/opf"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="id">urn:perigee:{title}</dc:identifier><dc:title>{title}</dc:title><dc:creator>{author}</dc:creator><dc:language>{lang}</dc:language><dc:publisher>Greywater Press</dc:publisher><dc:date>{year}-03-01</dc:date><dc:description>{desc}</dc:description>{"".join(f"<dc:subject>{s}</dc:subject>" for s in subjects)}{meta}</metadata><manifest><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/><item id="css" href="s.css" media-type="text/css"/>{"".join(items)}</manifest><spine>{"".join(spine)}</spine></package>', D)
    z.close()

def speech(text, out, extra=()):
    t = TMP / "say.txt"; t.write_text(text)
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "lavfi", "-i", f"flite=textfile={t}:voice=slt", *extra, str(out)], check=True)

def m4b(path, title, author, narrator, chapters, art, series=None, year="2021"):
    path.parent.mkdir(parents=True, exist_ok=True); wavs, meta, at = [], [";FFMETADATA1", f"title={title}", f"album={title}", f"artist={author}", *([f"composer={narrator}"] if narrator else []), f"date={year}", "genre=Fantasy"], 0
    if series: meta += [f"series={series[0]}", f"series-part={series[1]}", f"show={series[0]}"]
    for i, (name, text) in enumerate(chapters):
        w = TMP / f"b{i}.wav"; speech(text, w); ms = int(float(subprocess.check_output(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0", str(w)])) * 1000)
        meta += ["[CHAPTER]", "TIMEBASE=1/1000", f"START={at}", f"END={at+ms}", f"title={name}"]; at += ms; wavs.append(w)
    (TMP / "l.txt").write_text("".join(f"file '{w}'\n" for w in wavs)); (TMP / "m.txt").write_text("\n".join(meta))
    subprocess.run(["ffmpeg", "-y", "-loglevel", "error", "-f", "concat", "-safe", "0", "-i", str(TMP / "l.txt"), "-i", str(TMP / "m.txt"), "-i", str(art), "-map", "0:a", "-map", "2:v", "-map_metadata", "1", "-map_chapters", "1", "-c:a", "aac", "-b:a", "48k", "-c:v", "mjpeg", "-disposition:v", "attached_pic", "-movflags", "+faststart+use_metadata_tags", "-f", "mp4", str(path)], check=True)

def pdf(path, title, pages):
    path.parent.mkdir(parents=True, exist_ok=True); objs = []
    def add(s): objs.append(s.encode("latin-1") if isinstance(s, str) else s); return len(objs)
    add("<< /Type /Catalog /Pages 2 0 R /Outlines 3 0 R >>"); add(""); add(""); add("<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"); add(f"<< /Title ({title}) /Author (Ines Marlowe) >>")
    kids = []
    for n, (head, lines) in enumerate(pages):
        c = f"0.9 0.2 0.2 rg 72 {740} 200 4 re f 0 g BT /F1 24 Tf 72 700 Td ({head}) Tj ET BT /F1 12 Tf 72 660 Td 16 TL " + " ".join(f"({l}) '" for l in lines) + f" ET BT /F1 10 Tf 300 60 Td ({n+1}) Tj ET"
        s = add(f"<< /Length {len(c)} >>\nstream\n{c}\nendstream"); kids.append(add(f"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Contents {s} 0 R /Resources << /Font << /F1 4 0 R >> >> >>"))
    objs[1] = f"<< /Type /Pages /Kids [{' '.join(f'{k} 0 R' for k in kids)}] /Count {len(kids)} >>".encode()
    first = len(objs) + 1; m = len(pages)
    for n, (head, _) in enumerate(pages): add(f"<< /Title ({head}) /Parent 3 0 R /Dest [{kids[n]} 0 R /Fit]" + (f" /Prev {first+n-1} 0 R" if n else "") + (f" /Next {first+n+1} 0 R" if n < m - 1 else "") + " >>")
    objs[2] = f"<< /Type /Outlines /First {first} 0 R /Last {first+m-1} 0 R /Count {m} >>".encode()
    out = b"%PDF-1.5\n"; off = []
    for i, o in enumerate(objs, 1): off.append(len(out)); out += f"{i} 0 obj\n".encode() + o + b"\nendobj\n"
    x = len(out); out += f"xref\n0 {len(objs)+1}\n0000000000 65535 f \n".encode() + b"".join(f"{o:010d} 00000 n \n".encode() for o in off) + f"trailer << /Size {len(objs)+1} /Root 1 0 R /Info 5 0 R >>\nstartxref\n{x}\n%%EOF".encode()
    path.write_bytes(out)

def comic_pages(folder, title, n, hue):
    folder.mkdir(parents=True, exist_ok=True)
    for i in range(1, n + 1):
        im = Image.new("RGB", (900, 1350), (255, 255, 255)); d = ImageDraw.Draw(im)
        for k, box in enumerate([(60, 60, 840, 460), (60, 490, 440, 900), (470, 490, 840, 900), (60, 930, 840, 1290)]):
            d.rectangle(box, fill=tuple(int(120 + 110 * math.sin(hue + i * .5 + k + c)) for c in range(3)), outline=(0, 0, 0), width=6)
            d.ellipse([box[0] + 30, box[1] + 30, box[0] + 190, box[1] + 190], fill=(255, 240, 200), outline=(0, 0, 0), width=4)
        d.text((90, 90), title if i == 1 else f"Page {i}", font=font(44), fill=(0, 0, 0)); im.save(folder / f"{i:03d}.jpg", quality=80)

LIB = OUT
story = lambda n, p=16: [(f"Chapter {i}: {t}", paragraphs(p)) for i, t in enumerate((["The Lamp", "Low Water", "A Visitor", "The Ledger", "Fog", "The Causeway", "Signals", "Pelham", "The Bell", "Morning"] * 3)[:n], 1)]
art = lambda name, *a, **k: (cover(TMP / name, *a, **k), TMP / name)[1]

a1 = art("a1.jpg", "The Lighthouse Atlas", "Mara Ellison", (180, 60, 50), (30, 30, 70)); a2 = art("a2.jpg", "Harbour Lights", "Mara Ellison", (40, 90, 140), (20, 30, 60)); a3 = art("a3.jpg", "The Drowned Bell", "Mara Ellison", (60, 120, 90), (15, 40, 40))
epub(LIB / "Mara Ellison/The Lighthouse Atlas/The Lighthouse Atlas.epub", "The Lighthouse Atlas", "Mara Ellison", story(20), a1, ("Harbour Tales", 1), subjects=("Adventure", "Fantasy", "Sea stories"), isbn="9780306406157", desc="A keeper, a ledger and a lamp that should not be lit. The first of the Harbour Tales follows Ada Quill from Saltmarsh Light to the Long Causeway, where the tide keeps its own accounts and nobody asks twice about the bell.")
m4b(LIB / "Mara Ellison/The Lighthouse Atlas/The Lighthouse Atlas.m4b", "The Lighthouse Atlas", "Mara Ellison", "Jonah Reed", [(f"Chapter {i}", " ".join(paragraphs(2))) for i in range(1, 9)], art("a1s.jpg", "The Lighthouse Atlas", "Mara Ellison", (180, 60, 50), (30, 30, 70), size=(1000, 1000)), ("Harbour Tales", 1))
epub(LIB / "Mara Ellison/Harbour Lights/Harbour Lights.epub", "Harbour Lights", "Mara Ellison", story(8), a2, ("Harbour Tales", 2), subjects=("Adventure", "Mystery"), year="2020")
epub(LIB / "Mara Ellison/The Drowned Bell/The Drowned Bell.epub", "The Drowned Bell", "Mara Ellison", story(6), a3, ("Harbour Tales", 4), subjects=("Adventure",), year="2022")
epub(LIB / "Oskar Lind/Read Along with Me/Read Along with Me.epub", "Read Along with Me", "Oskar Lind", [(f"Chapter {i}", paragraphs(4)) for i in range(1, 4)], art("ra.jpg", "Read Along with Me", "Oskar Lind", (200, 150, 40), (90, 40, 30)), overlay=True, subjects=("Children",), pages=False)
for n, name in enumerate(["Night Trains", "The Sleeper Car"], 1):
    sq = art(f"n{n}.jpg", name, "Iris Kovac", (90, 40, 120), (20, 20, 50), size=(1000, 1000))
    m4b(LIB / f"Iris Kovac/{name}/{name}.m4b", name, "Iris Kovac", "Selma Ward", [(f"Chapter {i}", " ".join(paragraphs(1))) for i in range(1, 5)], sq, ("Night Trains", n))
# One book in three recordings, filed the way they come from different places.
for n, (name, who) in enumerate([("Cold Causeway", "Jonah Reed"), ("Cold Causeway (Selma Ward)", "Selma Ward"), ("Cold Causeway - A Full-Cast Dramatisation", "")]):
    m4b(LIB / f"Edith Crane/{name}/{name}.m4b", name, "Edith Crane", who, [(f"Chapter {i}", " ".join(paragraphs(1))) for i in range(1, 4 + n)], art(f"cc{n}.jpg", "Cold Causeway", "Edith Crane", [(60, 110, 130), (150, 90, 60), (100, 60, 110)][n], (20, 40, 50), size=(1000, 1000)), year=str(2016 + n * 3))
d = LIB / "Tom Hale/Winter Signals"; d.mkdir(parents=True, exist_ok=True); ws = art("ws.jpg", "Winter Signals", "Tom Hale", (120, 160, 190), (40, 50, 80), size=(1000, 1000))
for i in range(1, 4): speech(" ".join(paragraphs(2)), d / f"{i:02d} - Part {i}.mp3", ["-i", str(ws), "-map", "0:a", "-map", "1:v", "-c:v", "copy", "-id3v2_version", "3", "-b:a", "48k", "-metadata", "album=Winter Signals", "-metadata", "artist=Tom Hale", "-metadata", f"title=Part {i}", "-metadata", f"track={i}/3"])
pdf(LIB / "Ines Marlowe/Field Notes on Tides/Field Notes on Tides.pdf", "Field Notes on Tides", [(f"Section {i}: {t}", [s[:88] for p in paragraphs(4) for s in textwrap.wrap(p, 84)][:30]) for i, t in enumerate(["Moon and water", "Neap tides", "Spring tides", "Reading a table", "Harbours", "Estuaries", "Currents", "Storm surge", "Instruments", "Logs", "Errors", "Index"], 1)])
for n in (1, 2):
    comic_pages(TMP / f"cp{n}", f"Moon Patrol {n}", 10, n); f = LIB / f"Lena Park/Moon Patrol {n}/Moon Patrol {n}.cbz"; f.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(f, "w") as z:
        for p in sorted((TMP / f"cp{n}").glob("*.jpg")): z.write(p, p.name)
        z.writestr("ComicInfo.xml", f"<ComicInfo><Title>Moon Patrol {n}</Title><Series>Moon Patrol</Series><Number>{n}</Number><Writer>Lena Park</Writer><Penciller>Rui Costa</Penciller></ComicInfo>")
f = LIB / "Hugo Brandt/Der kleine Leuchtturm/Der kleine Leuchtturm.fb2"; f.parent.mkdir(parents=True, exist_ok=True)
f.write_text('<?xml version="1.0" encoding="utf-8"?><FictionBook xmlns="http://www.gribuser.ru/xml/fictionbook/2.0"><description><title-info><genre>child_tale</genre><author><first-name>Hugo</first-name><last-name>Brandt</last-name></author><book-title>Der kleine Leuchtturm</book-title><lang>de</lang></title-info></description><body>' + "".join(f"<section><title><p>Kapitel {i}</p></title>" + "".join(f"<p>Der Wind kam vom Meer und der kleine Leuchtturm zählte die Schiffe, eins nach dem anderen, bis es dunkel wurde.</p>" for _ in range(20)) + "</section>" for i in range(1, 5)) + "</body></FictionBook>", encoding="utf-8")
WORDS = "Amber Birch Cedar Dune Ember Fern Glass Heron Iron Juniper Kestrel Linen Marble Nettle Opal Pine Quartz River Slate Thistle Umber Violet Willow Yarrow Zephyr".split()
for i in range(66):
    t = f"{WORDS[i % 25]} {['Road', 'Winter', 'and Ash'][i // 25]}"; who = f"{WORDS[(i * 7) % 25]} {['Moore', 'Sato', 'Okafor', 'Silva'][i % 4]}"
    epub(LIB / f"{who}/{t}/{t}.epub", t, who, [("One", paragraphs(4)), ("Two", paragraphs(4))], None if i % 3 else art(f"w{i}.jpg", t, who, (R.randint(40, 220), R.randint(40, 200), R.randint(40, 200)), (R.randint(10, 60), R.randint(10, 60), R.randint(10, 80))), subjects=(R.choice(["Classics", "Mystery", "History", "Poetry", "Science"]),), year=str(1890 + i * 2), pages=False)
# Books that are not in the library yet: the fake torrent index hands them out, and uploads are tried with them.
REL = OUT.parent / "releases"; REL.mkdir(parents=True, exist_ok=True)
epub(REL / "Mara Ellison - The Salt Road.epub", "The Salt Road", "Mara Ellison", story(4, 5), art("sr.jpg", "The Salt Road", "Mara Ellison", (200, 160, 60), (60, 40, 30)), isbn="9781861972712")
epub(REL / "Iris Kovac - Paper Harbour.epub", "Paper Harbour", "Iris Kovac", story(3, 5), art("ph.jpg", "Paper Harbour", "Iris Kovac", (70, 130, 120), (20, 50, 50)))
m4b(REL / "Mara Ellison - The Salt Road.m4b", "The Salt Road", "Mara Ellison", "Jonah Reed", [(f"Chapter {i}", " ".join(paragraphs(1))) for i in range(1, 4)], art("srs.jpg", "The Salt Road", "Mara Ellison", (200, 160, 60), (60, 40, 30), size=(1000, 1000)))
# Its name stands on a spine in the photo of ScannerTest. Only the name is that of the novel.
epub(LIB / "Bram Stoker/Dracula/Dracula.epub", "Dracula", "Bram Stoker", story(4), art("dr.jpg", "Dracula", "Bram Stoker", (70, 10, 20), (20, 10, 20)))
print("made", sum(1 for _ in LIB.rglob("*.*")), "files")
