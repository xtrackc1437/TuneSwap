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

`getCurrentMusicTranslationKey()` is fed to `NowPlayingToast` as
`Component.translatable(key)` — so an override can return **plain text**, but a literal `%` in it is
parsed as a format specifier and must be replaced (TuneSwap uses the full-width `％`). This is how the
toast is made to show real metadata instead of `tuneswap.custom.<hash>`.

| Class | Members used |
|---|---|
| `SoundManager` | `getSoundEvent(Identifier)`, `getAvailableSounds()`, `play`, `stop(SoundInstance)`, `stop(Identifier, SoundSource)`, `isActive`, `addListener`, `updateCategoryVolume` |
| `WeighedSoundEvents` | `WeighedSoundEvents(Identifier, String)`, `addSound(Weighted<Sound>)`, private `List<Weighted<Sound>> list` |
| `Sound` | `Sound(Identifier, SampledFloat, SampledFloat, int, Sound.Type, boolean stream, boolean preload, int attenuation)`, `getPath()` = `sounds/<path>.ogg` |
| `SoundBufferLibrary` | `getStream(Identifier, boolean)`, `getCompleteBuffer(Identifier)` |
| `AudioStream` | `AudioFormat getFormat()`, `ByteBuffer read(int)`, `close()` |
| `JOrbisAudioStream` | `JOrbisAudioStream(InputStream)` — native OGG decoder |
| `SoundEventListener` | `onPlaySound(SoundInstance, WeighedSoundEvents, float)` — play only, no stop callback |

### 2.1 `AudioStream#read` must return a **direct** buffer

`SoundEngine` hands the returned `ByteBuffer` to `Channel.pumpBuffers` →
`SoundBuffer.getAlBuffer()` → `AL10.alBufferData(id, format, address, size)` — a raw native pointer.
A heap buffer from `ByteBuffer.wrap(byte[])` has no address, so OpenAL dereferences garbage and the
**JVM dies in native code** (no crash report, only `hs_err_pid*.log`):

```
# EXCEPTION_ACCESS_VIOLATION ... [OpenAL.dll+0x136c4b]
j  org.lwjgl.openal.AL10.alBufferData(IILjava/nio/ByteBuffer;I)V
j  com.mojang.blaze3d.audio.SoundBuffer.getAlBuffer()
j  com.mojang.blaze3d.audio.Channel.pumpBuffers(I)V
```

Vanilla's own `ChunkedSampleByteBuf` (used by `FloatSampleSource#read`) allocates with
`org.lwjgl.BufferUtils.createByteBuffer(int)`. Custom streams must do the same — see
`com.tuneswap.local.audio.AudioBuffers`.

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
* `item(ItemStack, int x, int y)` / `item(ItemStack, int x, int y, int seed)` / `fakeItem(...)`
  — a 16×16 GUI item icon anchored at `(x, y)`, built from the item model resolver with
  `ItemDisplayContext.GUI`. Scale it with `pose().pushMatrix()/translate/scale/popMatrix()` to get a
  bigger block view (there is no `textures/item/jukebox.png` in 26.3 — block items are model-driven,
  so `blit` is **not** an option for them)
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

### 3.1 Mouse buttons are **1-based** (this one silently kills every hand-written click handler)

`MouseHandler#onButton` builds `MouseButtonEvent(x, y, MouseButtonInfo)` and calls
`Screen#mouseClicked(MouseButtonEvent, boolean)` directly, so an override of that method *is*
reached. The trap is the button id:

| Evidence | Bytecode |
|---|---|
| `MouseHandler#onButton` | `button == 1` → `isLeftPressed`, `== 2` → `isMiddlePressed`, `== 3` → `isRightPressed` |
| `AbstractWidget#isValidClickButton` | `return button == 1;` (only the left button presses a widget) |
| `ContainerEventHandler#mouseClicked` | sets dragging when `event.button() == 1` |

So **1 = left, 2 = middle, 3 = right** — *not* the GLFW numbering that older versions exposed.
A handler written as `if (event.button() != 0) return false;` compiles, builds, and then never runs
a single time. (Vanilla widgets keep working, which makes it look like "only my custom list is
broken".) Correct: `event.button() == 1` for left, `== 3` for right.

Also note `ContainerEventHandler#mouseClicked` returns **true** whenever a child widget sits under
the cursor, even if that widget did not handle the click — so call `super` first and bail out, as
`TuneSwapScreen` does.

### 3.2 Backgrounds

`extractRenderStateWithTooltipAndSubtitles` calls `extractBackground` **before** `extractRenderState`.
Calling `extractBackground` again from `extractRenderState` re-enters `extractBlurredBackground`,
which asserts "Can only blur once per frame". And `Screen#isInGameUi()` defaults to `false`, which
selects the *title screen* branch (panorama + blur); override it with `level != null` to get the
in-world dim gradient.

## 4. Registry / metadata

* **Never touch registry-bound objects from `onInitializeClient`.** The entrypoint runs from
  `Minecraft.<init>` *before* the item data components are bound, so even
  `new ItemStack(Items.JUKEBOX)` in a static initializer kills startup with
  `NullPointerException: Components not bound yet` at `Holder$Reference#components`. Build stacks
  lazily on first use (HUD draw), never in `<clinit>` / mod init.
* `Registries.JUKEBOX_SONG` → `Registry<JukeboxSong>` via `minecraft.level.registryAccess().lookupOrThrow(...)`;
* `JukeboxSong(Holder<SoundEvent>, Component description, float lengthInSeconds, int comparatorOutput)`;
* `Identifier.toShortLanguageKey()` → `music.game.calm1`; `assets/minecraft/lang/en_us.json` ships **70** `music.*` keys and **22** `jukebox_song.*` keys, all formatted `Artist - Title`.

## 5. Folder picker — both native/desktop routes abandoned

Recorded for the next person who tries one of them:

* **SDL3** `org.lwjgl.sdl.SDLDialog.SDL_ShowOpenFolderDialog(callback, userdata, window, defaultLocation, allowMany)`
  — runs on the render thread and drives the same SDL instance as the game window. Cancelling froze
  the client; picking a folder killed the process seconds later. No Java crash report, no
  `hs_err_pid` — native.
* **Swing** `JFileChooser` — the dev client runs with `java.awt.headless=true`, so
  `SwingUtilities.getSharedOwnerFrame()` → `new Frame()` throws
  `java.awt.HeadlessException` (log 22:47). Nothing is shown at all.

What works: `FolderBrowserScreen` — plain vanilla `Button`s inside a `Screen`. No AWT, no native
handles, and click routing is the same path the rest of the game uses.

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
