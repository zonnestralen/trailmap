# Tiles for Vandaag

Each app answers `call("tile")` on the address `<package>.tile` with JSON. Vandaag draws whatever is there, so every
field except `title` may be left out.

| Field | What |
|---|---|
| `label` | small line above, e.g. `Home from Rotterdam` |
| `value` | one large value, e.g. `52 min` |
| `title` | the message in a few words |
| `text` | one line of explanation |
| `extra` | a second, quieter line |
| `level` | `good`, `info` (something to do), `warn`, `bad` or `none` |
| `bars` | `{from, step, v:[...], unit}`: a value per `step` seconds from `from` (seconds since 1970); null = unknown |
| `rows` | `[{name, value, level, part}]`: part 0 to 1 draws a bar behind it |
| `nights` | `[{name, value, on}]`: a strip of days |
| `at` | when it was measured, in ms (default: now) |

To add a tile: a class that extends `TileProvider` in the app, `bash ../tile/add.sh <package> <class>` in its
`setup-android.sh` (or workflow), `tile/**` in the paths of its workflow, and `tile: true` in Vandaag's `Apps.java`.
