# The app's own screens

One rule for each kind of thing, in `app/src/main/res/values/themes.xml` and `colors.xml`. `UiStyleTest` fails when a layout goes its own way. For the dashboards on the bike, see [dashes](dashes/README.md).

## Buttons

| Kind | Style | When |
|---|---|---|
| **Primary** | `Widget.OpenCfMoto.Button.Primary` | The one thing to do on a screen or a card. A blue pill, 56 dp |
| **Secondary** | `Widget.OpenCfMoto.Button.Secondary`, or `SetupButton` across a card | Everything else. An outline, 48 dp. One of several to choose from has the blue ground |
| **Text** | `Widget.OpenCfMoto.Button.Text` | In a header, or under the primary button. Blue |
| **Icon** | `Widget.Material3.Button.IconButton`, 48 dp | With `iconOnly`, which also gives it a name for TalkBack |

Side by side they are 8 dp apart. A button never sets its own size, colour or corners.

## Choosing

- **On or off** is a switch (`SetupSwitch`), never two buttons.
- **One of a list** is a row with its value and an arrow, whose options float over it (`PickRow`, `SettingsList.choice`).
- **One of two or three,** where seeing them all helps, is a row of secondary buttons.

## Text

Aun Sans. Heavier text uses its SemiBold or Bold file, not `textStyle`.

| Size | For |
|---|---|
| 28 | A page of the setup guide |
| 24 bold | A tab |
| 20 bold | A screen, in its header (`setScreen`), and a dialog |
| 17 semibold | A card (`CardTitle`) or something to pick; 17 bold on a primary button |
| 16 | Rows, switches, the name of a setting, text fields |
| 14 | What explains it (`SetupHint`), values, other buttons |
| 12 | Fine print, the tab bar, the log |

## Cards and fields

- Cards have 20 dp corners, 16 dp inside, and are 10 dp apart; the screen's edge is 16 dp.
- Text fields are `Widget.OpenCfMoto.Field`, which the theme gives to every one, in dialogs too.
- Blue is for what can be pressed. Green, yellow and red are only for a state.

## Looking at them all

`EveryScreenTest` takes a picture of every screen, on an emulator: `-e screens yes`, then look in the app's `files/screens`.
