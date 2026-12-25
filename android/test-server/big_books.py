#!/usr/bin/env python3
"""Books as large as real ones, for SpeedTest: a small file opens fast whatever the app does. Needs python3-pil and ffmpeg.

Usage: big_books.py <library folder>   (then let the server scan the library)
"""
import io, os, random, subprocess, sys, tempfile, zipfile
from pathlib import Path
from PIL import Image, ImageDraw

LIB = Path(sys.argv[1]); R = random.Random(5)
WORDS = "the sea was calm that night and nobody spoke of lantern harbour rope salt captain letter window morning bell road until after below again".split()

def picture(w, h, kb):
    """A picture of about this size. Noise does not compress, so it decides how large the file gets."""
    im = Image.effect_noise((w // 2, h // 2), 60).convert("RGB").resize((w, h)); d = ImageDraw.Draw(im)
    for _ in range(12): x, y = R.randrange(w), R.randrange(h); d.ellipse([x, y, x + w // 4, y + h // 5], fill=tuple(R.randrange(256) for _ in range(3)))
    for q in range(92, 5, -6):
        b = io.BytesIO(); im.save(b, "JPEG", quality=q)
        if b.tell() <= kb * 1024: break
    return b.getvalue()

def sentence(): s = " ".join(R.choice(WORDS) for _ in range(R.randint(8, 20))); return s.capitalize() + "."

def epub(title, author, chapters, pictures, kb):
    f = LIB / author / title / f"{title}.epub"; f.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(f, "w", zipfile.ZIP_DEFLATED) as z:
        z.writestr("mimetype", "application/epub+zip", zipfile.ZIP_STORED)
        z.writestr("META-INF/container.xml", '<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>')
        z.writestr("cover.jpg", picture(1000, 1500, 400)); items = ""; spine = ""; nav = ""
        for i in range(pictures): z.writestr(f"p{i}.jpg", picture(1200, 900, kb)); items += f'<item id="p{i}" href="p{i}.jpg" media-type="image/jpeg"/>'
        for i in range(chapters):
            z.writestr(f"c{i}.xhtml", f'<html xmlns="http://www.w3.org/1999/xhtml"><head><title>Chapter {i + 1}</title></head><body><h1>Chapter {i + 1}</h1><img src="p{i % pictures}.jpg" alt=""/>' + "".join(f"<p>{' '.join(sentence() for _ in range(6))}</p>" for _ in range(60)) + "</body></html>")
            items += f'<item id="c{i}" href="c{i}.xhtml" media-type="application/xhtml+xml"/>'; spine += f'<itemref idref="c{i}"/>'; nav += f'<li><a href="c{i}.xhtml">Chapter {i + 1}</a></li>'
        z.writestr("nav.xhtml", f'<html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops"><body><nav epub:type="toc"><ol>{nav}</ol></nav></body></html>')
        z.writestr("c.opf", f'<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">big-{title}</dc:identifier><dc:title>{title}</dc:title><dc:creator>{author}</dc:creator><dc:language>en</dc:language><meta name="cover" content="cover"/></metadata><manifest><item id="cover" href="cover.jpg" media-type="image/jpeg" properties="cover-image"/><item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>{items}</manifest><spine>{spine}</spine></package>')
    return f

def comic(title, author, pages, kb):
    f = LIB / author / title / f"{title}.cbz"; f.parent.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(f, "w", zipfile.ZIP_STORED) as z:
        for i in range(pages): z.writestr(f"{i:03d}.jpg", picture(1400, 2100, kb))
        z.writestr("ComicInfo.xml", f"<ComicInfo><Title>{title}</Title><Writer>{author}</Writer></ComicInfo>")
    return f

def pdf(title, author, pages, kb):
    f = LIB / author / title / f"{title}.pdf"; f.parent.mkdir(parents=True, exist_ok=True)
    first, *rest = [Image.open(io.BytesIO(picture(1240, 1754, kb))) for _ in range(pages)]; first.save(f, "PDF", save_all=True, append_images=rest, title=title, author=author, quality=70)
    return f

def audiobook(title, author, hours, chapters):
    """The index stands at the end of the file, where many programs put it: a player has to fetch both ends before it can start."""
    f = LIB / author / title / f"{title}.m4b"; f.parent.mkdir(parents=True, exist_ok=True); each = hours * 3600 * 1000 // chapters
    with tempfile.TemporaryDirectory() as t:
        t = Path(t); (t / "cover.jpg").write_bytes(picture(900, 900, 200))
        (t / "meta").write_text(f";FFMETADATA1\ntitle={title}\nalbum={title}\nartist={author}\n" + "".join(f"[CHAPTER]\nTIMEBASE=1/1000\nSTART={i * each}\nEND={(i + 1) * each}\ntitle=Chapter {i + 1}\n" for i in range(chapters)))
        run = lambda *a: subprocess.run(["ffmpeg", "-y", "-loglevel", "error", *a], check=True)
        run("-f", "lavfi", "-i", "anoisesrc=d=300:c=pink:r=22050:a=.08", "-f", "lavfi", "-i", "sine=f=220:d=300", "-filter_complex", "amix=2", "-ac", "1", "-c:a", "aac", "-b:a", "64k", str(t / "a.m4a"))
        run("-stream_loop", str(hours * 12 - 1), "-i", str(t / "a.m4a"), "-i", str(t / "meta"), "-i", str(t / "cover.jpg"), "-map", "0:a", "-map", "2:v", "-map_metadata", "1", "-map_chapters", "1", "-c:a", "copy", "-c:v", "copy", "-disposition:v", "attached_pic", "-f", "mp4", str(f))
    return f

if __name__ == "__main__":
    for f in (epub("The Long Voyage", "Nora Lindqvist", 40, 24, 450), epub("Salt and Timber", "Nora Lindqvist", 60, 6, 300), comic("Deep Station", "Rui Costa", 60, 500), pdf("Coast Survey", "Nora Lindqvist", 40, 500), audiobook("A Year at Sea", "Nora Lindqvist", 8, 32), audiobook("The Quiet Harbour", "Nora Lindqvist", 11, 40)):
        print(f"{os.path.getsize(f) / 1e6:.0f} MB {f}")
