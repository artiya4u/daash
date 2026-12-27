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
    paths.append(f'<path fill="{"#a8c7fa" if i in (1, 2) else "#fff"}" d="{pen.getCommands()}"/>')
    x += glyph.width
w, h = round(x + SIDE), height + 2 * OVER
(ROOT / 'docs/logo.svg').write_text(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {w} {h}" role="img" aria-label="DAASH">'
                                    f'<rect width="{w}" height="{h}" rx="180" fill="#0a48ae"/>{"".join(paths)}</svg>\n')
