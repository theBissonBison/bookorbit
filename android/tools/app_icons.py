#!/usr/bin/env python3
"""Draws the app's launcher icons: an open book with a moon at the closest point of its orbit. Eight glossy sets and nine matte ones.

Usage: app_icons.py <res folder>
"""
import os, sys
RES = sys.argv[1]
SETS = {  # background from, to; pages; orbit; moon
    "blue": ("#1B3FA8", "#0A1440", "#F4F8FF", "#7FB4FF", "#FFE7A8"), "nord": ("#4C566A", "#2E3440", "#ECEFF4", "#88C0D0", "#EBCB8B"), "gilded": ("#2A2110", "#0B0905", "#F3DCA0", "#E6C275", "#FFF3CE"),
    "aurora": ("#13506B", "#2B1B5A", "#EAFBF6", "#7BE0C3", "#F7B7E8"), "eclipse": ("#1C1C22", "#000000", "#D7D9E0", "#8A8E9C", "#FFB35C"),
    "rose": ("#A33A6B", "#3A1038", "#FFF1F5", "#FFB3CF", "#FFE3C2"), "emerald": ("#12734F", "#06281D", "#F0FFF7", "#7FE3B0", "#FFE9A6"), "silver": ("#8C97A6", "#3B4350", "#FFFFFF", "#E2E8F0", "#FFFFFF"),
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
