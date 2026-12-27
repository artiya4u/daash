#!/usr/bin/env python3
"""The name DAASH in Aun Sans Bold, as outlines, on its own blue so it can stand on any page: docs/logo.svg. Needs fonttools."""
from pathlib import Path
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parent.parent
font = TTFont(ROOT / 'app/src/main/res/font/aun_sans_bold.ttf')
glyphs, names, height = font.getGlyphSet(), font.getBestCmap(), font['OS/2'].sCapHeight
SIDE, OVER = 420, 300   # around the letters
x, paths = SIDE, []
for i, letter in enumerate('DAASH'):
    glyph, pen = glyphs[names[ord(letter)]], SVGPathPen(glyphs, ntos=lambda v: str(round(v)))
    glyph.draw(TransformPen(pen, (1, 0, 0, -1, x, height + OVER)))
    paths.append(f'<path fill="{"#bcd4ff" if i in (1, 2) else "#fff"}" d="{pen.getCommands()}"/>')
    x += glyph.width
w, h = round(x + SIDE), height + 2 * OVER
(ROOT / 'docs/logo.svg').write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" role="img" aria-label="DAASH">'
                                    f'<rect width="{w}" height="{h}" rx="180" fill="#06296a"/>{"".join(paths)}</svg>\n')

# The app's icon as phones show it, from the app's own files: docs/icon.svg, for the README and the website.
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
