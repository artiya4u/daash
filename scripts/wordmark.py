#!/usr/bin/env python3
"""The name DAASH in Aun Sans Bold, as outlines, for the README: docs/logo-light.svg and docs/logo-dark.svg. Needs fonttools."""
from pathlib import Path
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

ROOT = Path(__file__).resolve().parent.parent
font = TTFont(ROOT / 'app/src/main/res/font/aun_sans_bold.ttf')
glyphs, names, height = font.getGlyphSet(), font.getBestCmap(), font['OS/2'].sCapHeight
for theme, ink, blue in (('light', '#0e0f12', '#0a48ae'), ('dark', '#eceef2', '#a8c7fa')):
    x, paths = 0, []
    for i, letter in enumerate('DAASH'):
        glyph, pen = glyphs[names[ord(letter)]], SVGPathPen(glyphs, ntos=lambda v: str(round(v)))
        glyph.draw(TransformPen(pen, (1, 0, 0, -1, x, height)))
        paths.append(f'<path fill="{blue if i in (1, 2) else ink}" d="{pen.getCommands()}"/>')
        x += glyph.width
    (ROOT / f'docs/logo-{theme}.svg').write_text(
        f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 -12 {round(x)} {height + 24}" role="img" aria-label="DAASH">{"".join(paths)}</svg>\n')
