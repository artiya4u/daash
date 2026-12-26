# The app's own screens

[Material Design 3](https://m3.material.io) as Google's library brings it. Ours are only the blue, the font (Aun Sans) and taller buttons, for gloves. The rules are in `app/src/main/res/values/themes.xml`; `UiStyleTest` fails when a layout goes its own way. For the dashboards on the bike, see [dashes](dashes/README.md).

## Light and dark

The app follows the phone, unless light or dark is chosen in its Settings (`AppTheme`). Every colour has one name and two values, in `values/colors.xml` and `values-night/colors.xml`; `AppColorsTest` checks the contrast of both. A colour is never written in a layout.

- By day text is darker than Material asks, at least 6.5:1, and ordinary text one step heavier (`font/body.xml`), for the sun.
- The main screen changes only when nothing is connected: making it again ends a mirrored picture (`MainActivity.followColours`, `LightDarkTest`).
- What lies over the dash's picture is always dark (`HudViewActivity`).

## Buttons

| Kind | Style | When |
|---|---|---|
| **Filled** | `Widget.OpenCfMoto.Button.Primary` | The one thing to do on a screen |
| **Outlined** | `Widget.OpenCfMoto.Button.Secondary`, or `SetupButton` across a page | Everything else. One of several to choose from is filled softly while `isSelected` |
| **Text** | `Widget.OpenCfMoto.Button.Text` | In a header, or under the filled one |
| **Remove** | `Widget.OpenCfMoto.Button.Text.Remove` | Takes something away. Red, under the others |
| **Icon** | `Widget.Material3.Button.IconButton`, 48 dp | With `iconOnly`, which also gives it a name for TalkBack |

52 dp across a page, 48 dp side by side, 8 dp apart. A button never sets its own size, colour or corners.

## Choosing

- **On or off** is a switch (`SetupSwitch`), never two buttons.
- **One of a list** is a row with its value and an arrow, whose options float over it (`PickRow`, `SettingsList.choice`).
- **One of two or three,** where seeing them all helps, is a card each with a radio button, the chosen one tinted with a blue edge (`bg_choice`: what the dash shows, the bikes, the designs), or a row of outlined buttons.

## Text

Aun Sans. Heavier text uses its SemiBold or Bold file, not `textStyle`.

| Size | For |
|---|---|
| 28 | A page of the setup guide |
| 24 | Figures of a ride |
| 22 semibold | A screen or tab, and a dialog |
| 16 | Rows, switches, text fields; semibold on a button across the page and on a part's title |
| 14 | What explains it (`SetupHint`), values, other buttons; semibold and blue over a group |
| 12 | Fine print, the tab bar, the log |

## Cards and fields

- Lists and settings lie on the page itself, without a card (`SettingsList`, `Section`), with a line between groups of settings.
- A filled card, with 16 dp corners, is for something of its own: the bike, a warning, this ride, a design (`Card.Filled`, `Tile`).
- A list that can grow long shows its last few and opens a screen of its own (`RidesActivity`).
- The screen's edge is 16 dp.
- Text fields are `Widget.OpenCfMoto.Field`, which the theme gives to every one, in dialogs too.
- Blue is for what can be pressed. Green, yellow and red are only for a state.

## Looking at them all

`EveryScreenTest` takes a picture of every screen, on an emulator: `-e screens yes`, then look in the app's `files/screens`.
