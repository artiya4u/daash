# Terminal: a dash that looks like htop

One screen, no map, every reading the `.rsdash` format has. Night is a dark terminal, day is the same one with a light theme for sunlight.

| File | What it is |
|---|---|
| `terminal.rsdash` | The design. Open it in `tools/dash-editor/` or import it in the app |
| `terminal-noche.jpg`, `terminal-dia.jpg` (and `-2x`) | Previews, 800×416 and 1600×832, drawn by `tools/dash-editor/render.js` from the finished file |
| `design.js` | The design: colours, positions, layers and test values |
| `build.mjs` | Builds the two above. `node build.mjs`, or `node build.mjs --tests <folder>` to also draw the edge cases |

It also opens in RideScreen AA 3.1 and RideScreen 1.5 for iPhone, where the format comes from. The font is Share Tech Mono (SIL Open Font License, already in `tools/dash-editor/fonts`).

## Layout

The canvas is 800×416. The bike's own dash covers everything below y = 326, and below y = 284 to the right of x = 676, so all the readings are above that. The prompt line under them is decoration.

| Where | Shown as | Reading (`bind`) |
|---|---|---|
| Header | clock | `clock` |
| Header | OBD ok / OBD off | on when any of `rpm`, `coolant`, `throttle`, `load` has a value |
| Left | big figure and SPD meter | `speed` |
| Right meters | RPM (×1000), THR, LOAD, TEMP, VOLT | `rpm`, `throttle`, `load`, `coolant`, `volt` |
| RIDE | TRIP, AVG, MAX, TURN IN | `trip_km`, `avg_kmh`, `max_kmh`, `next_turn_m` |
| ENGINE | INTAKE, BARO, ABS LOAD, REL THR | `intake`, `baro`, `absolute_load`, `relative_throttle` |
| GROUP | riders, FIRST, LAST, STOP IN | `group_count`, `group_first_km`, `group_last_km`, `group_stop_km` |
| Bottom bar | ALT, HDG with compass point, OUT, BAT (phone) | `altitude`, `heading`, `outside`, `phone_battery` |

## When something is missing

- No OBD: the right-hand meters change to AVG, MAX, ALT, HDG and BAT, and ENGINE says "no OBD link".
- Only `volt` (DAASH reads it from the keyless box): VOLT takes the place of the BAT meter; the phone's battery stays in the bottom bar.
- No group ride: GROUP says "no group ride".
- One reading missing: `--` in its place, with an empty meter.

## Meter ranges

SPD and RPM follow the full scale set for the bike. RPM turns yellow at 70 % of it and red at 85 %: that is a share of the scale, not the bike's real redline. TEMP runs from 40 to 130 °C (blue to about 60, green to about 106, yellow to about 116, then red) and VOLT from 10 to 16 V.
