#!/usr/bin/env python3
"""The name DAASH in Aun Sans Bold, as outlines, on black so it can stand on any page: docs/logo.svg,
without it for the website: docs/wordmark.svg, and for the app's setup guide: drawable/wordmark.xml. Needs fonttools."""
from pathlib import Path
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parent.parent
font = TTFont(ROOT / 'app/src/main/res/font/aun_sans_bold.ttf')
glyphs, names, height = font.getGlyphSet(), font.getBestCmap(), font['OS/2'].sCapHeight
# D[AA]SH: the bike's screen around the AA, as in the app's icon. In font units.
LINE, PAD_X, PAD_Y, GAP, ROUND = 74, 96, 120, 84, 150   # the outline; inside it, beside and over the letters; outside it; its corners
def wordmark(left, top):
    """The letters and the outline, from [left]; its outline starts at [top]. Also the width and the height."""
    x, paths, base = left, [], top + LINE + PAD_Y + height
    def bounds(letter):
        pen = BoundsPen(glyphs); glyphs[names[ord(letter)]].draw(pen); return pen.bounds
    def put(letter, at, colour):   # its ink starts at [at]
        pen = SVGPathPen(glyphs, ntos=lambda v: str(round(v)))
        glyphs[names[ord(letter)]].draw(TransformPen(pen, (1, 0, 0, -1, at - bounds(letter)[0], base)))
        paths.append(f'<path fill="{colour}" d="{pen.getCommands()}"/>')
        return at + bounds(letter)[2] - bounds(letter)[0]
    x = put('D', x, '#fff') + GAP
    box = x
    x = put('A', x + LINE + PAD_X, '#fff')
    x = put('A', x + 24, '#fff') + PAD_X + LINE
    tall = height + 2 * (PAD_Y + LINE)
    paths.append(f'<rect x="{round(box + LINE / 2)}" y="{round(top + LINE / 2)}" width="{round(x - box - LINE)}" height="{round(tall - LINE)}" rx="{ROUND}" fill="none" stroke="#4da3ff" stroke-width="{LINE}"/>')
    x = put('S', x + GAP, '#fff')
    x = put('H', x + 76, '#fff')
    return ''.join(paths), x - left, tall

head = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {} {}" role="img" aria-label="DAASH">'
body, w, h = wordmark(0, 0)
(ROOT / 'docs/wordmark.svg').write_text(head.format(round(w), round(h)) + body + '</svg>\n')   # for the website, on its blue
# The same for the app: letters in the text colour, so it is right in light and dark.
import re
def app_path(m):
    return f'    <path android:pathData="{m[1]}" android:fillColor="@color/text_primary" />\n'
r = re.search(r'<rect x="(\d+)" y="(\d+)" width="(\d+)" height="(\d+)"', body)
rx, ry, rw, rh = map(int, r.groups())
a, iw, ih = f'a{ROUND},{ROUND} 0 0,1 ', rw - 2 * ROUND, rh - 2 * ROUND
box = f'M{rx + ROUND},{ry}h{iw}{a}{ROUND},{ROUND}v{ih}{a}-{ROUND},{ROUND}h-{iw}{a}-{ROUND},-{ROUND}v-{ih}{a}{ROUND},-{ROUND}z'
TALL = 44   # dp
(ROOT / 'app/src/main/res/drawable/wordmark.xml').write_text(
    '<?xml version="1.0" encoding="utf-8"?>\n<!-- The name, with the bike\'s screen around the AA (scripts/wordmark.py) -->\n'
    '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
    f'    android:width="{round(TALL * w / h)}dp" android:height="{TALL}dp" android:viewportWidth="{round(w)}" android:viewportHeight="{round(h)}">\n'
    + ''.join(app_path(m) for m in re.finditer(r'<path fill="#fff" d="([^"]+)"/>', body))
    + f'    <path android:pathData="{box}" android:strokeColor="#4DA3FF" android:strokeWidth="{LINE}" />\n</vector>\n')
SIDE, OVER = 400, 200   # around it
body, w, h = wordmark(SIDE, OVER)
w, h = round(w + 2 * SIDE), round(h + 2 * OVER)
(ROOT / 'docs/logo.svg').write_text(head.format(w, h) + f'<rect width="{w}" height="{h}" rx="180" fill="#000"/>{body}</svg>\n')

# The app's icon as phones show it, from the app's own files: docs/icon.svg, for the browser tab of the website.
import xml.etree.ElementTree as ET
A = '{http://schemas.android.com/apk/res/android}'
def colour(c): return '#' + c[-6:]
shapes = []
for part in ('background', 'foreground'):
    for p in ET.parse(ROOT / f'app/src/main/res/drawable/ic_launcher_{part}.xml').getroot().iter('path'):
        fill, stroke = p.get(A + 'fillColor'), p.get(A + 'strokeColor')
        line = f' stroke="{colour(stroke)}" stroke-width="{p.get(A + "strokeWidth")}" stroke-linejoin="round"' if stroke else ''
        shapes.append(f'<path fill="{colour(fill) if fill else "none"}"{line} d="{p.get(A + "pathData")}"/>')
# A launcher shows the middle 72 of the 108.
(ROOT / 'docs/icon.svg').write_text('<svg xmlns="http://www.w3.org/2000/svg" viewBox="18 18 72 72"><clipPath id="c"><rect x="18" y="18" width="72" height="72" rx="17"/></clipPath>'
                                    f'<g clip-path="url(#c)">{"".join(shapes)}</g><rect x="18.5" y="18.5" width="71" height="71" rx="16.5" fill="none" stroke="#3a4150"/></svg>\n')
