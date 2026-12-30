#!/usr/bin/env python3
"""Draws the app's launcher icons: an open book with a moon at the closest point of its orbit. Six glossy sets and nine matte ones.
Then six other matte drawings, each in its own colours and five themes.

Usage: app_icons.py <res folder>
"""
import os, sys
RES = sys.argv[1]
SETS = {  # background from, to; pages; orbit; moon
    "blue": ("#1B3FA8", "#0A1440", "#F4F8FF", "#7FB4FF", "#FFE7A8"), "nord": ("#4C566A", "#2E3440", "#ECEFF4", "#88C0D0", "#EBCB8B"), "gilded": ("#2A2110", "#0B0905", "#F3DCA0", "#E6C275", "#FFF3CE"),
    "eclipse": ("#1C1C22", "#000000", "#D7D9E0", "#8A8E9C", "#FFB35C"),
    "rose": ("#A33A6B", "#3A1038", "#FFF1F5", "#FFB3CF", "#FFE3C2"), "emerald": ("#12734F", "#06281D", "#F0FFF7", "#7FE3B0", "#FFE9A6"),
}
def write(path, text):
    os.makedirs(os.path.dirname(f"{RES}/{path}"), exist_ok=True); open(f"{RES}/{path}", "w").write(text)
def book(pages, orbit, moon, scale=1.0, shift=0.0):
    p = lambda d, fill, extra="": f'<path android:pathData="{d}" android:fillColor="{fill}"{extra}/>'
    stroke = lambda d, c, w: f'<path android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="{w}" android:strokeLineCap="round" android:fillColor="#00000000"/>'
    return f'''<group android:scaleX="{scale}" android:scaleY="{scale}" android:pivotX="54" android:pivotY="54" android:translateY="{shift}">
{stroke("M29.5 63.5c-6.2 6.8-7.6 12.2-3.9 14.6c6.4 4.1 24.6-4.9 40.6-20.1c12.6-12 19.6-23.4 17.8-29.2", orbit, 2.4)}
{p("M54 47.5c-6-4.6-14-6.4-21.6-5.8c-1.4.1-2.4 1.2-2.4 2.6v24.4c0 1.6 1.4 2.8 3 2.7c7-.5 14.6 1.2 21 5.6z", pages)}
{p("M54 47.5c6-4.6 14-6.4 21.6-5.8c1.4.1 2.4 1.2 2.4 2.6v24.4c0 1.6-1.4 2.8-3 2.7c-7-.5-14.6 1.2-21 5.6z", pages, ' android:fillAlpha="0.82"')}
{stroke("M36 50.5c4.6 0 9 .9 12.6 2.8M36 57c4.6 0 9 .9 12.6 2.8M72 50.5c-4.6 0-9 .9-12.6 2.8M72 57c-4.6 0-9 .9-12.6 2.8", "#33000000", 1.6)}
{stroke("M46.4 38.9c11.6-10.2 24.8-17 32.4-15.6c3.6.7 5.3 2.9 5.2 5.9", orbit, 2.4)}
{p("M66.5 30.5a5.6 5.6 0 1 0 11.2 0a5.6 5.6 0 1 0 -11.2 0", moon)}
</group>'''
def vector(size, inner): return f'<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="{size}dp" android:height="{size}dp" android:viewportWidth="108" android:viewportHeight="108">\n{inner}\n</vector>\n'
for name, (a, b, pages, orbit, moon) in SETS.items():
    ground = f'<path android:pathData="M0 0h108v108H0z"><aapt:attr name="android:fillColor"><gradient android:type="radial" android:centerX="38" android:centerY="30" android:gradientRadius="92" android:startColor="{a}" android:endColor="{b}"/></aapt:attr></path>'
    stars = "".join(f'<path android:pathData="M{x} {y}h0.01" android:strokeColor="#{o}FFFFFF" android:strokeWidth="{w}" android:strokeLineCap="round"/>' for x, y, w, o in [(24, 28, 1.6, "CC"), (38, 20, 1.1, "99"), (88, 48, 1.4, "AA"), (82, 84, 1.7, "BB"), (52, 92, 1.1, "88"), (18, 50, 1.0, "88"), (60, 16, 1.3, "AA"), (92, 66, 1.0, "77")])
    write(f"drawable/ic_bg_{name}.xml", vector(108, ground + "\n" + stars)); write(f"drawable/ic_fg_{name}.xml", vector(108, book(pages, orbit, moon)))
    write(f"mipmap-anydpi/ic_launcher_{name}.xml", f'<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@drawable/ic_bg_{name}"/><foreground android:drawable="@drawable/ic_fg_{name}"/><monochrome android:drawable="@drawable/ic_mono"/></adaptive-icon>\n')
# Matte: flat colours and thick round lines, no shading.
MATTE = {  # ground; book and orbit; ribbon; moon
    "matteNord": ("#2E3440", "#88C0D0", "#81A1C1", "#EBCB8B"), "matteSnow": ("#ECEFF4", "#5E81AC", "#88C0D0", "#D08770"), "matteAurora": ("#3B4252", "#A3BE8C", "#B48EAD", "#EBCB8B"),
    "matteGraphite": ("#1E1F22", "#D5D8DD", "#7D828B", "#E0A45C"), "matteSand": ("#2B2418", "#D9BE8A", "#A9825A", "#F0E2BE"), "matteForest": ("#1E2B25", "#8DBE9B", "#5F8F74", "#E9CF87"),
    "matteWine": ("#2E1A22", "#D88C9A", "#A2596C", "#F0C9A0"), "matteOcean": ("#13283A", "#7FB6DE", "#4C82AE", "#F2C879"), "matteInk": ("#000000", "#FFFFFF", "#6E7681", "#FFFFFF"),
}
def matte(lines, ribbon, moon):
    stroke = lambda d, w: f'<path android:pathData="{d}" android:strokeColor="{lines}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>'
    return f'''<group android:translateX="22" android:translateY="22.5">
<path android:pathData="M40.5 20.5h9v16.5l-4.5-3.8l-4.5 3.8z" android:fillColor="{ribbon}"/>
{stroke("M32 25.5c-5.5-4.2-13.5-5.6-22-4.8v26c8.500-.8 16.500.6 22 4.8c5.500-4.200 13.500-5.600 22-4.8v-26c-8.500-.8-16.500.6-22 4.8zM32 25.5v26", 5)}
{stroke("M12.500 11.500c6.500-5.600 15.500-7 23.500-4.300", 2.75)}
<path android:pathData="M39.300 9.700a5.700 5.700 0 1 0 11.400 0a5.700 5.700 0 1 0 -11.400 0" android:fillColor="{moon}"/>
</group>'''
for name, (ground, lines, ribbon, moon) in MATTE.items():
    file = "matte_" + name[5:].lower()
    write(f"drawable/ic_bg_{file}.xml", vector(108, f'<path android:pathData="M0 0h108v108H0z" android:fillColor="{ground}"/>')); write(f"drawable/ic_fg_{file}.xml", vector(108, matte(lines, ribbon, moon)))
    write(f"mipmap-anydpi/ic_launcher_{file}.xml", f'<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@drawable/ic_bg_{file}"/><foreground android:drawable="@drawable/ic_fg_{file}"/><monochrome android:drawable="@drawable/ic_mono_matte"/></adaptive-icon>\n')
# Six drawings. Each takes its colours from a theme: ground, the light and the dark side of a page, writing on it, four accents, and stem, two leaves and pot.
def fill(d, c, a=1): return f'<path android:pathData="{d}" android:fillColor="{c}"' + (f' android:fillAlpha="{a}"' if a < 1 else "") + "/>"
def line_(d, c, w): return f'<path android:pathData="{d}" android:strokeColor="{c}" android:strokeWidth="{w}" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"/>'
def box(x, y, w, h, c, r=0, a=1): return fill(f"M{x+r} {y}h{w-2*r}a{r} {r} 0 0 1 {r} {r}v{h-2*r}a{r} {r} 0 0 1 -{r} {r}h-{w-2*r}a{r} {r} 0 0 1 -{r} -{r}v-{h-2*r}a{r} {r} 0 0 1 {r} -{r}z" if r else f"M{x} {y}h{w}v{h}h-{w}z", c, a)
def shelf(t):
    band = (lambda *a: "") if t.get("mono") else (lambda x, y, w, h: box(x, y, w, h, t["ground"])); a, b, c, d = t["accents"]
    return box(27, 33, 12, 42, a, 2.5) + band(27, 40, 12, 4) + box(41, 28, 11, 47, b, 2.5) + band(41, 64, 11, 3.5) + box(54, 36, 10, 39, c, 2.5) + f'<group android:rotation="14" android:pivotX="74" android:pivotY="75">{box(66.5, 32.5, 11.5, 42.5, d, 2.5)}{band(66.5, 39, 11.5, 4)}</group>' + box(23, 77, 62, 4.5, t["board"], 2.2)
def open_book(t): return fill("M54 38c-6.5-5-16-6.5-27-6v40c11-.5 20.500 1 27 6z", t["page"], t.get("soft", 1)) + fill("M54 38c6.5-5 16-6.5 27-6v40c-11-.5-20.500 1-27 6z", t["shade"], t.get("soft", 1)) + fill("M65.5 32.7h8.5v20l-4.25-3.9l-4.25 3.9z", t["ribbon"]) + line_("M33 43.5c5.500 0 10.500 .9 14.500 2.800M33 51.500c5.500 0 10.500 .9 14.500 2.800M33 59.500c5.500 0 10.500 .9 14.500 2.800", t["text"], 2.2)
def bookmark(t): return fill("M54 67.5L76 83V28a3 3 0 0 0 -3 -3H54z", t["mark"][0], t.get("soft", 1)) + fill("M54 67.5L32 83V28a3 3 0 0 1 3 -3h19z", t["mark"][1], t.get("soft", 1)) + line_("M42 39h24M42 48h16", t["ground"], 4)
def stack(t):
    def lying(x, y, w, c): return line_(f"M{x+w} {y}H{x+7}a7 7 0 0 0 0 14H{x+w}", c, 5) + box(x + 7.5, y + 3.9, w - 9.5, 6.2, t["paper"], 1, t.get("soft", 1))
    a, _, b, c = t["accents"]; return lying(27, 26, 50, a) + lying(33, 47, 50, b) + lying(25, 68, 52, c)
def listen(t): return box(39, 41, 30, 38, t["page"], 3, t.get("soft", 1)) + box(39, 41, 6, 38, t["spine"], 2.5) + line_("M50 53h13M50 61h9", t["ground"], 3) + line_("M28.5 58v-5C28.5 38.5 40 27 54 27s25.5 11.5 25.5 26v5", t["phones"], 5) + box(23.5, 55, 10, 19, t["phones"], 4.9) + box(74.5, 55, 10, 19, t["phones"], 4.9)
def growing(t):
    stem, one, two, pot = t["plant"]
    return line_("M54 71V47", stem, 4) + fill("M54 49C54 37 45 29.5 29 29.5c0 15 8.5 23.5 25 23.5z", one) + fill("M54 58c0-11 8.5-18 24-18c0 14-8 22-24 22z", two) + fill("M52.8 71.3c-6.300-3.700-14.500-4.700-24.800-4.100V80c10.300-.6 18.500 .4 24.800 4.100z", pot) + fill("M55.200 71.300c6.300-3.700 14.500-4.700 24.800-4.100V80c-10.300-.6-18.500 .4-24.800 4.100z", pot)
def theme(ground, page, shade, text, accents, ribbon, mark, plant, board=None, paper="#FFFFFF", spine=None, phones=None):
    lighter = "#" + "".join(f"{int(int(mark[i:i+2], 16) * .8 + 255 * .2):02X}" for i in (1, 3, 5))
    return dict(ground=ground, page=page, shade=shade, text=text, accents=accents, ribbon=ribbon, mark=(mark, lighter if mark != "#FFFFFF" else "#C4C8CE"), plant=plant, board=board or shade, paper=paper, spine=spine or accents[1], phones=phones or accents[2])
THEMES = {
    "nord": theme("#2E3440", "#ECEFF4", "#D8DEE9", "#81A1C1", ("#88C0D0", "#81A1C1", "#EBCB8B", "#BF616A"), "#BF616A", "#BF616A", ("#8FBCBB", "#A3BE8C", "#8FBCBB", "#D08770")),
    "snow": theme("#ECEFF4", "#5E81AC", "#81A1C1", "#D8DEE9", ("#5E81AC", "#88C0D0", "#D08770", "#BF616A"), "#EBCB8B", "#5E81AC", ("#4C566A", "#5E81AC", "#88C0D0", "#BF616A"), "#4C566A", spine="#3F5F86"),
    "ocean": theme("#13283A", "#E6F1F8", "#BCD5E6", "#6F9DBF", ("#7FB6DE", "#4C82AE", "#F2C879", "#E58B6B"), "#E58B6B", "#7FB6DE", ("#7FB6DE", "#7FB6DE", "#4C82AE", "#F2C879")),
    "forest": theme("#1E2B25", "#EEF2E6", "#CDD8C4", "#7FA088", ("#8DBE9B", "#5F8F74", "#E9CF87", "#D08770"), "#D08770", "#8DBE9B", ("#8DBE9B", "#8DBE9B", "#5F8F74", "#E9CF87")),
    "wine": theme("#3A1B26", "#F6E6E3", "#E0C4C2", "#B77F8A", ("#D88C9A", "#A2596C", "#F0C9A0", "#E8D3C8"), "#A83E55", "#D88C9A", ("#E8D3C8", "#D88C9A", "#F0C9A0", "#A2596C")),
    "ink": theme("#000000", "#FFFFFF", "#C4C8CE", "#7D828B", ("#FFFFFF", "#9AA1AB", "#D5D8DD", "#6E7681"), "#6E7681", "#FFFFFF", ("#D5D8DD", "#FFFFFF", "#9AA1AB", "#D5D8DD"), paper="#6E7681"),
}
CLASSIC = {
    "shelf": dict(ground="#2E3440", accents=("#88C0D0", "#81A1C1", "#EBCB8B", "#BF616A"), board="#D8DEE9"), "openBook": dict(ground="#3B4B3F", page="#EDE6D3", shade="#D9CFB4", ribbon="#B5533C", text="#A99F84"),
    "bookmark": dict(ground="#1F2A36", mark=("#7FB2C6", "#99C6D6")), "stack": dict(ground="#EDE3D0", accents=("#5B7553", "", "#C28A3A", "#8C3F3A"), paper="#FFFDF6"),
    "listen": dict(ground="#4A3F55", page="#E9DFF0", spine="#C9B6D8", phones="#EBCB8B"), "growing": dict(ground="#E4E0D2", plant=("#3F5D45", "#5E8464", "#8DB08A", "#8C5A3C")),
}
W = "#FFFFFF"; MONO = dict(mono=True, soft=.4, ground=W, page=W, shade=W, text=W, accents=(W,) * 4, ribbon=W, mark=(W, W), plant=(W, W, W, W), board=W, paper=W, spine=W, phones=W)
# The shelf is in the colours of Nord by itself, and the bookmark in those of the ocean, so these have the forest instead.
DRAWINGS = {"shelf": (shelf, .8, "snow ocean forest wine ink"), "openBook": (open_book, .9, "nord snow ocean wine ink"), "bookmark": (bookmark, .9, "nord snow forest wine ink"), "stack": (stack, .8, "nord snow ocean wine ink"), "listen": (listen, .86, "nord snow ocean forest ink"), "growing": (growing, .88, "nord snow ocean wine ink")}
snake = lambda n: "".join("_" + c.lower() if c.isupper() else c for c in n)
for name, (draw, scale, themes) in DRAWINGS.items():
    whole = lambda t: vector(108, f'<group android:scaleX="{scale}" android:scaleY="{scale}" android:pivotX="54" android:pivotY="54">\n{draw(t)}\n</group>'); write(f"drawable/ic_mono_{snake(name)}.xml", whole(MONO))
    for k, t in [("classic", CLASSIC[name])] + [(x, THEMES[x]) for x in themes.split()]:
        file = f"{snake(name)}_{k}"; ground = t["ground"]
        write(f"drawable/ic_bg_{file}.xml", vector(108, f'<path android:pathData="M0 0h108v108H0z" android:fillColor="{ground}"/>')); write(f"drawable/ic_fg_{file}.xml", whole(t))
        write(f"mipmap-anydpi/ic_launcher_{file}.xml", f'<?xml version="1.0" encoding="utf-8"?>\n<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android"><background android:drawable="@drawable/ic_bg_{file}"/><foreground android:drawable="@drawable/ic_fg_{file}"/><monochrome android:drawable="@drawable/ic_mono_{snake(name)}"/></adaptive-icon>\n')
write("drawable/ic_mono_matte.xml", vector(108, matte("#FFFFFF", "#99FFFFFF", "#FFFFFF")))
write("drawable/ic_mono.xml", vector(108, book("#FFFFFF", "#FFFFFF", "#FFFFFF")))
n = lambda d, extra: f'<vector xmlns:android="http://schemas.android.com/apk/res/android" android:width="24dp" android:height="24dp" android:viewportWidth="24" android:viewportHeight="24"><path android:pathData="{d}" {extra}/></vector>\n'
line = 'android:strokeColor="#FFFFFF" android:strokeWidth="2" android:strokeLineCap="round" android:strokeLineJoin="round" android:fillColor="#00000000"'
write("drawable/ic_note.xml", n("M12 7v14M3 18a1 1 0 0 1-1-1V4a1 1 0 0 1 1-1h5a4 4 0 0 1 4 4 4 4 0 0 1 4-4h5a1 1 0 0 1 1 1v13a1 1 0 0 1-1 1h-6a3 3 0 0 0-3 3 3 3 0 0 0-3-3z", line))
write("drawable/ic_play.xml", n("M8 5v14l11-7z", 'android:fillColor="#FFFFFF"')); write("drawable/ic_pause.xml", n("M7 5h3.5v14H7zM13.5 5H17v14h-3.5z", 'android:fillColor="#FFFFFF"'))
write("drawable/ic_back.xml", n("M3 12a9 9 0 1 0 9-9 9.75 9.75 0 0 0-6.74 2.74L3 8M3 3v5h5", line)); write("drawable/ic_forward.xml", n("M21 12a9 9 0 1 1-9-9c2.52 0 4.93 1 6.74 2.74L21 8M21 3v5h-5", line))
write("drawable/ic_search.xml", n("M21 21l-4.34-4.34M11 19a8 8 0 1 0 0-16 8 8 0 0 0 0 16z", line)); write("drawable/ic_drive.xml", n("M22 12H2M5.45 5.11L2 12v6a2 2 0 0 0 2 2h16a2 2 0 0 0 2-2v-6l-3.450-6.890A2 2 0 0 0 16.760 4H7.240a2 2 0 0 0-1.790 1.110zM6 16h.01M10 16h.01", line)); write("drawable/ic_headphones.xml", n("M3 14h3a2 2 0 0 1 2 2v3a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-7a9 9 0 0 1 18 0v7a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3", line)); write("drawable/ic_scan.xml", n("M3 7V5a2 2 0 0 1 2-2h2M17 3h2a2 2 0 0 1 2 2v2M21 17v2a2 2 0 0 1-2 2h-2M7 21H5a2 2 0 0 1-2-2v-2M8 7v10M12 7v10M17 7v10", line))
for i in ("play", "back", "search", "drive", "headphones", "scan", "note"):
    src = open(f"{RES}/drawable/ic_{i}.xml").read().replace("#FFFFFF", "#1B3FA8"); write(f"drawable/shortcut_{i}.xml", src)
print("icons written")
