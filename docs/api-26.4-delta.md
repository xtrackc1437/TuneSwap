# Minecraft 26.4 client API — delta against 26.3 (and the 26.4.1 hotfix)

The mod was adapted from 26.3 to **26.4**; **26.4.1** is a hotfix on top of 26.4 with no API or
pak change, so the build stays pinned to 26.4 and `fabric.mod.json` declares
`"minecraft": ">=26.4 <26.5"` (26.4.1 satisfies that range and needs no code or metadata change).

Every signature below was checked with `javap -p` (and `-v` where parameter names matter) against
the official 26.4 `client.jar` (`sha1` `4c2bf9e253762186ec9d85a4583ace96caa2a82e`, 42 626 456 bytes,
`releaseTime` 2026-12-08, `javaVersion.majorVersion = 25`).

| Item | Value |
|---|---|
| Game | 26.4 (`version.json`: world_version 5136, protocol 778, data 129.0) |
| Fabric Loader | 0.20.1 (unchanged) |
| Fabric API | 0.169.4+26.4 (`fabric-rendering-v1` 30.0.3, `fabric-command-api-v2` 4.0.5, `fabric-key-mapping-api-v1` 2.1.4, `fabric-lifecycle-events-v1` 4.1.15) |
| Loom | 1.19.7 |
| Gradle | 9.8.2 (Loom 1.19 requires ≥ 9.8.0) |
| LWJGL | 3.4.3-mojang (`3.4.3-mojang-2.15.0` for freetype) |

## 1. Build toolchain: LWJGL is republished as `3.4.3-mojang`

26.4's version JSON changes the core LWJGL artifact from `org.lwjgl:lwjgl:3.4.3` to
`org.lwjgl:lwjgl:3.4.3-mojang` (freetype already carried a `-mojang-2.15.0` suffix in 26.3).

Loom **1.18.x** dies during configuration:

```
java.lang.NumberFormatException: For input string: "3-mojang"
  at net.fabricmc.loom.configuration.providers.minecraft.library.LibraryContext.lambda$supportsJava19OrLater$1
  at ...library.processors.LWJGL3UpgradeLibraryProcessor.getApplicationResult
```

`LibraryContext` splits the artifact version on `.` and parses each part with `parseInt`; the
mojang suffix ends up inside a numeric part. Loom **1.19** splits on `-` (limit 2) first:

```java
"3.4.3-mojang".split("-", 2)[0] -> "3.4.3" -> {3, 4, 3}
```

so the fix is Loom `1.19.7`, which in turn needs Gradle `9.8.2` (wrapper bumped).

## 2. Audio — unchanged, except `SoundEventListener`

| Class | 26.4 state |
|---|---|
| `Minecraft` | `getSituationalMusic()`, `getMusicVolume()` — unchanged |
| `MusicManager` | private `currentMusic`, `nextSongDelay`; `getCurrentMusicTranslationKey()` — unchanged |
| `SoundManager` | `getSoundEvent(Identifier)`, `getAvailableSounds()`, `isActive`, `addListener` — unchanged |
| `SoundBufferLibrary` | `getStream(Identifier, boolean)` — unchanged |
| `Sound` | 8-arg constructor — unchanged |
| `Music` | record unchanged |
| `SoundEventListener` | **`onPlaySound(SoundInstance, WeighedSoundEvents, float, boolean soundEngineLoaded)`** |

The new boolean is the `SoundEngine#loaded` field (a global "engine finished loading" flag, not a
per-sound one — verified at the single call site in `SoundEngine`), and the listener is still
invoked exactly once per play. `RecordWatcher` accepts it and ignores it.

### 2.1 `WeighedSoundEvents` constructor

26.3: `WeighedSoundEvents(Identifier, String translationKey)`.
26.4: **`WeighedSoundEvents(Component subtitle)`** (`getSubtitle()` now returns `Component`); the
`list` field and `addSound(Weighted<Sound>)` are unchanged, so `WeighedSoundEventsAccessor` still
applies. `VirtualTrackRegistry` now passes `Component.translatable(SUBTITLE_KEY)`.

## 3. GUI — `extractRenderState` lost its pointer arguments

| Class | 26.3 | 26.4 |
|---|---|---|
| `Screen` | `extractRenderState(GuiGraphicsExtractor, int mouseX, int mouseY, float partialTick)` | **`extractRenderState(GuiGraphicsExtractor)`** |
| `HudElement` (Fabric) | `extractRenderState(GuiGraphicsExtractor, DeltaTracker)` | **`extractRenderState(GuiGraphicsExtractor)`**; the interface now extends `Updatable` (`default void update(DeltaTracker)`) |

Mouse coordinates and partial ticks are read from the extractor itself:
`GuiGraphicsExtractor#mouseX()`, `#mouseY()`, `#partialTicks()`. `super.extractRenderState(graphics)`
still draws the widget list. `TuneSwapScreen` passes `graphics.mouseX()/mouseY()` to `drawList`;
`NowPlayingHud` did not use the `DeltaTracker` at all, so dropping it is lossless.

Unchanged: `GuiGraphicsExtractor#fill/text/blit` signatures, `Screen(Minecraft, Font, Component)`,
`isInGameUi()`, `extractBackground()`, 1-based `MouseButtonEvent#button()` numbering (1 = left,
2 = middle, 3 = right), `GuiEventListener#mouseClicked(MouseButtonEvent, boolean)` and
`keyPressed(KeyEvent)`.

## 4. Textures — `DynamicTexture` removed, provider model

26.4 replaces the old "register an `AbstractTexture` instance" flow with providers:

```java
// TextureManager
<T extends TextureProvider.IntermediaryResources, H extends TextureHandle>
void registerProvider(Identifier id, TextureProvider<T, H> provider);
TextureHandle getTexture(Identifier);   void release(Identifier);
// TextureResources (implements TextureHandle)
static TextureResources from2dImage(Supplier<String> label, NativeImage image);
static TextureResources from2dImage(Supplier<String> label, NativeImage image, GpuSampler sampler);
// ExternalTextureProvider(TextureResources)  — vanilla's path for an already-built handle
```

`DynamicTexture` (`net.minecraft.client.renderer.texture.DynamicTexture`) no longer exists, nor does
`TextureManager#register`. `CoverArtProvider#upload` builds the handle with
`TextureResources.from2dImage(label, image, sampler)` (keeping the explicit LINEAR / CLAMP_TO_EDGE
sampler from `RenderSystem.getSamplerCache().getSampler(...)`) and registers it with
`registerProvider(id, new ExternalTextureProvider(resources))`. `TextureManager#release(id)` still
releases evicted entries; ownership of the `NativeImage` moves into the handle as before.

(Unrelated but visible in the same tree: `net.minecraft.client.renderer.texture` also gained
`TextureProvider2d`, `TextureContents`, `Base64TextureProvider2d`, `VanillaTextureProvider2d`.)

## 5. Commands — `SharedSuggestionProvider` removed

`net.minecraft.commands.SharedSuggestionProvider` is gone. 26.4 adds
`net.minecraft.commands.suggestions.*` (`SuggestionContext`, `CustomSuggestion`,
`SuggestLiteralString`, `SuggestionProviders.serverOnly(...)` …).
`SuggestLiteralString.suggestLiteral(String...)` returns `SuggestionProvider<CommandSourceStack>`
and only takes literals, which does not fit client commands (`FabricClientCommandSource`).
`TuneSwapCommand` builds the Brigadier provider directly instead: prefix-filter
`builder.getRemainingLowerCase()` over the candidate list and return `builder.buildFuture()` —
same behaviour as the removed `SharedSuggestionProvider.suggest(Iterable, builder)`.

## 6. Mixin targets — all still valid

`python tools/verify_mixins.py <26.4 client.jar>` reports 6 mixins checked, 0 failures:

| Mixin | Target |
|---|---|
| `MinecraftMixin` | `Minecraft#getSituationalMusic()`, `#getMusicVolume()` |
| `SoundManagerMixin` | `SoundManager#getSoundEvent(Identifier)` |
| `MusicManagerMixin` | `MusicManager#getCurrentMusicTranslationKey()` |
| `SoundBufferLibraryMixin` | `SoundBufferLibrary#getStream(Identifier, boolean)` |
| `MusicManagerAccessor` | `MusicManager#currentMusic`, `#nextSongDelay` |
| `WeighedSoundEventsAccessor` | `WeighedSoundEvents#list` |

## 7. Dependency metadata

| File | Value |
|---|---|
| `gradle.properties` | `minecraft_version=26.4`, `fabric_api_version=0.169.4+26.4`, `modmenu_version=22.0.0-rc.1` (compile only; 22.x is the 26.4 line, the `ModMenuApi` / `ConfigScreenFactory` surface is unchanged), `loom_version=1.19.7` |
| `gradle/wrapper/gradle-wrapper.properties` | Gradle `9.8.2` |
| `fabric.mod.json` | `fabricloader >=0.20.1`, `minecraft >=26.4 <26.5` (covers 26.4 and 26.4.1) |
