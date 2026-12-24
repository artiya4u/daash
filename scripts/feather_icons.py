#!/usr/bin/env python3
"""Feather icons (MIT, https://feathericons.com) -> Android vector drawables.

  python3 scripts/feather_icons.py <folder with the .svg files>

Writes ic_<name>.xml for the names below; run it again after adding one.
"""
import pathlib, re, sys, xml.etree.ElementTree as ET

# drawable name -> Feather name (same name when it is just listed)
APP = {n.replace("-", "_"): n for n in """activity alert-triangle arrow-left battery-charging bell bluetooth book-open briefcase camera check check-circle chevron-down chevron-left
chevron-right chevron-up clock crosshair download file-text heart help-circle home info map
map-pin maximize mic monitor moon more-horizontal navigation refresh-cw rotate-ccw rotate-cw search settings
sliders smartphone star trash-2 upload wifi x power alert-circle""".split()}
APP |= {"expand_more": "chevron-down", "expand_less": "chevron-up", "qr": "maximize", "ride": "navigation",
        "devices": "list", "stop": "square", "fab_compass": "compass", "fab_fit": "maximize",
        "fab_gps": "crosshair", "fab_menu": "more-vertical", "fab_minus": "minus", "fab_plus": "plus", "fab_voice": "volume-2"}
# Drawables that were grey by default keep it.
TINT = {"chevron_right": "@color/text_secondary", "expand_more": "@color/text_secondary", "expand_less": "@color/text_secondary"}


def num(v):
    return f"{float(v):g}"


def path(e):
    t, a = e.tag.split("}")[-1], e.attrib
    if t == "path":
        return a["d"]
    if t == "line":
        return f"M{a['x1']},{a['y1']}L{a['x2']},{a['y2']}"
    if t in ("polyline", "polygon"):
        p = re.split(r"[ ,]+", a["points"].strip())
        pts = [f"{x},{y}" for x, y in zip(p[::2], p[1::2])]
        return "M" + "L".join(pts) + ("Z" if t == "polygon" else "")
    if t in ("circle", "ellipse"):
        cx, cy = float(a["cx"]), float(a["cy"])
        rx, ry = float(a.get("r", a.get("rx", 0))), float(a.get("r", a.get("ry", 0)))
        return f"M{num(cx - rx)},{num(cy)}a{num(rx)},{num(ry)} 0 1,0 {num(2 * rx)},0a{num(rx)},{num(ry)} 0 1,0 {num(-2 * rx)},0z"
    if t == "rect":
        x, y, w, h, r = (float(a.get(k, 0)) for k in ("x", "y", "width", "height", "rx"))
        c = lambda dx, dy: f"a{num(r)},{num(r)} 0 0,1 {num(dx)},{num(dy)}" if r else ""
        return (f"M{num(x + r)},{num(y)}h{num(w - 2 * r)}{c(r, r)}v{num(h - 2 * r)}{c(-r, r)}"
                f"h{num(2 * r - w)}{c(-r, -r)}v{num(2 * r - h)}{c(r, -r)}z")
    raise ValueError(t)


def vector(svg, name, tint):
    out = ['<?xml version="1.0" encoding="utf-8"?>', f"<!-- Feather icon \"{name}\" (MIT, see licenses/MIT-Feather.txt). Made by scripts/feather_icons.py. -->",
           '<vector xmlns:android="http://schemas.android.com/apk/res/android"', '    android:width="24dp" android:height="24dp"' + (f' android:tint="{tint}"' if tint else ""),
           '    android:viewportWidth="24" android:viewportHeight="24">']
    for e in ET.parse(svg).getroot():
        out.append(f'    <path android:pathData="{path(e)}" android:strokeColor="#FFFFFF" android:strokeWidth="2"\n'
                   '        android:strokeLineCap="round" android:strokeLineJoin="round" />')
    return "\n".join(out + ["</vector>", ""])


if __name__ == "__main__":
    src = pathlib.Path(sys.argv[1])
    dst = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/res/drawable"
    for d, f in APP.items():
        (dst / f"ic_{d}.xml").write_text(vector(src / f"{f}.svg", f, TINT.get(d)), encoding="utf-8")
