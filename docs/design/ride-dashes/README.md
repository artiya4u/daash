# Speed, Route and Tour

Terminal shows everything. These three each answer one question, and leave out what doesn't help with it.

| Design | The question | How it answers |
|---|---|---|
| **Speed** | How fast am I going? | The figure takes all the height. The bar at the edge can be read without looking straight at it. A turn takes the corner over only in its last kilometre |
| **Route** | Where do I turn? | The arrow is a road sign, and the distance is next to it. The bar empties over the last 500 m, so the moment to turn is seen, not worked out |
| **Tour** | How is the day going? | Time since the last break, with a bar that fills in two hours. Daylight left, sunset, altitude, average speed and all of today's km |

All three use Barlow Condensed Bold, drawn after road signs and number plates: its figures are tall for their width, and all as wide as each other (`scripts/tabular_digits.py`), so a number doesn't shift as it changes. Colour always means the same: blue is speed or a road sign, yellow is what to act on.

The turns come from Google Maps through Android Auto (`NextTurn.kt`). Choosing Route switches them on, and they start with the next connection. A break is a stop of 3 minutes, when the ride is saved (`TripRecorder.kt`).

`node docs/design/build.mjs` builds them into the app. The new readings are `turn` (1 to 8, in the order of `NextTurn.Kind`), `turn_near` (the same, in the last km), `turn_m`, `turn_near_m`, `turn_km`, `turn_exit`, `day_km` and `daylight`.
