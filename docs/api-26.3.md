# Minecraft 26.3 client API — recon notes (M0)

All signatures below were read with `javap` from the official 26.3 `client.jar`
(`sha1` of the manifest entry `e877b6a07acd633fb3bb475002175cec036e7b87`, size 41 483 720 bytes).
26.x is **not obfuscated**, so class and member names are the real Mojang names — no mappings, no
intermediary, no `yarn`.

Environment used for every check:

| Item | Value |
|---|---|
| JDK | Temurin 25.0.5.1+2 (`javap`/`javac` 25) |
| Game | 26.3 (`releaseTime` 2026-09-15, `javaVersion.majorVersion = 25`) |
| Fabric Loader | 0.20.1 (stable) |
| Fabric API | 0.167.0+26.3 (`fabric-rendering-v1` 27.3.2, `fabric-command-api-v2` 3.1.3, `fabric-key-mapping-api-v1` 2.1.0, `fabric-lifecycle-events-v1` 4.1.10) |
| Loom | 1.19.7, Gradle 9.8.2 |
| LWJGL | 3.4.3 (`lwjgl-sdl` present, `lwjgl-glfw` **absent**) |

## 1. Differences against PLAN v1.4 (all confirmed by javap)

| PLAN statement | Reality in 26.3 | Impact |
|---|---|---|
| `HudElementRegistry` in `net.fabricmc.fabric.api.client.rendering.v1` | moved to `...rendering.v1.hud` | import path only |
| Loom 1.17, Gradle 9.6–9.7 | official example mod pins Loom 1.19 / Gradle 9.8.2 | build files updated |
| `KeyMapping(String, int, Category)` with a `String` category | category is now `KeyMapping.Category` (record around an `Identifier`, `Category.register(id)`) | key mapping construction changed |
| `InputConstants.Type.KEYSYM` | `InputConstants.Type.KEYBOARD`; GLFW is no longer bundled (`InputConstants.KEY_K` etc. exist) | default keys use `InputConstants.KEY_*` |
| `ClientCommandManager.literal/argument` | now `ClientCommands.literal/argument` | command registration changed |
| `Screen#render(GuiGraphics, int, int, float)` | `Screen#extractRenderState(GuiGraphicsExtractor, int, int, float)`; widgets implement `extractWidgetRenderState` | whole GUI rewritten for the extract API |
| `mouseClicked(double, double, int)` | `mouseClicked(MouseButtonEvent, boolean)`; `keyPressed(KeyEvent)`; `charTyped(CharacterEvent)` | input handling changed |
| `Identifier.toShortLanguageKey()` | present | unchanged |

## 2. Audio chain

```java
public record net.minecraft.sounds.Music(Holder<SoundEvent> sound, int minDelay, int maxDelay, boolean replaceCurrentMusic)
public class  net.minecraft.client.sounds.MusicManager {
    private SoundInstance currentMusic;      // no accessor -> mixin
    private int nextSongDelay;               // no accessor -> mixin
    public void tick();
    public void startPlaying(Music);
    public void stopPlaying();
    public void stopPlaying(Music);
    public boolean isPlayingMusic(Music);
    public String getCurrentMusicTranslationKey();
}
```

`MusicManager.canReplace` (verified from bytecode):

```java
music.replaceCurrentMusic() && !music.sound().value().location().equals(currentMusic.getIdentifier())
```

Consequence: returning the **same** `Music` every tick does *not* stop our own instance, because the
instance identifier equals the event id of that `Music`. `tick()` also null-checks the situational
music (`ifnonnull` right after `getSituationalMusic()`), so returning `null` is a legal way to mute.

| Class | Members used |
|---|---|
| `SoundManager` | `getSoundEvent(Identifier)`, `getAvailableSounds()`, `play`, `stop(SoundInstance)`, `stop(Identifier, SoundSource)`, `isActive`, `addListener`, `updateCategoryVolume` |
| `WeighedSoundEvents` | `WeighedSoundEvents(Identifier, String)`, `addSound(Weighted<Sound>)`, private `List<Weighted<Sound>> list` |
| `Sound` | `Sound(Identifier, SampledFloat, SampledFloat, int, Sound.Type, boolean stream, boolean preload, int attenuation)`, `getPath()` = `sounds/<path>.ogg` |
| `SoundBufferLibrary` | `getStream(Identifier, boolean)`, `getCompleteBuffer(Identifier)` |
| `AudioStream` | `AudioFormat getFormat()`, `ByteBuffer read(int)`, `close()` |
| `JOrbisAudioStream` | `JOrbisAudioStream(InputStream)` — native OGG decoder |
| `SoundEventListener` | `onPlaySound(SoundInstance, WeighedSoundEvents, float)` — play only, no stop callback |

## 3. HUD / GUI

```java
public interface HudElement { void extractRenderState(GuiGraphicsExtractor, DeltaTracker); }
HudElementRegistry.addLast(Identifier, HudElement);
```

`GuiGraphicsExtractor` (the only draw entry point):

* `fill(int x0, int y0, int x1, int y1, int argb)` — absolute corner coordinates, not width/height
* `text(Font, Component, int x, int y, int argb)` (also `String` / `FormattedCharSequence` overloads)
* `blit(Identifier, int x0, int y0, int x1, int y1, float u0, float u1, float v0, float v1)`
* `blitSprite(RenderPipeline, Identifier, int, int, int, int)`
* `guiWidth()`, `guiHeight()`, `pose()` → `org.joml.Matrix3x2fStack`

> **`blit` signature, verified twice** (it is easy to get wrong — an earlier note in this file
> claimed `x, y, w, h, u, v, uw, vh`, which produced an inverted quad):
> `javap -v` on `GuiGraphicsExtractor` exposes `MethodParameters`
> `location, x0, y0, x1, y1, u0, u1, v0, v1`, and the single vanilla call site
> (`LoomScreen` → `blit(atlasLocation, 0, 0, 5, 10, u0, u1, v0, v1)`) matches.
> The floats are forwarded unchanged to
> `BlitRenderState(x0, y0, x1, y1, u0, u1, v0, v1)` and straight into `VertexConsumer#setUv`, so
> **u/v are normalised 0..1** — `blitSprite` feeds them from `TextureAtlasSprite#getU0/#getU1/#getV0/#getV1`.
> Correct full-texture call: `blit(id, x, y, x + size, y + size, 0.0F, 1.0F, 0.0F, 1.0F)`.

`Screen`:

* constructor now receives `Minecraft`/`Font` (`protected Screen(Minecraft, Font, Component)`);
* `extractRenderState` iterates the `renderables` list, so `super.extractRenderState(...)` draws widgets;
* `extractBackground(GuiGraphicsExtractor, int, int, float)` replaces `renderBackground`.

## 4. Registry / metadata

* `Registries.JUKEBOX_SONG` → `Registry<JukeboxSong>` via `minecraft.level.registryAccess().lookupOrThrow(...)`;
* `JukeboxSong(Holder<SoundEvent>, Component description, float lengthInSeconds, int comparatorOutput)`;
* `Identifier.toShortLanguageKey()` → `music.game.calm1`; `assets/minecraft/lang/en_us.json` ships **70** `music.*` keys and **22** `jukebox_song.*` keys, all formatted `Artist - Title`.

## 5. SDL3 folder picker

`org.lwjgl.sdl.SDLDialog.SDL_ShowOpenFolderDialog(SDL_DialogFileCallbackI, long userdata, long window, CharSequence defaultLocation, boolean allowMany)`

* `Window#handle()` supplies the window handle;
* the callback runs off-thread and delivers a `char**` list (NULL pointer = error, empty list = cancel);
* the list must be released with `SDLStdinc.nSDL_free(long)`;
* `SDLError.SDL_GetError()` yields the failure text.

## 6. Mixin targets (all verified existing with these exact signatures)

| Mixin | Target | Member |
|---|---|---|
| `MinecraftMixin` | `net.minecraft.client.Minecraft` | `getSituationalMusic()`, `getMusicVolume()` |
| `SoundManagerMixin` | `net.minecraft.client.sounds.SoundManager` | `getSoundEvent(Identifier)` |
| `MusicManagerMixin` | `net.minecraft.client.sounds.MusicManager` | `getCurrentMusicTranslationKey()` |
| `SoundBufferLibraryMixin` | `net.minecraft.client.sounds.SoundBufferLibrary` | `getStream(Identifier, boolean)` |
| `MusicManagerAccessor` | same | `currentMusic`, `nextSongDelay` |
| `WeighedSoundEventsAccessor` | `WeighedSoundEvents` | `list` |

## 7. Deliberate deviations from the PLAN (documented in the delivery report)

1. **SYSTEM mode does not spawn a placeholder sound instance.** `getSituationalMusic()` returns
   `null` (verified safe) and the toast text is provided by the M6 mixin. Same observable behaviour,
   no silent ogg asset needed.
2. **`SoundBufferLibraryMixin` was added to phase 1** (the PLAN reserved it for phase 2). Local file
   playback cannot work without a byte source, so the mixin is required by M10.
3. **The track list is a custom-drawn list**, not `ObjectSelectionList`, because the 26.3 selection
   list API changed substantially and a bespoke renderer is easier to keep correct under the
   `GuiGraphicsExtractor` model.
