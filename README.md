# javdex

**Shelf** (the app's name on the tablet): an Android tablet app to browse JAV titles, keep a watch list and play them through Real-Debrid.
Personal use only, adults only.

## What it does

- **Browse**: Popular (newest titles already released), New (newest added to ThePornDB), Tags, and search
  by code, title or actress. Tag chips filter what is loaded.
- **Title**: cover, actresses, tags, date, length, studio. Buttons: Play, To watch, Rate (1-5 stars).
- **Play**: Sukebei torrents for the title's code, by seeders. The top 6 are checked on Real-Debrid
  ("RD cached ✓" plays at once). The pick is added to Real-Debrid and its biggest video plays in Media3.
- **My list**: To watch, Watched (at 80% played or when rated), Ratings and Recently played. Kept in
  `shelf.json` in the app's own storage. There is no server and no sync.
- **Settings**: the ThePornDB API key and the Real-Debrid token. They are typed in the app and kept in
  private preferences, never in the build.

The window has `FLAG_SECURE` (no screenshots, blank in Recents), and playback pauses when the app leaves the screen.

## Services

| service | used for | notes |
|---|---|---|
| [ThePornDB](https://theporndb.net) `/jav` | titles, covers, tags, search | `/jav` has no popularity sort and no tag filter. Popular uses `orderBy=recently_released&date=<today>&date_operation=<=`. Parallel calls get HTTP 429. |
| [Sukebei](https://sukebei.nyaa.si) RSS | torrents for a code | same format as Nyaa |
| [Real-Debrid](https://real-debrid.com) | cache check, download, stream link | `instantAvailability` is disabled, so a cache check adds the magnet and deletes it again if it isn't ready. Torrents not picked are removed when the sheet closes. |

## Build

Windows, JDK 17, Android SDK in `local.properties`:

```
gradlew.bat testDebugUnitTest assembleDebug
```

On the dojo PC, builds go through `C:\dojo\code\dojo\lock.py build -- .\gradlew.bat ...`.
Install: `adb -s <tablet> install -r app\build\outputs\apk\debug\app-debug.apk`.

## Tests

- `DataTest`: parsers, the Real-Debrid flow with a fake HTTP layer, the list file and load cancelling.
- `ClickTest`: To watch and Rate redraw the screen.
- `ShotsTest`: Roborazzi screenshots of every screen.

The fakes in `Fakes.kt` and all screenshots use placeholder titles and covers only.

## Code

All in `app/src/main/java/dojo/shelf/`:
- `Data.kt`: HTTP, ThePornDB, Sukebei, Real-Debrid and the list file.
- `AppState.kt`: the screen state and actions.
- `Screens.kt`: the Compose screens.
- `Theme.kt`: colours and type (kumapie's look).
