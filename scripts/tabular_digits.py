#!/usr/bin/env python3
"""Make a font's fixed-width digits (OpenType "tnum") its normal ones, so figures on the dash don't shift as they change.
The dash editor draws on a canvas, which can't ask for them, so it is done in the file.

    python3 scripts/tabular_digits.py <font.ttf> [...]      (needs fontTools)
"""
import sys

from fontTools.ttLib import TTFont

for path in sys.argv[1:]:
    font = TTFont(path)
    gsub = font["GSUB"].table
    swap = {}
    for feature in gsub.FeatureList.FeatureRecord:
        if feature.FeatureTag == "tnum":
            for i in feature.Feature.LookupListIndex:
                for sub in gsub.LookupList.Lookup[i].SubTable:
                    swap.update(getattr(getattr(sub, "ExtSubTable", sub), "mapping", {}))
    for table in font["cmap"].tables:
        for code in range(ord("0"), ord("9") + 1):
            if code in table.cmap:
                table.cmap[code] = swap.get(table.cmap[code], table.cmap[code])
    widths = {font["hmtx"][font.getBestCmap()[c]][0] for c in range(ord("0"), ord("9") + 1)}
    if len(widths) != 1:
        sys.exit(f"{path}: the digits still have different widths: {widths}")
    font.save(path)
    print(f"{path}: every digit is {widths.pop()} wide")
