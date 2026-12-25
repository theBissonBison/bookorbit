#!/usr/bin/env python3
"""Writes ui/Lu.kt from Lucide SVG files (ISC licence).

Usage: icons.py <folder with lucide svg files> <output file>
Get the folder with: npm pack lucide-static && tar xzf lucide-static-*.tgz  (package/icons)
"""
import re, sys, xml.etree.ElementTree as ET

NAMES = """
activity align-justify align-left archive arrow-down arrow-down-to-line arrow-left arrow-right arrow-left-right arrow-up arrow-up-down arrow-up-right
audio-lines audio-waveform badge-check bell book book-a book-copy book-image book-open book-open-check book-plus book-text bookmark bookmark-plus bookmark-minus bot
calendar calendar-check camera camera-off captions car check chevron-down chevron-left chevron-right chevron-up chevrons-down chevrons-left-right chevrons-right chevrons-up-down circle circle-alert circle-check
circle-dashed circle-dot circle-help circle-pause circle-play circle-plus circle-user circle-x clock cloud-off coffee columns-2 columns-3 compass contrast copy crown
disc-3 download droplet ellipsis ellipsis-vertical expand external-link eye eye-off feather file file-audio file-down file-image file-pen file-plus file-text file-up filter flag flame folder folder-open folder-plus footprints
gallery-horizontal gallery-vertical gauge gem ghost gift git-fork glasses globe graduation-cap grid-2x2 grip-vertical
hammer hand hash headphones heart highlighter history hourglass house image image-plus images import info infinity
key-round keyboard landmark languages layers layers-2 layout-grid library lightbulb link list list-filter list-music list-ordered list-plus list-tree lock lock-open log-out
mail map map-pin medal message-circle mic minimize-2 minus monitor moon moon-star mountain mouse-pointer-click move-horizontal move-vertical
notebook-pen notebook-text package palette panel-bottom panel-top paperclip pause pen-line pencil percent pi pin pin-off play plug plus pointer power
qr-code quote radio refresh-ccw refresh-cw rocket rotate-ccw rotate-cw route rows-2 rows-3
save scan-barcode scan-line scan-text scissors scroll scroll-text search send server settings share-2 shell shield-check shuffle skip-back skip-forward sliders-horizontal sliders-vertical smartphone snail sparkle sparkles speaker square square-check square-dashed square-library square-pen star star-half step-back step-forward sticky-note sun sun-dim sun-moon
table-of-contents tag tags target text-cursor text-cursor-input text-search theater timer timer-off touchpad trash-2 trending-up triangle-alert trophy type
undo-2 unlink upload user user-round users vibrate volume-1 volume-2 wand wand-sparkles waves whole-word wifi wifi-off wrap-text x zap zoom-in zoom-out briefcase cup-soda orbit satellite a-large-small case-sensitive case-upper separator-horizontal drama badge-alert inbox arrow-big-right arrow-down-up fast-forward hand-metal calendar-days calendar-range swords award merge split waypoints magnet bell-dot check-check list-checks rows-4 grip house-wifi circle-stop flashlight hard-drive scan-face book-heart book-marked bookmark-check corner-up-right files gavel pen-tool rabbit repeat
""".split()

def num(x): return ("%.3f" % float(x)).rstrip("0").rstrip(".")

def to_path(el):
    t = el.tag.split("}")[1]; g = lambda k, d="0": float(el.get(k, d))
    if t == "path":
        # Shapes are joined into one path, where a leading "m" would count from the end of the shape before it.
        return re.sub(r"^m\s*(-?[\d.]+)[\s,]*(-?[\d.]+)\s*(?=(-?[\d.])?)", lambda m: f"M{m[1]} {m[2]}" + ("l" if m[3] else ""), el.get("d").strip())
    if t in ("circle", "ellipse"):
        rx = g("r") if t == "circle" else g("rx"); ry = g("r") if t == "circle" else g("ry"); cx, cy = g("cx"), g("cy")
        return f"M{num(cx-rx)} {num(cy)}a{num(rx)} {num(ry)} 0 1 0 {num(2*rx)} 0a{num(rx)} {num(ry)} 0 1 0 {num(-2*rx)} 0"
    if t == "line": return f"M{num(g('x1'))} {num(g('y1'))}L{num(g('x2'))} {num(g('y2'))}"
    if t == "rect":
        x, y, w, h = g("x"), g("y"), g("width"), g("height"); r = float(el.get("rx") or el.get("ry") or 0)
        if not r: return f"M{num(x)} {num(y)}h{num(w)}v{num(h)}h{num(-w)}z"
        a = f"a{num(r)} {num(r)} 0 0 1 "
        return (f"M{num(x+r)} {num(y)}h{num(w-2*r)}{a}{num(r)} {num(r)}v{num(h-2*r)}{a}{num(-r)} {num(r)}h{num(2*r-w)}{a}{num(-r)} {num(-r)}v{num(2*r-h)}{a}{num(r)} {num(-r)}z")
    if t in ("polyline", "polygon"):
        p = re.split(r"[\s,]+", el.get("points").strip())
        return "M" + "L".join(f"{p[i]} {p[i+1]}" for i in range(0, len(p), 2)) + ("z" if t == "polygon" else "")
    raise SystemExit(f"unknown shape {t}")

src, out = sys.argv[1], sys.argv[2]
rows, missing, by = [], [], []
for n in dict.fromkeys(NAMES):
    try: root = ET.parse(f"{src}/{n}.svg").getroot()
    except FileNotFoundError: missing.append(n); continue
    name = "".join(p[0].upper() + p[1:] for p in n.split("-"))
    if name[0].isdigit(): name = "I" + name
    rows.append(f'    val {name} by lu("{" ".join(to_path(e) for e in root)}")'); by.append(f'"{n}" to {name}')
open(out, "w").write("""package app.perigee.ui

import androidx.compose.ui.graphics.vector.ImageVector

// Generated by tools/icons.py from Lucide (https://lucide.dev, ISC licence). Do not edit by hand.
@Suppress("unused")
object Lu {
""" + "\n".join(rows) + "\n\n    /** Icons by Lucide's own names, for those the server names. */\n    fun named(name: String): ImageVector? = byName[name]?.invoke()\n    private val byName: Map<String, () -> ImageVector> by lazy { mapOf(" + ", ".join(b.replace(" to ", " to { ") + " }" for b in by) + ") }\n}\n")
print(len(rows), "icons; missing:", missing)
