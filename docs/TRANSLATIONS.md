# Translations

The app follows the **phone language**, unless another is chosen in its Settings tab, under **Language** (on Android 13+ also in *Settings → Apps → DAASH → Language*).

It comes in five languages:

| Folder | Language |
|--------|----------|
| `app/src/main/res/values/` | English (source of truth) |
| `values-it/` | Italiano |
| `values-es/` | Español |
| `values-ca/` | Català |
| `values-th/` | ไทย |

## How to improve a translation

1. Edit the files in `app/src/main/res/values-<lang>/`.
2. **Keep `name="…"` keys unchanged** — translate the text between the tags.
3. Preserve Android placeholders exactly: `%1$s`, `%2$d`, `\n`, and escaped apostrophes (`\'`).
4. Leave brand / model tokens alone when they are product names (CFMoto, Android Auto, GPX, bike codes like `800NK`).

Missing keys fall back to English automatically.

## Adding a new language

1. Add `<locale android:name="xx"/>` in `app/src/main/res/xml/locales_config.xml`, and its name in `Language.kt`.
2. Copy `values/strings.xml` → `values-xx/strings.xml` and translate.
3. Mention the new locale in the PR description.

## Notes for maintainers

- English source: `app/src/main/res/values/strings.xml`.
- New UI copy must be added there first, then mirrored into each `values-*` (or left for English fallback until translated).
- Diagnostic **Logs** lines stay English on purpose so support can read shared logs.
