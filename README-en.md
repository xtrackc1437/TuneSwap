# TuneSwap

[简体中文](README.md)

TuneSwap is a Fabric client mod that decides which Minecraft background track plays.

Playback still goes through the vanilla `MusicManager` and sound engine, so the volume slider, the
fade in/out, the `music` frequency option and the vanilla now-playing toast keep working unchanged.
The mod only chooses what comes next.

* Minecraft Java Edition **26.4** (also runs on the **26.4.1** hotfix) / **Fabric** / **client only** (server needs nothing)
* No blocks, items, recipes or sound assets are added

## Features

| Area | Notes |
|---|---|
| Library | every `music.*` pool enumerated at runtime (resource packs and mods included), grouped by overworld / biome / nether / end / underwater / creative / menu |
| Discs | all `jukebox_song` entries, playable as background music |
| Playback | `AUTO` (vanilla), `LOCKED` (you choose), `SYSTEM` (mirror the OS media session), `OFF` |
| Queue | cursor, repeat off/all/one, seeded shuffle, persisted between launches |
| Playlists | create, load, delete, M3U8 import/export |
| Priority | jukebox / note block can `IGNORE`, `PAUSE`, `DUCK` or `STOP` the background music |
| HUD | floating now-playing window, three styles, four corners, fade on track change, hides with F1 |
| Row actions | double click plays a row and uses the visible list as the queue; right click opens play / play next / add to playlist |
| Local folders | scan a folder, play OGG / WAV / MP3, ID3 / Vorbis tags, filename fallback, FLAC & M4A visible but greyed out |
| System now playing | Windows SMTC via a sidecar script: title / artist / album / cover / progress, degrading gracefully when the app provides less |

## Keys and commands

| Input | Action |
|---|---|
| `K` | open the TuneSwap screen |
| `H` | toggle the HUD between off and always-on |

```
/tuneswap                     open the screen
/tuneswap play <track|id>     play one specific track
/tuneswap next | prev | stop  queue control
/tuneswap list [category]     dump the library into chat
/tuneswap auto | lock | off   switch playback mode
/tuneswap system [on|off]     mirror the system media session
/tuneswap priority disc|noteblock ignore|pause|duck|stop [0-100]
/tuneswap local [folder]      scan a folder (or open the picker)
/tuneswap playlist save|load|export|import ...
/tuneswap reload              rebuild the library (after a resource pack change)
/tuneswap status              current state dump
```

`/ts` is an alias.

## UI

* Left click selects, `Ctrl` toggles, `Shift` extends the range.
* **Double click** plays the row and replaces the queue with the whole visible list; inside the
  Queue tab it continues from that position instead.
* **Right click** opens the row menu: play, play next, add to playlist.
* The sidebar **Mode** button is a three state cycler: `Auto -> Locked -> System`. Its label always
  shows the active mode.

Leaving a world switches the mode back to `AUTO`, so playback is handed back to vanilla.

## Configuration

`config/tuneswap/tuneswap.json` is created on first launch and mirrors the defaults in
`.workbuddy/PLAN.md` §5.13. Every GUI toggle writes back to it.

Playlists live in `config/tuneswap/playlists/<id>.json` (atomic writes, `.bak` rollback);
the queue snapshot is `config/tuneswap/queue.json`.

### System now playing (Windows)

The mod starts a small sidecar process that reads the SMTC session and speaks NDJSON:

* default backend: `powershell` with `config/tuneswap/bin/smtc-bridge.ps1`;
* `"backend": "python"` uses `smtc-bridge.py` (needs `pip install winrt-Windows.Media.Control`);
* `"backend": "external"` runs any program of your choice that follows the same protocol.

If the Windows policy blocks `Add-Type` the feature reports itself as unavailable and nothing else
breaks. Set `"system": { "enabled": false }` to never start the sidecar.

The sidecar script carries a version header and is replaced on startup when the bundled copy is
newer; scripts without a header are never overwritten.

## Building

```bash
./gradlew build        # jar in build/libs/tuneswap-<mod version>-mc<game version>.jar (e.g. tuneswap-0.1.0-mc26.4.jar)
./gradlew runClient    # launch a dev client with the mod loaded
```

Every `git push` runs `.github/workflows/build.yml`: on success the mod jar is uploaded as an artifact
named after the jar (`tuneswap-<commit hash>-mc26.4`). The workflow overrides the mod version with the
short commit hash via `-Pversion`, so the version in `fabric.mod.json` is that hash too; the actions
used by the workflow are pinned to commit hashes as well.

The build is pinned to JDK 25 through `org.gradle.java.home` in `gradle.properties` (the `java` on
`PATH` on this machine is a JDK 8 JRE, which Gradle 9 cannot run on). Gradle is fetched from the
Huawei Cloud mirror and Fabric/Maven artifacts additionally try the BMCLAPI mirror first, because
`services.gradle.org` and `libraries.minecraft.net` are unreliable from mainland China.

| Piece | Version | Note |
|---|---|---|
| Gradle | 9.8.2 | mirror: `mirrors.huaweicloud.com/gradle` |
| Loom | 1.19.7 | needs Gradle ≥ 9.8.0; 1.19 also parses the `3.4.3-mojang` LWJGL version |
| Minecraft | 26.4 | also runs on 26.4.1; client jar fetched by Loom |
| Fabric Loader / API | 0.20.1 / 0.169.4+26.4 | |

`./gradlew configureClientLaunch` prepares `run/` and downloads the 26.4 assets (~480 MB) so the
first launch does not have to.

## Supported audio formats

| Format | Status |
|---|---|
| OGG (Vorbis) | native |
| WAV (PCM, 8/16/24/32 bit and float) | native, converted to 16 bit before playback |
| MP3 | JLayer (LGPL-2.1, bundled as a separate nested jar) |
| FLAC / M4A / AAC | listed with tags, playback disabled with an explicit message |

## License and disclaimer

The mod itself is licensed under the Mozilla Public License 2.0; the full text is in `LICENSE`.
Bundled JLayer is LGPL-2.1 (`LICENSE-JLAYER` is shipped inside the jar, the jar-in-jar layout keeps
it replaceable).

TuneSwap ships **no** audio and **no** album artwork. Local playback reads files you already own; the
network provider hook (phase 2) is empty by default and any endpoint you configure is your own
responsibility.
