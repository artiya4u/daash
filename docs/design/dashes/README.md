# The dashboard designs

Six designs, each made to answer one question. Drawn in `design.js`; `node docs/design/build.mjs` builds them into the app, and with `--tests <folder>` draws every case to look at.

| Design | The question | How it answers |
|---|---|---|
| **Terminal** | How is everything? | A monospaced terminal with speed, four meters (revs, coolant temperature, fuel, battery), the tyres and the phone's battery, then economy (right now while riding, the average standing still), trip and odometer: what a rider needs first is highest. With a route, the next turn, its distance and its road take the top line, so no reading makes way for it; yellow in its last kilometre |
| **Speed** | How fast am I going? | The figure takes all the height. The bar at the edge can be read without looking straight at it. A turn takes the corner over only in its last kilometre. Revs along the bottom and fuel, if the bike gives them |
| **Route** | Where do I turn? | The arrow is a road sign, with the distance and the road's name. The bar empties over the last 500 m, so the moment to turn is seen, not worked out. Without a route it is a speedometer, with the fuel if the bike gives it |
| **Tour** | How is the day going? | Time since the last break, phone battery left, today's km and average speed, and how long until sunset. Tyres and economy if the bike gives them, economy instead of the top speed |
| **Classic** | Can I just ride? | A round speedometer and a rev counter with needles, both as far as the bike goes. The needle says about how fast, the figure exactly. Between them today's km and the ride, or the next turn, and the time. A bike that doesn't give its revs has a clock with hands instead of the rev counter |
| **Photo** | Is this my bike? | The rider's own picture over the whole dash, and only what every ride needs at its edges: speed, time, today's km and how long the ride has been. Not fuel or engine temperature: the bike's own strip under the picture shows those. A turn in its last kilometre and a battery warning bring their own ground |

## Rules

- **Readable on the move.** No reading under 18 minutes of arc on a 7" dash seen from 70 cm (size 25 in the design). 20 is comfortable, 12 the least a glance can read.
- **Yellow means do something:** a turn in the last 500 m, 90 minutes without a break, an hour of light left, a battery running out, a tyre the bike itself warns about. Red is a battery that already has. On Terminal, revs and speed turn orange close to what the bike does (5/6 of its gauge) and red in the last 1/12; the coolant is orange from 105 °C and red from 110, where a 368G's own light comes on, or when the bike says so. Nothing is yellow or red when all is well, except Classic's needles.
- **No GPS says so,** instead of leaving a dash where the speed goes. At night the big figures aren't pure white.
- **Digits have a fixed width,** so a number doesn't shift as it changes (`scripts/tabular_digits.py`).

Speed, Route, Tour and Classic use Barlow Condensed Bold, drawn after road signs and number plates: tall for its width. Terminal uses Share Tech Mono.

## The gear

On a bike that gives its gear, every design shows it as a figure on its own ground (N is neutral): Terminal beside the revs, Speed at the end of the revs bar, Route beside the speed, Tour above the km/h, Classic beside the rev counter, Photo beside the speed. On a scooter, or a bike that doesn't tell, there is nothing and no gap. `gear_nav` is the gear only while there is a route.

## Canvas

800×416, but the readings end at y = 334 (`content`), and the app leaves out what is under it and makes the rest bigger. On a Zontes 368G (1280×528) that fills the screen. The Zontes 125X puts its own strip over everything below y = 326, and below y = 284 to the right of x = 676: nothing that matters goes there.

## Readings

TODAY, AVG and MAX are all of today's rides, saved or not. RIDE is the time riding since the last stop of 3 minutes. The turns and the road come from Google Maps through Android Auto (`NextTurn.kt`), once "Next turn" is on; choosing Route turns it on. Some readings exist only while they matter (`turn_soon`, `phone_low`, `volt_red`…), which is how a design changes colour: see `DashPackRenderer.value`.
