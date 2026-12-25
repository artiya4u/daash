# Terminal: a dash that looks like htop

One screen, no map, everything DAASH can read without extra hardware. Night is a dark terminal, day is the same one with a light theme for sunlight.

| File | What it is |
|---|---|
| `terminal.rsdash` | The design. Open it in `tools/dash-editor/` or import it in the app |
| `terminal-noche.jpg`, `terminal-dia.jpg` (and `-2x`) | Previews, 800×416 and 1600×832, drawn by `tools/dash-editor/render.js` from the finished file |
| `design.js` | The design: colours, positions, layers and test values |
| `build.mjs` | Builds the two above. `node build.mjs`, or `node build.mjs --tests <folder>` to also draw the edge cases |

Since version 3 it only opens in DAASH: it uses readings that other apps don't have (format 3). The font is Share Tech Mono (SIL Open Font License, already in `tools/dash-editor/fonts`).

## Layout

The canvas is 800×416, but the readings end at y = 334 (`content` in the pack), and the app leaves out what is under it and makes the rest bigger. On a Zontes 368G (1280×528) that fills the screen. The Zontes 125X puts its own strip over everything below y = 326, and below y = 284 to the right of x = 676, so there the whole canvas is used and the prompt line is hidden.

| Where | Shown as | Reading (`bind`) |
|---|---|---|
| Header | clock | `clock` |
| Left | big figure and SPD meter | `speed` |
| Right meters | VOLT, AVG, MAX, ALT, OUT | `volt`, `avg_kmh`, `max_kmh`, `altitude`, `outside` |
| RIDE | TRIP, MOVING, STOPPED, TURN IN | `trip_km`, `ride_min`, `stopped_min`, `next_turn_m` |
| BIKE | BATTERY (LOW, OK or CHARGING), LOWEST, HIGHEST | `volt`, `volt_low`, `volt_high` |
| PHONE | BATTERY, TEMP, GPS (accuracy) | `phone_battery`, `phone_temp`, `gps_m` |
| Bottom bar | HDG with compass point, RAIN IN, SUNSET | `heading`, `rain_min`, `sunset` |

## When something is missing

- No voltage (no keyless code, or the box is out of reach): BIKE says "no keyless reading".
- Any other reading: `--` in its place, with an empty meter. RAIN IN is also `--` when no rain is expected in the next 3 hours.

## Meter ranges

SPD, AVG and MAX follow the full scale set for the bike. VOLT runs from 11 to 15.2 V: red under 11.8, yellow to 12.4, green to 14.9. BATTERY says LOW under 12 V and CHARGING from 13.2 V, when the engine is running. OUT runs from -10 to 45 °C.
