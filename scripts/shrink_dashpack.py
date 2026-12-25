#!/usr/bin/env python3
"""Prepare a RideScreen dash design (.rsdash) for the app: pictures as WebP, and only the part above the strip that the
Zontes 125X covers (y = 334), so on other dashes it fills the screen.

    python3 scripts/shrink_dashpack.py <design.rsdash> [quality]      (needs Pillow)

It goes to app/src/main/assets/dashpacks/, and with that it is in the app's list. Check first that it makes sense with
the readings the app has (no engine data), and that its fonts are in DashPack.FONTS."""
import io
import json
import pathlib
import sys
import zipfile

from PIL import Image

CONTENT = 334

src = pathlib.Path(sys.argv[1])
quality = int(sys.argv[2]) if len(sys.argv) > 2 else 86
pack = zipfile.ZipFile(src)
manifest = json.loads(pack.read("dash.json"))
manifest.setdefault("content", CONTENT)

pictures, names = {}, {}
for name in pack.namelist():
    if not name.lower().endswith((".png", ".jpg", ".jpeg", ".webp")):
        continue
    data = pack.read(name)
    out = io.BytesIO()
    Image.open(io.BytesIO(data)).save(out, "WEBP", quality=quality, method=6)
    new = name.rsplit(".", 1)[0] + ".webp"
    names[name], pictures[new] = (new, out.getvalue()) if out.tell() < len(data) else (name, data)
    if names[name] == name:
        pictures[name] = pictures.pop(new, data)


def renamed(o):
    if isinstance(o, dict):
        return {k: renamed(v) for k, v in o.items()}
    if isinstance(o, list):
        return [renamed(v) for v in o]
    return names.get(o, o) if isinstance(o, str) else o


dst = pathlib.Path(__file__).resolve().parent.parent / "app/src/main/assets/dashpacks" / src.name
with zipfile.ZipFile(dst, "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("dash.json", json.dumps(renamed(manifest), ensure_ascii=False, separators=(",", ":")))
    for name, data in pictures.items():
        z.writestr(name, data)
print(f"{src.name}: {src.stat().st_size // 1024} KB -> {dst.stat().st_size // 1024} KB")
