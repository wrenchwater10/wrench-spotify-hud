# Wrench's Spotify HUD

A client-side Fabric mod for Minecraft 26.3. It shows the song that plays in Spotify, and the synced
lyrics, on top of the game HUD.

<p align="center">
  <img src="src/main/resources/assets/spotifyhud/icon.png" alt="Wrench's Spotify HUD icon" />
</p>

## What it shows

**Now Playing card**

- Album cover art
- Track title and artist
- Live playback time
- Scrubber bar with a knob

**Lyrics box**

- Synced lyrics with a karaoke highlight that moves with the song
- One line, or three lines with the previous and next line above and below
- The box sits right of the card by default and shares its bottom edge

The mod reads the Spotify media session, so it works with the desktop Spotify app. Lyrics come from
[LRCLIB](https://lrclib.net) and need no account or token.

> Spotify reading uses the Windows media session, so the mod currently works on Windows only.

## Requirements

| Item | Version |
| --- | --- |
| Minecraft | 26.3 |
| Fabric Loader | 0.20.1 or newer |
| Fabric API | required |
| Java | 25 |
| Mod Menu | optional, needed for the settings screen |

## Install

1. Install Fabric Loader for Minecraft 26.3.
2. Put `spotify-hud-1.0.0+26.3.jar` in your `mods` folder.
3. Put Fabric API (and Mod Menu, if you want the settings screen) in the same folder.
4. Start the game and play a song in Spotify.

## Use

- Press **F8** to open the HUD editor. The key can be changed in Controls → Key Binds.
- In the editor you can drag both widgets, change their size, turn grid snap on, reset the position,
  or open the settings screen.
- Open Mod Menu → Wrench's Spotify HUD to change every setting: sizes, padding, corner radius, text
  scale, colours, which parts show, and the font.

### Settings screen

The screen has three tabs:

- **Now Playing**: size, padding, corner radius, text scale, toggles, colours
- **Lyrics**: line count, padding, corner radius, text scale, max width, karaoke, toggles, colours
- **General**: font, HUD editor button, editor hint, grid snap, reset, export and import

Colours use the form `#AARRGGBB`, for example `#FF5AC8FF` (alpha `FF`, blue `5AC8FF`).

### Export and import settings

Both buttons open a small screen with one text box. Type a path and press the button:

- **Export**: type a folder, and the mod writes `spotify-hud-settings.txt` inside it. If you type a
  path with a name that has no dot, the mod adds `.txt`. Missing folders are made for you.
- **Import**: type a folder, and the mod reads `spotify-hud-settings.txt` in it (or
  `spotify-hud.json`). You can also type the full path of a file.

A message under the text box says if the file was written or read.

## Files

| File | Purpose |
| --- | --- |
| `config/spotify-hud.json` | Your saved settings. The mod writes it when a value changes. |
| `config/spotify-hud-settings.txt` | Default place for exported settings. |

Both files sit in your Minecraft `config` folder.

## Build from source

You need JDK 25.

```sh
./gradlew build
```

The jar is in `build/libs/`. A ready copy is in `dist/` in this repository.

## Notes

- The mod is client-side only. It does not change gameplay and does not need to be on a server.
- If no song plays, the card shows a short status line. Turn **Show status** off in the settings if
  you do not want it.
- Lyrics lookups are cached for the current song, so a song you played before shows its lyrics at
  once.

## Credit

Made by wrenchwater10. Font: Inter Medium (SIL Open Font License).

## License

GPL-3.0-or-later. See [LICENSE](LICENSE).
