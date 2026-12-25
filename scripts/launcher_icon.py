"""The app's icon (drawable/ic_launcher_*.xml): the bike's screen with the AA of DAASH in it.

Run: python3 scripts/launcher_icon.py   (needs fonttools)
"""
import pathlib
from fontTools.pens.boundsPen import BoundsPen
from fontTools.pens.svgPathPen import SVGPathPen
from fontTools.pens.transformPen import TransformPen
from fontTools.ttLib import TTFont

RES = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res"
FRAME_BLUE, INK, GROUND = "#4DA3FF", "#F2F4F7", "#0F1115"
W, H, R, STROKE = 56, 40, 7, 4.5   # the screen, centred in 108 x 108; its corners reach 33 from the centre, the edge of the safe circle
LETTERS_H, GAP = 21.5, 1.6           # height of the AA, and the space between them


def aa():
    font = TTFont(RES / "font/aun_sans_bold.ttf"); glyphs = font.getGlyphSet(); a = glyphs[font.getBestCmap()[ord("A")]]
    b = BoundsPen(glyphs); a.draw(b); x0, y0, x1, y1 = b.bounds
    k = LETTERS_H / (y1 - y0); w = (x1 - x0) * k
    out = ""
    for i in (0, 1):
        pen = SVGPathPen(glyphs, ntos=lambda v: f"{v:.2f}".rstrip("0").rstrip("."))
        left = 54 - w - GAP / 2 + i * (w + GAP)
        a.draw(TransformPen(pen, (k, 0, 0, -k, left - x0 * k, 54 + LETTERS_H / 2 + y0 * k)))
        out += pen.getCommands()
    return out


def frame():
    x, y, w, h = 54 - W / 2, 54 - H / 2, W - 2 * R, H - 2 * R
    return f"M{x + R:g},{y:g}h{w}a{R},{R} 0 0,1 {R},{R}v{h}a{R},{R} 0 0,1 -{R},{R}h-{w}a{R},{R} 0 0,1 -{R},-{R}v-{h}a{R},{R} 0 0,1 {R},-{R}z"


def art(line, ink):
    return (f'    <path android:pathData="{frame()}" android:strokeColor="{line}" android:strokeWidth="{STROKE}" android:strokeLineJoin="round" />\n'
            f'    <path android:pathData="{aa()}" android:fillColor="{ink}" />\n')


def write(name, note, body, size="android:width=\"108dp\" android:height=\"108dp\" android:viewportWidth=\"108\" android:viewportHeight=\"108\""):
    (RES / f"drawable/{name}.xml").write_text(
        f'<?xml version="1.0" encoding="utf-8"?>\n<!-- {note} (scripts/launcher_icon.py) -->\n'
        '<vector xmlns:android="http://schemas.android.com/apk/res/android"\n'
        f'    {size}>\n' + body + "</vector>\n")


if __name__ == "__main__":
    write("ic_launcher_foreground", "The bike's screen with the AA of DAASH", art(FRAME_BLUE, INK))
    write("ic_launcher_monochrome", "One colour: themed launcher icon and notifications", art("#FFFFFF", "#FFFFFF"))
    # Only the screen, without the space an icon needs around it: beside the name.
    w, h = W + STROKE, H + STROKE
    write("logo", "The app's icon without its background, to go beside the name",
          f'    <group android:translateX="{w / 2 - 54:g}" android:translateY="{h / 2 - 54:g}">\n{art(FRAME_BLUE, INK)}    </group>\n',
          f'android:width="{w:g}dp" android:height="{h:g}dp" android:viewportWidth="{w:g}" android:viewportHeight="{h:g}"')
