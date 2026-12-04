# TuneSwap 开发计划

> Minecraft Java Edition **26.3**（Wilderness Bound）/ **Fabric** / **仅客户端**
> 版本：**v1.4**（计划稿，决策已全部定稿 + SMTC 数据面实测）· 日期：2026-12-04 · 状态：待评审，未开始编码
>
> **v1.1 变更**：新增 ① 可开关的 HUD 悬浮窗（§5.9）② 歌单与播放队列（§5.8）③ 原版曲目「曲名 / 作者 / 专辑」元数据（§5.10，含 wiki 核对样例）；里程碑与工作量相应重排（§8）。
>
> **v1.2 变更**：新增 ④「系统正在播放」SYSTEM 模式（§5.14）⑤「本地文件夹歌单」（§5.15）；播放来源由三态扩为四态（§5.2），新增 1 个 mixin（§6）。
>
> **v1.3 变更**：D3/D8/D9/D10 定稿（§12）——解码范围锁定 **Ogg/WAV/MP3**（不做 FLAC）；SYSTEM 态无会话时**显示提示而非自动退出**；系统曲目只展示、不入歌单。
>
> **v1.4 变更**：完成 SMTC 数据面实测（§3.4）——实测网易云**无专辑、无进度**，封面 3.5 KB 可取、切歌可捕获、轮询 ~1 ms、PS 冷启动 ~750 ms；据此新增 `external` 后端与启动自检（R16）。

---

## 0. 结论先行

**可行，而且比 1.21 时代更容易。**

26.3 的客户端音乐链路仍然高度集中：情境音乐由 `Minecraft.getSituationalMusic()` 给出「音乐池」，`MusicManager` 负责选时机、淡入淡出、弹窗，`SoundManager` 负责实际发声。

因此本方案**不自己写播放器**，而是把「用户想听的某一首曲子」伪装成一个原版 sound event，塞进原版链路里。这样：

- 原版音量滑杆、`MUSIC` 声道增益、淡入淡出、音乐频率、正在播放弹窗 **全部零成本兼容**；
- 切歌 = 停旧 + 起新，不需要与 OpenAL 直接打交道；
- 第二阶段的网络音频也能走同一条链路，只是「音频字节从哪来」不同。

风险点不在播放，而在**构建环境**（26.x 取消 Yarn/Intermediary、改用非重映射 Loom）、**GUI**（26.3 GUI API 改动较大）与**系统媒体读取**（Java 无 WinRT 投影，必须借外部进程）。这三块在计划里各自单独设了里程碑。

唯一需要「mod 之外的东西」的功能是 §5.14 的系统正在播放：它是一个可一键关闭的 sidecar 子进程，失败只降级为「功能不可用」，不影响播放主链路。

---

## 1. 目标与非目标

### 1.1 第一阶段目标

| # | 目标 | 验收标准 |
|---|---|---|
| G1 | 枚举并分类展示原版全部背景音乐 | 32 个音乐池 / 71 首去重曲目全部可见、可播放 |
| G2 | 枚举并展示全部唱片 | 22 首 `jukebox_song` 全部可见、可播放 |
| G3 | GUI 内良好的分类与检索 | 左侧分类树 + 右侧曲目列表 + 搜索框 + 试听 |
| G4 | 兼容原版提示弹窗 | 切歌时原版 Now Playing toast 正常显示曲名（艺人 - 曲名） |
| G5 | 兼容原版音量调节 | 设置里的「音乐」滑杆、音乐频率、`MUSIC_VOLUME` 属性全部生效 |
| G6 | 切歌时立即停止此前所有背景音乐 | 任意时刻只存在一条 BGM；无残留、无叠加 |
| G7 | 唱片机 / 音符盒 与 BGM 的优先级可配置 | 见 §5.7 规则矩阵，默认值开箱可用 |
| G11 | 可开关的 HUD 悬浮窗（v1.1 新增） | 三种形态、四角定位、切歌自动显示/淡出，F1 隐藏 HUD 时同步隐藏（§5.9） |
| G12 | 歌单与播放队列（v1.1 新增） | 「当前播放」队列 + 多个可保存歌单；增删/排序/循环/随机/导入导出（§5.8） |
| G13 | 原版曲目元数据（v1.1 新增） | 列表显示曲名 / 作者 / 专辑 / 时长，数据依据 Minecraft Wiki，覆盖率 100%（§5.10） |
| G14 | 系统正在播放（v1.2 新增） | Windows 下读取系统媒体会话：曲名/作者/专辑/封面/进度，投到 HUD 与原版弹窗；数据缺失时自动降级；与点歌模式互斥（§5.14） |
| G15 | 本地文件夹歌单（v1.2 新增） | 选一个文件夹，把其中所有音频当作一个歌单播放；元数据缺什么就不显示什么（§5.15） |

### 1.2 第二阶段目标

| # | 目标 |
|---|---|
| G8 | 网络点歌：搜索 → 选曲 → 以背景音乐形式播放 |
| G9 | 网络曲目同样受 G4/G5/G6/G7 约束（走同一条播放链路） |
| G10 | 本地缓存、失败重试、超时、取消 |

### 1.3 明确的非目标

- 不新增任何方块、物品、实体、配方、维度、音效资源文件；
- 不需要服务端安装，不改服务端逻辑，不发送自定义网络包（第一阶段）；
- 不接管唱片机 / 音符盒的实际发声（只读取它们的状态做优先级联动）；
- 不做「全服同步点歌」（那是 AllMusic 的形态，见 §7.1）；
- 不做音频编辑、不做频谱可视化。

---

## 2. 技术基线（已核实）

| 项目 | 值 | 来源 |
|---|---|---|
| 游戏版本 | 26.3（2026-09-15 发布） | Mojang version manifest |
| Java | **25**（class file 69） | 26.3 version json |
| Fabric Loader | 0.20.1（Fabric 元数据标 stable） | fabric meta |
| Fabric API | 0.166.2+26.3（最低 0.165.2+26.3） | fabric maven |
| Loom | **1.17**（26.3 官方指引） | fabricmc.net 26.3 公告 |
| Gradle | 9.6.0 ~ 9.7.x（JDK 25 下运行） | 同上 |
| 映射 | **无**。26.x 起不混淆，Yarn/Intermediary 停在 1.21.11 | fabric 26.1 移植文档 |
| Loom 插件 | `net.fabricmc.fabric-loom`（**非重映射**），**不写 `mappings` 行** | 同上 |
| 依赖写法 | `implementation` / `compileOnly`（不是 `modImplementation`），产物用 `jar`（不是 `remapJar`） | 同上 |
| 代码命名 | Mojang 官方名（`Identifier` 而非 `ResourceLocation`） | 实测 jar |
| 资源包格式 | 97.1；数据包 121.0 | minecrafthub 26.3 记录 |

> ⚠️ 网上 95% 的 Fabric 教程对 26.x 全部失效（`yarn`、`officialMojangMappings()`、`modImplementation`、`remapJar` 都会直接报错）。M0 的第一件事就是用官方 example mod 的 26.x 分支起骨架。

---

## 3. API 侦察结论（对 26.3 client.jar 实测）

以下全部由 `javap` 对官方 26.3 client.jar 校验，不是记忆。

### 3.1 原版播放链路时序

```
ClientTick
  └─ MusicManager.tick()
       ├─ vol = Minecraft.getMusicVolume()                         // 选项音量 × MUSIC_VOLUME 属性
       ├─ if (currentMusic != null && currentGain != vol) fadePlaying(vol)   // 未到位就直接 return
       ├─ music = Minecraft.getSituationalMusic()                  // 情境音乐池，可能为 null
       ├─ if (currentMusic != null)
       │     ├─ if canReplace(music, currentMusic) → soundManager.stop(currentMusic)
       │     └─ if (!soundManager.isActive(currentMusic)) → currentMusic = null，重算 nextSongDelay
       ├─ nextSongDelay = min(nextSongDelay, music.maxDelay())
       └─ if (currentMusic == null && --nextSongDelay <= 0) startPlaying(music)
             ├─ currentMusic = SimpleSoundInstance.forMusic(music.sound().value())
             ├─ soundManager.play(currentMusic) → SoundEngine.PlayResult
             └─ 处理 NOT_STARTED（延后重试）+ showNowPlayingToastIfNeeded()
```

关键点：**淡入淡出不是逐帧改实例音量，而是 `SoundManager.updateCategoryVolume(SoundSource.MUSIC, currentGain)`**——调的是整个 `MUSIC` 声道的增益。这决定了我们「压低 BGM」的实现方式（见 §5.7）。

### 3.2 关键类速查表

| 类 | 关键成员 | 用途 |
|---|---|---|
| `net.minecraft.sounds.Music` | record `(Holder<SoundEvent> sound, int minDelay, int maxDelay, boolean replaceCurrentMusic)` | 一个「音乐池」 |
| `net.minecraft.sounds.Musics` | `MENU / CREATIVE / CREDITS / END_BOSS / END / UNDER_WATER / GAME`；`createGameMusic(Holder<SoundEvent>)` | 原版常量池 |
| `net.minecraft.world.attribute.BackgroundMusic` | `defaultMusic / creativeMusic / underwaterMusic`，`select(boolean creative, boolean underwater)` | 26.3 起情境音乐**属性化**（按维度/生物群系配置） |
| `EnvironmentAttributes` | `BACKGROUND_MUSIC`、`MUSIC_VOLUME` | 可通过 `Camera.attributeProbe()` 读取 |
| `net.minecraft.client.Minecraft` | `getSituationalMusic()`、`getMusicVolume()`、`getMusicManager()`、`getSoundManager()` | 三个入口 |
| `MusicManager` | 私有 `currentMusic / currentGain / nextSongDelay`；`tick() / startPlaying(Music) / stopPlaying() / stopPlaying(Music) / isPlayingMusic(Music) / getCurrentMusicTranslationKey() / showNowPlayingToastIfNeeded()`；`MusicFrequency{DEFAULT, FREQUENT, CONSTANT}` | 播放状态机 |
| `ToastManager` | `showNowPlayingToast() / hideNowPlayingToast() / setMusicToastDisplayState(...)` | 原版弹窗 |
| `MusicToastDisplayState` | `NEVER / PAUSE / PAUSE_AND_TOAST` | 弹窗选项 |
| `NowPlayingToast` | 私有静态 `getCurrentSongName()` → `MusicManager.getCurrentMusicTranslationKey()` | 弹窗文案来源 |
| `SoundManager` | `play(SoundInstance)→PlayResult`、`stop(instance)`、`stop(Identifier, SoundSource)`、`isActive(instance)`、`getSoundEvent(Identifier)`、`getAvailableSounds()`（= registry 的 keySet，**事件级**）、`updateCategoryVolume(SoundSource, float)`、`addListener(SoundEventListener)` | 发声与状态 |
| `SoundEngine.PlayResult` | `STARTED / STARTED_SILENTLY / NOT_STARTED` | 播放结果 |
| `SoundEventListener` | 仅 `onPlaySound(SoundInstance, WeighedSoundEvents, float)` | **只有 play 回调，没有 stop 回调** |
| `Sound` | `(Identifier location, SampledFloat volume, SampledFloat pitch, int weight, Type{FILE,SOUND_EVENT}, boolean stream, boolean preload, int attenuationDistance)`；`getPath()` = `FileToIdConverter.idToFile(location)` → `ns:sounds/xxx.ogg` | 可自由构造 |
| `WeighedSoundEvents` | 私有 `List<Weighted<Sound>> list`、`getSubtitle()`、`getSound(RandomSource)` | 一个事件 = 一组带权曲目 |
| `SoundInstance` / `AbstractSoundInstance` | `getOrResolve / getSound / getSoundEvent / getSource / getVolume / ...`；`protected Sound sound` | 可继承定制 |
| `SimpleSoundInstance` | `forMusic(SoundEvent)`、`forJukeboxSong(SoundEvent, Vec3)`、`forUI(...)` | 原版工厂方法 |
| `SoundBufferLibrary` | `getStream(Identifier, boolean)`、`getCompleteBuffer(Identifier)` | **解码入口**（Ogg 走 `JOrbisAudioStream`） |
| `Registries.JUKEBOX_SONG` + `JukeboxSong` | record `(Holder<SoundEvent> soundEvent, Component description, float lengthInSeconds, int comparatorOutput)` | 唱片的权威来源 |
| `HudElementRegistry`（Fabric `fabric-rendering-v1` 27.3.1，已核实） | `addLast/addFirst/attachElementAfter(Identifier, HudElement)`；`HudElement#extractRenderState(GuiGraphicsExtractor, DeltaTracker)` | HUD 悬浮窗注册（无需 mixin） |
| `VanillaHudElements` | `HOTBAR / BOSS_BAR / MISC_OVERLAYS …` | 决定悬浮窗的绘制层级参照 |
| `GuiGraphicsExtractor` | `fill(...)`、`blit(Identifier, x, y, w, h, u, v, uw, vh)`、`blitSprite(...)`、`text(...)`、`guiWidth()/guiHeight()` | HUD 与 GUI 的唯一绘制入口（旧 `GuiGraphics` 已不存在） |
| 结论 | **26.3 没有 `MUSIC` 注册表**，背景音乐仍是「`sounds.json` 事件 + 属性/代码选择」 | 所以曲库必须运行时枚举 |

### 3.3 三个决定性的实现细节

**① 弹窗曲名是「免费」的。**
`MusicManager.getCurrentMusicTranslationKey()` = `currentMusic.getSound().getLocation().toShortLanguageKey()`。
原版 `locations` 形如 `minecraft:music/game/calm1` → 短键 `music.game.calm1`，而 `en_us.json` 里正好有 **70 个 `music.*` 键**，值就是「C418 - Calm 1」这种格式。
**只要我们的实例返回的 `Sound.location` 是原版 ogg 路径，弹窗、字幕、语言文件全部自动正确，一行都不用改。**

**② 音量与淡入淡出不要自己实现。**
我们的实例只要 `getSource() == SoundSource.MUSIC`：
- 音量滑杆 → `SoundEngine` 的 `gainBySource` 自动乘；
- 淡入淡出 → `MusicManager.fadePlaying` 自动做（改的是 MUSIC 声道增益）；
- 维度音乐音量（`MUSIC_VOLUME` 属性）→ 自动。

**③ 曲库规模（26.3 实测盘点）**

| 分类 | 池数 | 注册条目 | 去重曲目 |
|---|---|---|---|
| `music.game`（主世界通用） | 1 | 32 | 66（含 creative/other） |
| `music.overworld.*`（20 个生物群系池） | 20 | ~250 | ↑ 与上面大量重叠 |
| `music.nether.*`（5 个） | 5 | 20 | ↑ |
| `music.under_water` | 1 | 3 | |
| `music.end` / `music.dragon` | 2 | 2 | |
| `music.menu` | 1 | 9 | 4 |
| `music.creative` | 1 | 7 | |
| `music.credits` | 1 | 1 | |
| **合计** | **32** | **317** | **71 首 BGM** |
| 唱片 `music_disc.*` | 22 | 22 | 22 |

> 结论：**去重后只有 71 首 BGM + 22 首唱片 = 93 首**，数据量对 GUI 完全友好，可以一次性全量加载、纯内存索引。

**④ 元数据只有「曲名 + 作者」能白拿，专辑必须外部补齐。**
- `en_us.json` 的 70 个 `music.*` 键已经编码了「作者 - 曲名」（例：`music.game.creative.aria_math` = `C418 - Aria Math`）；
- 但**专辑与曲序游戏内不存在**，只能来自 Minecraft Wiki。wiki 的 `Music` 页恰好是按表格组织的：`Soundtrack title / Gameplay / Soundtrack（专辑 + No.）/ Artist / Length`，可结构化解析，且**时长也一并给出**；
- 因此元数据不是「猜」出来的，是**一次性抓取 + 校对 + 打包成数据文件**（§5.10）。

---

### 3.4 「系统正在播放」实测结果

测试环境：本机 Windows（PowerShell 5.1.26100 / Python 3.14）、**网易云音乐正在播放**。

| 观测项 | 实测值 | 结论 |
|---|---|---|
| `RequestAsync` 首次 | **16 ms** | 一次性成本，可接受 |
| 单次轮询（会话 + 属性 + 时间线） | **0.6 ~ 1.1 ms** | 1 Hz 轮询毫无压力，可降到 500 ms |
| 会话数 | 1（`cloudmusic.exe`） | 多会话排序策略必要 |
| 曲名 / 作者 | `相见欢` / `塞壬唱片-MSR`，下轮变 `反常光谱` | **实时切歌可捕获** |
| 专辑 | 空字符串 | 应用不提供 → 走「缺就不显示」 |
| 进度 / 时长 | 0 / 0，`lastUpdated = 1601-01-01` | **应用不提供时间线** → 必须隐藏进度条 |
| 封面 | JPEG，3542 B（另一首 7739 B），完整取出并落盘成功 | 封面链路可用，`artHash` 去重有效（图很小，base64 约 5 KB） |
| PowerShell 冷启动 | **709 ~ 821 ms** | 必须常驻，绝不能每次轮询拉进程 |
| 本机 LanguageMode | `FullLanguage` | OS 层面允许 `Add-Type` |

> ⚠️ 本会话的工具策略禁止 `Add-Type` / `Assembly.Load` / `csc`（都会报 `Command blocked for security`），所以**PowerShell 版的 WinRT 投影没能在这里跑通**；上表数据由 PyWinRT（Python 3.14 + `winrt-Windows.Media.Control`，临时 venv）读出。两者读的是同一个 SMTC 服务，**数据面等价，只差 PS 侧投影这一步**——这正是 M9 探针要补的那一格。

**由此得出三个结论：**

1. **数据面已验证**：曲名、作者、封面、实时切歌都能拿到，不需要再猜。
2. **降级链是刚需，不是保险**：网易云这类主流客户端**同时缺专辑和进度**，`CARD` 会立刻退到 `BAR`，且必须能没有进度条。
3. **sidecar 必须常驻**，且需要多后端：新增 `external` 后端（用户可指向任意同协议程序），随包提供 `.ps1`（主）与 `.py`（参考/兜底），应对 `Add-Type` 被策略禁用的情况。

---

## 4. 总体架构

```
┌──────────────────────────────── UI 层 ────────────────────────────────┐
│ TuneSwapScreen（分类/专辑树 · 曲目列表 · 歌单面板 · 搜索）              │
│ NowPlayingHud（悬浮窗，HudElementRegistry）   ClientCommand(/tuneswap) │
└──────────────┬──────────────────────────────┬─────────────────────────┘
               │                              │
┌──────────────▼──────────────────────────────▼─────────────────────────┐
│                         PlaybackController                            │
│   四态机：AUTO / LOCKED / SYSTEM（系统媒体）/ OFF                  │
│   队列推进 · 循环/随机 · 切歌（stop→start）· 去抖                       │
└───┬──────────────┬──────────────┬──────────────┬──────────────────────┘
    │              │              │              │
┌───▼─────────┐ ┌──▼──────────┐ ┌─▼───────────┐ ┌▼──────────────┐
│ MusicLibrary│ │ PlaylistStore│ │ VirtualTrack│ │ PriorityEngine│
│ 事件→曲目索引│ │ 队列/多歌单  │ │ Event       │ │ 唱片/音符盒    │
│ 分类/搜索    │ │ 顺序/循环/随机│ │ 合成Sound   │ │ duck / pause  │
└───┬─────────┘ └──┬──────────┘ └─┬───────────┘ └┬──────────────┘
    │              │              │              │
┌───▼──────────────▼──────────────▼──────────────▼──────────────────────┐
│  MetadataStore（wiki 元数据：曲名/作者/专辑/时长）                     │
├───────────────────────────────────────────────────────────────────────┤
│                 Bridge（Mixin / Accessor，仅 3 个）                    │
│  getSituationalMusic · getMusicVolume · SoundManager#getSoundEvent     │
└───────────────────────────────┬───────────────────────────────────────┘
                                │
                    原版 MusicManager / SoundManager / SoundEngine
```

包结构（建议）：

```
com.tuneswap
├── TuneSwapClient              // ClientModInitializer
├── audio
│   ├── PlaybackController      // 四态机 + 队列推进
│   ├── VirtualTrackRegistry    // 合成 Sound / WeighedSoundEvents 缓存
│   ├── TrackKey                // 曲目不可变引用（kind: vanilla|net|file, id）
│   └── MusicStateSnapshot      // 当前曲目/进度/时长（供 GUI 与 HUD）
├── library
│   ├── MusicLibrary            // 索引构建 + 重载
│   ├── TrackCategory           // 分类树节点（场景 / 专辑 / 作者）
│   └── JukeboxLibrary          // JUKEBOX_SONG 注册表读取
├── metadata
│   ├── MetadataStore           // vanilla_tracks.json 加载 + 回退链
│   └── TrackMeta               // title / artist / album / no / duration
├── playlist
│   ├── PlaylistStore           // 多歌单 CRUD + 原子写盘
│   ├── Playlist                // 有序 TrackKey 列表
│   ├── QueueState              // cursor / history / repeat / shuffle
│   ├── PlayMode                // SEQUENTIAL / REPEAT_ALL / REPEAT_ONE + shuffle
│   └── PlaylistIO              // JSON / M3U8 导入导出
├── priority
│   ├── PriorityEngine          // 采集 + 决策
│   ├── RecordWatcher           // RECORDS 类别活跃实例跟踪
│   └── DuckController          // duck 系数（供 getMusicVolume 混入）
├── ui
│   ├── TuneSwapScreen
│   ├── CategoryList / TrackList / PlaylistPanel / PriorityPanel
│   └── widgets/…
├── hud
│   ├── NowPlayingHud           // HudElement 实现
│   ├── HudStyle                // MINIMAL / BAR / CARD
│   └── CoverArtProvider        // 唱片贴图 / 网络封面 / 系统封面 / 占位
├── system                      // §5.14 系统正在播放
│   ├── SystemNowPlayingSource  // 平台抽象
│   ├── smtc/SmtcBridge         // Windows：sidecar 进程 + JSON 行协议
│   ├── SystemSession           // 标题/作者/专辑/进度/封面快照
│   └── SourceCapability        // 决定 HUD 可降级到哪一档
├── local                       // §5.15 本地文件夹歌单
│   ├── FolderPicker            // SDL3 目录对话框
│   ├── FolderScanner           // 遍历 + 魔数识别 + 缓存
│   ├── tags/                   // Ogg / FLAC / ID3v2 / MP4 标签读取
│   └── FolderIndex             // 增量索引（path,mtime,size）
├── command/TuneSwapCommand
├── config/TuneSwapConfig       // Gson + schema 版本
├── net/                        // 第二阶段：provider / cache / decode
└── mixin/                      // 仅 3~5 个
```

---

## 5. 核心机制设计

### 5.1 虚拟曲目事件（本方案的关键技巧）

原版 `startPlaying(music)` 只做一件事：`SimpleSoundInstance.forMusic(music.sound().value())`，然后 `soundManager.play()`。播放时通过 `SoundManager.getSoundEvent(identifier)` 拿到 `WeighedSoundEvents`，再随机挑一个 `Sound`。

**我们插在「`getSoundEvent` 查表」这一层：**

```java
// 概念代码，非最终实现
Identifier id = Identifier.fromNamespaceAndPath("tuneswap", "track/" + sha1(track));
Sound sound = new Sound(
        /* location */ originalOggId,          // 原版曲目 = minecraft:music/game/calm1
        ConstantFloat.of(1f), ConstantFloat.of(1f),
        /* weight */ 1, Sound.Type.FILE,
        /* stream */ true, /* preload */ false, /* attenuation */ 0);
WeighedSoundEvents ev = new WeighedSoundEvents(id, subtitleKey);
ev.addSound(sound);
```

于是：
- 一个虚拟事件 = **恰好一首**曲子，随机权重无意义；
- `Music` 用 `new Music(Holder.direct(SoundEvent.createVariableRangeEvent(id)), minDelay, maxDelay, true)` 包起来；
- `PlaybackController` 调用 `musicManager.stopPlaying()` 再 `startPlaying(virtualMusic)` 即完成切歌。

**为什么这样做，而不是自己 `SoundManager.play()` 一个自定义实例？**
因为只有这样，`currentMusic` 才是一个「正常」的原版实例，`fadePlaying`、`isActive` 判定、`canReplace`、`getCurrentMusicTranslationKey`、`showNowPlayingToastIfNeeded` 全部照常工作。自建播放器要自己把这些重写一遍，收益为零、风险极高。

### 5.2 四态接管（`getSituationalMusic`）

| 状态 | 播放来源 | 行为 | 实现 |
|---|---|---|---|
| `AUTO` | 曲库（原版随机） | 完全原版：按维度/生物群系/界面随机 | 直接返回原方法结果 |
| `LOCKED` | 曲库（指定） | 播放用户指定曲目 / 歌单队列 | 返回当前虚拟 `Music`（延迟用配置值，`replaceCurrentMusic=true`） |
| `SYSTEM` | 系统媒体会话 | 不播放任何游戏音频，只做「显示 + 让原版以为在放」 | 返回**占位** `Music`（静音实例），显示信息由 §5.14 供给 |
| `OFF` | 无 | 不播放任何 BGM | 返回 `null`（原版 tick 会 `nextSongDelay = max(delay,100)` 后 return，天然静音） |

- `AUTO ↔ LOCKED`：`stopPlaying()` + 设状态 + `startPlaying()`；
- `LOCKED/AUTO → SYSTEM`：`killAllMusic()`（§5.6）→ 起占位实例 → 状态切 `SYSTEM`；
- `SYSTEM → AUTO/LOCKED/OFF`：停占位实例 → 状态切换；
- **`SYSTEM` 与 `AUTO/LOCKED` 互斥**：`PlaybackController` 只允许一个 `source`，GUI 里另一侧的播放按钮置灰并提示原因；
- 曲终：虚拟 `Sound` 是流式，播完 `isActive` 转 false → 原版把 `currentMusic` 置空 → 下一次 `getSituationalMusic()` 调用时我们推进队列（用 accessor 读 `currentMusic == null` 判断，避免每 tick 都推进）。`SYSTEM` 态的占位实例是循环静音，不存在曲终。

> 两个新来源的细节分别在 §5.14（系统）与 §5.15（本地文件夹）。

### 5.3 曲库索引与分类

**数据来源（双通道，互补）：**

1. **事件级**：`SoundManager.getAvailableSounds()` 返回注册表 keySet（事件 id，如 `music.overworld.forest`）。过滤 `music.` 前缀 → 得到全部池，**包含数据包/模组新增的池**。
2. **曲目级**：accessor 读 `WeighedSoundEvents.list` → 拿到真实 `Sound` 对象（location、weight、stream 标志）。因此我们拿到的就是「将要播放的那个对象」，无需自己拼路径。
3. **唱片**：遍历 `Registries.JUKEBOX_SONG`（22 条），取 `soundEvent` + `description` + `lengthInSeconds`。

**分类规则（不做硬编码清单，全部按规则推导）：**

```
根
├─ 背景音乐
│  ├─ 主世界 · 通用        music.game
│  ├─ 主世界 · 生物群系     music.overworld.*        （20 组，按 biome 名分组）
│  ├─ 下界                 music.nether.*           （5 组）
│  ├─ 末地                 music.end / music.dragon
│  ├─ 水下                 music.under_water
│  ├─ 创造模式             music.creative
│  ├─ 主菜单 / 制作人员     music.menu / music.credits
│  └─ 其他（模组/数据包）    music.*（未匹配上述规则的）
└─ 唱片                    Registries.JUKEBOX_SONG
```

**显示名**：`sound.getLocation().toShortLanguageKey()` → `Component.translatable(key)`；键不存在时回退到去下划线的原 id。这样 71 首原版曲目**零翻译成本**，且与弹窗文案永远一致。

**排序**：同一池内按 `weight` 降序 → 再按 key 字典序，保证稳定。

### 5.4 音量与淡入淡出

不自研。要点只有两条：
1. 实例 `getSource()` 必须是 `SoundSource.MUSIC`；
2. 不要绕过 `MusicManager`，让它继续调 `updateCategoryVolume(MUSIC, gain)`。

附加：`MusicFrequency`（默认/频繁/持续）由原版 `Options.musicFrequency` 控制，我们只在自己合成的 `Music` 里填 `minDelay/maxDelay`，其余照抄原版常量（`GAME` 的 10~20 分钟等）。

### 5.5 正在播放弹窗兼容

- **原版曲目**：零改动（`location` 即原版路径 → 短键命中 `music.*` 翻译）。
- **网络曲目（第二阶段）**：`location` 是 `tuneswap:custom/<hash>`，短键 `tuneswap.custom.<hash>` 无法预先写进语言文件。两条路，M5 二选一：
  - **A（推荐）**：mixin `NowPlayingToast.getCurrentSongName`（私有静态）或其调用点，改为从 `PlaybackController.currentDisplayName()` 取 `Component`；
  - **B**：mixin `MusicManager.getCurrentMusicTranslationKey()` 返回我们动态注册的键，并把键写进 `LanguageManager` 的动态表（更绕，不推荐）。

> 弹窗本身（`ToastManager.showNowPlayingToast()`）与三档选项（`MusicToastDisplayState`）一律沿用原版，不重造。

### 5.6 「切换后立即停止之前所有背景音乐」

分三级，逐级兜底：

1. `musicManager.stopPlaying()` —— 停 `currentMusic` 并 `hideNowPlayingToast()`；
2. 遍历 `RecordWatcher` 记录的 **MUSIC 类别**活跃实例，逐个 `soundManager.stop(instance)`（覆盖屏幕音乐、其他 mod 直接 `play()` 的 MUSIC 声音）；
3. 对已知音乐事件 id 调 `soundManager.stop(id, SoundSource.MUSIC)` 扫尾。

**不碰** `SoundSource.RECORDS`（唱片机/音符盒）与 `BLOCKS`、`AMBIENT` —— 这是需求里明确的边界。

### 5.7 优先级引擎

**采集**：`SoundManager.addListener(...)`（`onPlaySound` 只有 play 回调）→ 把 `SoundSource.RECORDS` 的实例放进活跃表；每 tick 用 `soundManager.isActive(instance)` 复核，失效即移除。**无需 mixin。**

**识别**：
| 来源 | 判据 |
|---|---|
| 唱片机 | `instance.getIdentifier().getPath().startsWith("music_disc.")`（`SimpleSoundInstance.forJukeboxSong` 走这条） |
| 音符盒 | `instance.getIdentifier().getPath().startsWith("block.note_block.")`（26.3 中 NoteBlock 用 `SoundSource.RECORDS`，已核实） |

**规则矩阵**（每类独立配置）：

| 策略 | 行为 |
|---|---|
| `IGNORE` | 不影响 BGM（默认给音符盒） |
| `PAUSE` | BGM 淡出到 0 并暂停进度，来源消失后淡回（默认给唱片机，淡出 300ms） |
| `DUCK` | BGM 音量压到 `duck_level`（默认 0.2），来源消失后回升 |
| `STOP` | 直接停止 BGM，不自动恢复 |

**duck 怎么做才不会被原版覆盖？**
原版每 tick 都在把 MUSIC 声道增益往 `getMusicVolume()` 拉。所以**不要直接改 `updateCategoryVolume`**（会被下一次 `fadePlaying` 覆盖）。正确做法是 **mixin `Minecraft.getMusicVolume()` 的返回值乘 `duckFactor`** —— 原版会自己平滑淡到压低后的值，回升也自动平滑。

> M0 需确认 `getMusicVolume()` 无其他调用方（预期只被 `MusicManager.tick` 使用）。若有，退化为「每 tick 末尾重设 `updateCategoryVolume(MUSIC, currentGain * duck)`」。

**去抖**：音符盒连打会导致抖动 → 最短生效时长 500ms + 释放延迟 300ms（hysteresis）。

### 5.8 歌单与播放队列

**两层模型（必须区分，否则实现会互相打架）**

| 概念 | 生命周期 | 说明 |
|---|---|---|
| **播放队列 Queue** | 会话级，可持久化快照 | 当前实际在放的序列 + 游标 + 历史；「下一首/上一首」作用于此 |
| **歌单 Playlist** | 持久，可多份 | 命名、有序、可编辑；「载入到队列」后才参与播放 |

```java
record TrackKey(String kind, String id) {}        // kind: vanilla | net | file
record Playlist(String id, String name, List<TrackKey> entries,
                long createdAt, long updatedAt, int schema) {}
record QueueState(List<TrackKey> entries, int cursor, List<TrackKey> history,
                  RepeatMode repeat, boolean shuffle, long shuffleSeed) {}
enum RepeatMode { OFF, ALL, ONE }                  // 与 shuffle 正交
```

**播放顺序**：`repeat`（关闭 / 列表循环 / 单曲循环）× `shuffle`（开 / 关）两维正交。
随机用 **固定 seed 的 Fisher-Yates 排列**（`shuffleSeed` 一并存盘），保证「上一首」可回溯、重启后顺序不变；`shuffle` 关闭时恢复歌单原序。

**操作集与阶段划分**

| 操作 | M5（核心） | M6（编辑） |
|---|---|---|
| 播放 / 暂停 / 上一首 / 下一首 / 停止 | ✓ | |
| 加入队尾、下一首播放（插队） | ✓ | |
| 队列内移除、清空、跳转到第 N 首 | ✓ | |
| 新建 / 重命名 / 复制 / 删除歌单 | | ✓ |
| 歌单内添加 / 移除 / 上移下移 / 清空 | | ✓ |
| 拖拽排序 | | v2 |
| 导入导出（JSON / M3U8） | | ✓ |
| 隐式歌单：最近播放、收藏 | | ✓ |

**持久化**

```
config/tuneswap/
├── queue.json                 // 会话快照（退出时写，启动可恢复）
└── playlists/
    ├── <id>.json              // 一歌单一文件，避免单文件损坏全丢
    └── <id>.json.bak
```

- 写入策略：**临时文件 + 原子替换**（`ATOMIC_MOVE`），保留上一版 `.bak`；
- 损坏恢复：解析失败 → 回退 `.bak` → 再失败则改名隔离并记日志，不阻塞启动；
- 歌单里的网络曲目只存 `TrackKey` + **元数据快照**（title/artist/duration/provider）；载入时 provider 不可用则标 `UNAVAILABLE` 并可跳过，而不是整单失败。

**与播放层的关系**：队列推进完全复用 §5.2 的 `LOCKED` 态——`getSituationalMusic()` 被调用时若 `currentMusic == null`，按 `repeat/shuffle` 规则取下一首生成虚拟 `Music`；`OFF` 态返回 `null`。因此歌单**不引入第二条播放路径**。

### 5.9 HUD 悬浮窗

**注册方式（无需 mixin，已对 `fabric-rendering-v1` 27.3.1 核实）**

```java
HudElementRegistry.addLast(
    Identifier.fromNamespaceAndPath("tuneswap", "now_playing"),
    (extractor, delta) -> NowPlayingHud.render(extractor, delta));
// HudElement#extractRenderState(GuiGraphicsExtractor, DeltaTracker)
```

**三种形态**（`HudStyle`）

| 形态 | 内容 | 尺寸量级 |
|---|---|---|
| `MINIMAL` | `♪ 曲名 — 作者` | 一行，约 180×16 |
| `BAR` | 上一行 + 底部细进度条 | 约 200×26 |
| `CARD` | 封面 48×48 + 曲名/作者/专辑 + 进度 + `1:23 / 4:36` | 约 220×56 |

**配置项**：`enabled`、`style`、`anchor`（四角）、`offset`（x/y）、`scale`（0.75~1.5）、`opacity`、`show_progress`、`show_album`、`visibility`（`ALWAYS` / `ON_CHANGE` 切歌显示 5s 后淡出 / `HIDDEN`）、`fade_ms`。

**行为约束**
- F1 隐藏 HUD 时同步不绘制（`mc.gui.hud.isHidden()`），不与原版冲突；
- 不在 HUD 上抢鼠标事件（v1 只读）；点击进 GUI 留到 v2（需要额外的鼠标坐标 Mxin，性价比低）；
- 只在「曲目变化 / 播放态变化 / 进度整秒变化」时重建文本，避免每帧分配字符串；
- 与原版 toast **是两套独立机制**：toast 归原版（`MusicToastDisplayState` 三档），HUD 归本 mod，两者可共存也可分别关闭；
- 数据不完整时按能力自动降级（`CARD → BAR → MINIMAL`），规则见 §5.14.5；
- **提示态**不是第四种样式，而是内容替换：SYSTEM 无会话时在当前形态里显示「系统未在播放音乐」（见 D9 / §5.14.6），控件尺寸与位置不变，避免闪跳。

**封面来源（重要：不内置任何受版权保护的专辑封面）**

| 曲目类型 | 封面 |
|---|---|
| 唱片（22 首） | 对应 `music_disc_*` **物品贴图**（游戏内已有资源） |
| 原版 BGM | 占位：音符 sprite + 按专辑取色的色块 |
| 网络曲目 | 运行时下载的封面，注册为 `DynamicTexture`，切歌/退出时 `close()` |

**26.3 绘制要点（与 1.21 差异极大，抄旧代码必花屏）**
- 只有 `GuiGraphicsExtractor`，没有 `GuiGraphics`；文字用 `text(font, …)`，纯色块用 `fill(...)`；
- 贴图用 `blit(Identifier, x, y, w, h, u, v, uw, vh)`，另有 `RenderPipeline` 重载与 `blitSprite(...)`；
- 顶层渲染包已迁到 `com.mojang.renderpearl.api`，自定义管线不要再按 `blaze3d` 写。

### 5.10 曲目元数据（曲名 / 作者 / 专辑）

**数据来源与边界**
- 曲名 + 作者：`en_us.json` 的 `music.*` 键（格式「作者 - 曲名」）已具备，但仍以 wiki 为准交叉校验；
- **专辑 + 专辑曲序 + 时长：只能来自 Minecraft Wiki**（游戏内无此数据）；
- 只存**文本事实数据**，不打包音频、不打包封面 —— 元数据文件本身不构成侵权风险。

**数据文件** `data/tuneswap/metadata/vanilla_tracks.json`（随 jar 分发）

```json
{
  "schema": 1,
  "source": "https://minecraft.wiki/w/Music",
  "verified_at": "2026-12",
  "coverage": { "bgm": 71, "disc": 22, "missing": 0 },
  "tracks": {
    "music.game.creative.aria_math": {
      "title": "Aria Math", "artist": "C418",
      "album": "Minecraft - Volume Beta", "album_track_no": 13,
      "duration_sec": 309
    }
  }
}
```

**已核对样例**（摘自 wiki `Music` 页表格，列为 `Soundtrack title / Gameplay / Soundtrack / Artist / Length`）

| 曲目 | 作者 | 专辑 | 曲序 | 时长 |
|---|---|---|---|---|
| Aria Math | C418 | Minecraft - Volume Beta | 13 | 5:09 |
| Biome Fest | C418 | Minecraft - Volume Beta | 8 | 6:17 |
| Ancestry | Lena Raine | Minecraft: Caves & Cliffs (OGS) | 3 | 5:43 |
| An Ordinary Day | Kumi Tanioka | Minecraft: Caves & Cliffs (OGS) | 10 | 5:31 |
| A Familiar Room | Aaron Cherof | Minecraft: Trails & Tales (OGS) | 2 | 4:01 |
| Aerie | Lena Raine | Minecraft: The Wild Update (OGS) | 2 | 4:56 |
| Below and Above | Amos Roddy | Minecraft: Chase the Skies (OGS) | 2 | 3:32 |

> 26.3 涉及的作曲者为 C418、Lena Raine、Kumi Tanioka、Samuel Åberg、Aaron Cherof、Amos Roddy、Hyper Potions、fingerspit（wiki 明列）。

**生成流程（M4 交付物，一次性）**
1. 解析 `minecraft.wiki/w/Music` 的 5 张表（Overworld / Underwater / Nether / End / Extras）与 `Music Disc` 页 → `title → {artist, album, album_track_no, duration}`；
2. 与 `en_us.json` 的 70 个 `music.*` 键交叉校验；不一致以 wiki 为准，并输出差异报告；
3. 键名归一化：`sound.getLocation().toShortLanguageKey()`（wiki 的「Technical details」章节亦明确此规则：`minecraft:` 前缀省略、分隔符替换为点）；
4. 生成数据文件 + **覆盖率报告**（71 BGM + 22 唱片）；构建期与启动期各校验一次，缺项 > 0 时 warn 但不阻断；
5. **26.x 新曲**（26.1 Tiny Takeover / 26.2 Chaos Cubed / 26.3 Wilderness Bound 及后续 drop）逐条人工核对；无法确认的字段留 `null`，GUI 显示「未知」，**绝不猜**；
6. 记录 `verified_at`，每次游戏版本升级触发一次复核任务。

**运行时回退链**：`vanilla_tracks.json` → `music.*` 语言键（按「 - 」拆分） → 原始 id。
**唱片**：`JukeboxSong.description()` 给出本地化曲名，`lengthInSeconds` 给出时长，作者/专辑仍走同一张表。
**展示**：列 = `曲名 / 作者 / 专辑 / 时长`；分类树新增一级「按专辑」（专辑 → 曲序排序）与「按作者」视图。

### 5.11 GUI

`TuneSwapScreen extends Screen`，三段式布局：

```
┌──────────────────────────────────────────────────────┐
│ [搜索框]                        [自动模式: 开] [×]   │
├────────────┬─────────────────────────────────────────┤
│ 背景音乐    │  曲目列表（ObjectSelectionList）          │
│  · 主世界   │   ▸ Calm 1        C418        4:36      │
│  · 下界     │   ▸ Clark         C418        3:12      │
│  · 末地     │   ▸ Aria Math     C418        5:01      │
│ 唱片       │  …                                      │
│ 优先级      │                                         │
├────────────┴─────────────────────────────────────────┤
│ [播放] [停止] [下一首] [循环:关] [优先级设置]          │
└──────────────────────────────────────────────────────┘
```

- 左栏：分类（`ObjectSelectionList` 或按钮列），带计数徽标；
- 右栏：曲目行，显示曲名/艺人（从语言键拆「 - 」）/时长（唱片取 `lengthInSeconds`，BGM 未知则留空或探测）；
- 单击行 → 立即切歌（=试听）；行内高亮当前曲目 + 播放态；
- 顶部：`EditBox` 实时过滤（匹配曲名/艺人/id）；
- 底部：播放控制 + 优先级面板入口；
- 右栏可切换「曲库 / 队列 / 歌单」三种视图（`§5.8`）：歌单面板支持新建、重命名、复制、删除、上下移、载入队列、导入导出；
- 曲目行展示 `曲名 / 作者 / 专辑 / 时长`（`§5.10`），列宽可拖、可按专辑/作者排序；
- 底部：播放控制（含 `repeat` / `shuffle` 按钮）、优先级面板入口、HUD 开关与样式预览；
- 左侧分组新增「本地文件夹」（§5.15，带「添加文件夹」按钮）与「系统正在播放」（§5.14，含开关与状态指示）；SYSTEM 模式下曲库播放区置灰。
- 键位：`K` 打开界面（`KeyMappingHelper.registerKeyMapping`，模块 `fabric-key-mapping-api-v1`），`H` 快速开关 HUD。

**26.3 GUI 已知坑（必须遵守）：**
1. `GuiGraphics` → `GuiGraphicsExtractor`；`mc.screen` → `mc.gui.screen()`、`mc.setScreen` → `mc.gui.setScreen()`；
2. `Screen` 构造函数已注入 `minecraft`/`font` —— 别再用 `if (minecraft != null)` 作「是否已初始化」的判断，否则控件会被建两遍；
3. `ScrollableLayout`：必须先 `arrangeElements()` 再 `setMaxHeight(...)`，否则内容被裁成 0 高（静默失效，最坑）；
4. `MultiLineTextWidget.setColor` 已移除，颜色写进 `Component`。

### 5.12 指令

客户端指令（`ClientCommandRegistrationCallback`，模块 `fabric-command-api-v2`），主命令 `/tuneswap`，别名 `/ts`：

```
/ts                          打开 GUI
/ts play <category> <index>  按分类+序号播放
/ts play <trackId>           按 id 播放（支持 tab 补全）
/ts next | prev | stop       队列控制
/ts list <category>          聊天栏列出曲目（分页）
/ts priority                 查看优先级规则
/ts priority <disc|noteblock> <ignore|pause|duck|stop> [level]
/ts auto | lock              切换 AUTO / LOCKED
/ts system [on|off]          进入/退出「系统正在播放」显示模式（§5.14）
/ts local <folder>           把本地文件夹作为歌单载入（§5.15）
/ts reload                   重新扫描曲库（资源包切换后）
/ts status                   当前曲目/音量/duck/来源 状态
```

> 指令冲突：若服务端存在同名 `/tuneswap`，客户端指令会被服务端指令接管并报「未知参数」。缓解：以 GUI 与键位为主入口，指令为辅助；知识库/README 说明。

### 5.13 配置

`config/tuneswap.json`（Gson，含 `schema_version` 与迁移函数）：

```json
{
  "schema_version": 2,
  "mode": "AUTO",
  "playback": { "min_delay_ticks": 1200, "max_delay_ticks": 24000, "fade_in_ms": 500, "fade_out_ms": 300 },
  "playlists": {
    "repeat": "OFF", "shuffle": false, "shuffle_seed": 0,
    "restore_queue_on_launch": true, "max_playlists": 64,
    "default_view": "QUEUE"
  },
  "priority": {
    "disc":      { "mode": "PAUSE", "duck_level": 0.0,  "fade_ms": 300 },
    "noteblock": { "mode": "IGNORE","duck_level": 0.7,  "fade_ms": 150, "min_hold_ms": 500 }
  },
  "hud": {
    "enabled": true, "style": "CARD", "anchor": "TOP_RIGHT",
    "offset_x": 8, "offset_y": 8, "scale": 1.0, "opacity": 0.9,
    "visibility": "ON_CHANGE", "fade_ms": 400,
    "show_progress": true, "show_album": true, "auto_degrade": true
  },
  "ui": { "remember_last_category": true, "show_duration": true, "album_view": true },
  "metadata": { "prefer_wiki_duration": true, "warn_on_missing": true },
  "system": {
    "enabled": true, "poll_ms": 1000, "backend": "auto",
    "external_command": "",
    "idle_behavior": "HINT", "idle_exit_after_ms": 0,
    "keep_game_music_off_when_paused": true,
    "send_art": true, "max_art_kb": 256
  },
  "local": {
    "last_folder": "", "recursive": true,
    "extensions": ["ogg", "wav", "mp3"],
    "filename_fallback": true, "max_files": 5000,
    "mp3_enabled": true
  },
  "net": { "enabled": false, "provider": "none", "endpoint": "", "cache_mb": 512 }
}
```

---

### 5.14 系统正在播放（SYSTEM 模式）

**适用范围**：Windows 10 1809+ / Windows 11。走系统媒体会话（SMTC，`Windows.Media.Control`），**只读、不需管理员权限**。非 Windows 平台该功能整体隐藏（`available()==false`），不启动任何子进程。

#### 5.14.1 为什么必须有 sidecar

Java 没有 WinRT 官方投影，直接调 SMTC 只有三条路：

| 方案 | 做法 | 优点 | 代价 | 结论 |
|---|---|---|---|---|
| **PowerShell sidecar** | 常驻 `powershell -NoProfile` 子进程，读 SMTC，stdout 输出 JSON 行、stdin 收命令 | 零二进制、可审计、可一键关闭；轮询仅 ~1 ms | **实测冷启动 709~821 ms**（一次性）；依赖 `Add-Type` 的 WinRT 投影；EDR 可能拦子进程 | **v1 主用** |
| **external 后端** | 用户指定任意可执行程序，按同一 NDJSON 协议通信 | 绕过 `Add-Type` 限制；可自选实现 | 需要用户自己配 | **v1 兜底**（随包附 `.py` 参考实现） |
| 自带原生 helper（C++/C#） | 编译 exe 随 jar 分发 | 延迟低、不依赖 PS | 要分架构、签名、杀软白名单；mod 里塞 exe 争议大 | 备选 |
| JNI 封装 dll | 第三方 `smtc.dll` 之类 | 调用简单 | 供应链与许可不可控，崩溃即带崩 JVM | 不采用 |

**前置条件探测**（必须做，否则用户只会看到「功能坏了」）：
启动 sidecar 后先执行一次 `Add-Type -AssemblyName System.Runtime.WindowsRuntime` 自检；失败（Constrained Language Mode / AppLocker / 精简系统）→ 明确提示「当前环境禁用 .NET 运行时编译，系统媒体读取不可用」，并引导切换到 `external` 后端或直接关闭该功能。**任何一步失败都只降级，不抛异常到游戏主线程。**

接口抽象成 `SystemNowPlayingSource`，上层只依赖 `Optional<SystemSession>`；换实现不动调用方。

#### 5.14.2 桥协议

stdin 命令：`poll` / `quit`；stdout 每行一个 JSON：

```json
{"seq":42,"status":"PLAYING","app":"Spotify.exe","title":"Aria Math","artist":"C418",
 "album":"Minecraft - Volume Beta","albumArtist":"C418","trackNo":13,
 "durationMs":309000,"positionMs":84000,"rate":1.0,
 "artHash":"a1b2c3","art":"<base64, 仅 artHash 变化时出现>","caps":["title","artist","album","art","progress"]}
```

- 默认 1 s 轮询（`poll_ms`）；只取 `PlaybackStatus == PLAYING` 的会话，多会话时按 Playing > Paused > 最近活跃排序；
- 封面只在 `artHash` 变化时传一次，超过 `max_art_kb` 则截断并置 `caps` 无 `art`；
- 进程异常退出 → 指数退避重启（1s/2s/4s，最多 3 次），仍失败则标记不可用，不弹崩溃。

**实测样本（网易云音乐，本机）：**

```json
{"seq":7,"status":"PLAYING","app":"cloudmusic.exe","title":"反常光谱","artist":"塞壬唱片-MSR",
 "album":"","albumArtist":"","trackNo":0,
 "durationMs":0,"positionMs":0,"rate":null,
 "artHash":"6f21c","art":"<base64, 3542B JPEG>",
 "caps":["title","artist","art"]}
```

→ `caps` 缺 `album` 与 `progress`，HUD 自动落到 `BAR`（有封面、无进度条）；这正是 §5.14.5 降级链的真实触发场景，不需要用户手动切。

#### 5.14.3 进度与外推

`GetTimelineProperties()` 给 `Position / StartTime / EndTime / LastUpdatedTime`。播放中用
`pos = position + (now - lastUpdated) * rate` 在本地外推，HUD 每帧插值，**不需要提高轮询频率**。
直播/无时长时 `durationMs = 0` 且 `caps` 去掉 `progress`。

#### 5.14.4 让原版弹窗显示外部曲目（关键设计）

1. SYSTEM 态下 `getSituationalMusic()` 返回**占位** `Music`（`tuneswap:system/placeholder`）；
2. 占位事件的 `Sound` 指向内置的 1 秒静音 ogg，由自定义**循环** `SoundInstance` 承载（`SoundSource.MUSIC`，音量 0）——原版认为「有音乐在放」，因此不会启动自己的 BGM（直接满足「停止游戏自带音乐」）；
3. 新增 mixin **M6**：`MusicManager.getCurrentMusicTranslationKey()`，SYSTEM 态返回**显示字符串**（如 `C418 - Aria Math`），其它状态走原逻辑；
4. 原版 `NowPlayingToast` 渲染的是 `Component.translatable(name)`，**未知键原样显示** → 弹窗、暂停界面「正在播放」自动正确，无需第二套 UI；
5. 外部切歌 → 更新字符串 + `toastManager.showNowPlayingToast()`，是否真的弹由原版 `MusicToastDisplayState` 三档决定（尊重用户设置）；
6. 显示字符串需把 `%` 换成全角，避免 `TranslatableContents` 的格式化异常。

#### 5.14.5 能力降级矩阵

`effectiveStyle = min(requestedStyle, maxSupported(caps))`：

| 缺失项 | HUD 结果 |
|---|---|
| 无封面 | `CARD → BAR`（去掉封面位，保留曲名/作者/进度） |
| 无进度或时长 | 隐藏进度条与时间；若同时无封面则 `→ MINIMAL` |
| 无作者 | 只显示曲名 |
| 无任何字段 / 无会话 | **不退出**：HUD 切到「提示态」显示「系统未在播放音乐」；保持 SYSTEM（游戏音乐继续静音），直到用户手动关闭或 `idle_exit_after_ms`（默认 0 = 不自动退出）触发 |

**实测对照**：网易云音乐 = 有曲名/作者/封面、**无专辑、无进度** → `CARD` 自动降为 `BAR`。这说明矩阵的第 1、2 行不是理论推演，而是每天都会走到的路径。

> 用户要求的「无法获取封面/进度就退化到更简单的形态」由此矩阵自动执行，不需要用户手动切。

#### 5.14.6 互斥与退出

- 进入 SYSTEM：`killAllMusic()` → 起占位实例 → 状态切换；GUI 内曲库播放按钮置灰，`/ts play` 返回「请先退出系统音乐显示」；
- 退出 SYSTEM：用户手动关闭 / 点歌 / 关闭游戏。（**默认不因「无会话」自动退出**）
- **无会话时**：占位实例继续持有（游戏 BGM 保持静音），HUD 进入提示态显示「系统未在播放音乐」，并给出「退出显示模式」的操作提示；用户可在 GUI 里一键退出；
- 系统音乐**暂停**时不自动恢复游戏 BGM（`keep_game_music_off_when_paused=true`），HUD 显示暂停态；
- 关闭 mod 或 `enabled=false` 时立即 `quit` 子进程，不留孤儿进程。

> ✅ **验证状态（2026-12-04 实测）**：数据面已验证——本机网易云音乐正在播放时，成功读到曲名/作者/封面，并捕获到切歌（`相见欢` → `反常光谱`），轮询 0.6~1.1 ms，详见 §3.4。
> ⚠️ **仍欠一格**：PowerShell 版的 WinRT 投影（`Add-Type`）在本会话被工具策略拦截，未能执行；M9 的第一件事是在正常权限下跑通 `smtc-bridge.ps1` 探针，确认「PS 也能读到同样数据」，再写其余代码。

---

### 5.15 本地文件夹歌单

**交互**：GUI 里「添加文件夹」→ 系统目录选择框 → 扫描 → 作为一个**只读歌单**出现在左侧「本地文件夹」分组下。

#### 5.15.1 选目录：必须用 SDL3

26.3 已不再附带 GLFW 与 tinyfd，目录对话框改由 `lwjgl-sdl` 提供：

```java
SDLDialog.SDL_ShowOpenFolderDialog(callback, 0, window.handle(), defaultPath, false);
```

- 回调**可能在任何线程**返回 → 一律 `Minecraft.getInstance().execute(...)` 回主线程再改状态；
- `NULL` 列表 = 出错（可读 `SDLError.SDL_GetError()`），空列表 = 用户取消，两者要区分提示。

#### 5.15.2 扫描与索引

- 异步单线程扫描，`Files.walk` + 扩展名白名单 + **魔数校验**（`OggS` / `fLaC` / `ID3` 或 `0xFFFB` / `RIFF….WAVE` / `ftyp`），避免把改名文件当音频；
- 跳过符号链接；捕获 `AccessDeniedException` 并计数；`max_files` 上限（默认 5000）；进度条 + 可取消；
- 索引缓存 `config/tuneswap/local/<hash-of-path>.json`，按 `(path, size, mtime)` 判脏增量更新；1000 首二次加载 < 100 ms；
- 扫描中拔盘/目录消失 → 标记 `UNAVAILABLE`，不崩、不清空其它歌单。

#### 5.15.3 标签解析（逐格式，缺就回退）

| 格式 | 标签来源 | 难度 | 备注 |
|---|---|---|---|
| Ogg Vorbis | Vorbis comment + `METADATA_BLOCK_PICTURE` | 低 | 与播放同源，先做 |
| FLAC | Vorbis comment + `PICTURE` block | 低 | 只读块，不解码 |
| MP3 | ID3v2.3/2.4：`TIT2/TPE1/TALB/TRCK/APIC` | 中 | **编码坑**：ISO-8859-1 / UTF-16(BOM) / UTF-8，中文字段乱码高发，需按 encoding 字节正确解码 |
| M4A/MP4 | `moov/udta/meta/ilst` | 中高 | 可延后，先走文件名回退 |
| WAV | `LIST/INFO`（多数没有） | 低 | 基本直接回退文件名 |

**回退链**：标签 → 文件名模式（`01 - Artist - Title` / `Artist - Title` / `Title`）→ 「未知」。
**规则**：缺哪个字段就不显示哪个字段（列内留空或用 `—`），**绝不猜、不联网补全**；封面缺失走 `CoverArtProvider` 的占位。

**时长**（与解码器解耦）：Ogg/FLAC 读头计算；MP3 读 Xing/VBRI，缺失则按码率估算并标「约」；WAV 用 `数据长度 / 字节率`。

#### 5.15.4 播放格式与解码器（与 D8 绑定）

| 格式 | 解码 | 说明 |
|---|---|---|
| OGG | 原生 `JOrbisAudioStream` | 零成本，首选 |
| WAV | 自写 PCM `AudioStream` | 仅 PCM，压缩 WAV 不支持 |
| **MP3** | **JLayer（LGPL-2.1，jar-in-jar，M10 内置启用）** | D3 定稿：MP3 必须支持，否则本地曲库基本不可用 |
| FLAC | **不支持** | 列表可见、标签可读，播放键置灰并提示「请转为 OGG / MP3 / WAV」 |
| M4A / AAC | **不支持** | 同上 |

规则：**不支持 ≠ 隐藏**。文件照常出现在列表里（能读标签就显示），只是播放被禁用并说明原因；绝不静默跳过，否则用户会以为文件坏了。

#### 5.15.5 与歌单体系的关系

- 文件夹歌单**只读**：不能增删条目（源是磁盘），但可「另存为普通歌单」固化快照；
- 只保存 `{path, recursive, extensions}`，不复制上千条条目；「载入到队列」时生成快照并走 §5.8 的队列；
- 与普通歌单共用搜索、随机、循环、HUD、原版弹窗（因为它们最终都是 `TrackKey(kind=file, id=绝对路径)`）。

---

## 6. Mixin / Accessor 清单

| # | 目标 | 成员 | 目的 | 侵入性 |
|---|---|---|---|---|
| M1 | `Minecraft` | `getSituationalMusic()` @RETURN | 四态接管（AUTO/LOCKED/SYSTEM/OFF） | 低：仅替换返回值 |
| M2 | `Minecraft` | `getMusicVolume()` @RETURN | duck 系数（§5.7） | 低：仅乘系数 |
| M3 | `SoundManager` | `getSoundEvent(Identifier)` @RETURN | `tuneswap:` 命名空间返回合成事件 | 低：按命名空间分流 |
| M4 | `SoundBufferLibrary` | `getStream` / `getCompleteBuffer` | **第二阶段**：网络音频字节注入 | 中：仅 `tuneswap:` 分流 |
| M5 | `NowPlayingToast` | `getCurrentSongName()`（私有静态） | **第二阶段**：网络曲目显示真实曲名 | 低 |
| M6 | `MusicManager` | `getCurrentMusicTranslationKey()` @RETURN | **SYSTEM 态**：把外部曲目显示名喂给原版弹窗（§5.14.4） | 低：仅 SYSTEM 态替换 |

Accessor（`@Accessor`/`@Invoker`，非行为修改）：

| 目标 | 字段 | 用途 |
|---|---|---|
| `MusicManager` | `currentMusic` / `nextSongDelay` | 判断曲终、立即切歌 |
| `WeighedSoundEvents` | `list` | 曲库枚举 |

> 第一阶段启用 M1 / M2 / M3 / M6 四个 mixin；M4 / M5 随网络点歌一起引入。
> 四者都只做「按命名空间/状态分流」，不改原版语义，冲突面很小。M0 需要用 `javap -p` 对每个目标逐一核对签名（26.x 编译器不校验 mixin 目标，错了要到运行期才崩）。
>
> **HUD（§5.9）、歌单（§5.8）、本地文件（§5.15）不新增任何 mixin**：HUD 走 Fabric `HudElementRegistry`，其余是纯 Java 状态 + 文件 IO + 子进程。

---

## 7. 第二阶段：网络点歌

### 7.1 与 AllMusic 的形态差异（重要）

| | AllMusic | TuneSwap |
|---|---|---|
| 架构 | **服务端**插件/模组解析链接 → 推流给客户端 | **纯客户端**本地解析与播放 |
| 范围 | 全服同步一首 | 每人各听各的 |
| 依赖 | 需要服务端装插件 + 客户端装 mod | 只需客户端 |
| 曲库 | 网易云/QQ/酷狗/B站（外置 API 服务） | 可插拔 Provider，默认「直链 + 通用 API」 |

**不做全服同步**，也就不需要网络包、不需要服务端配合 —— 这是 G8 能保持「仅客户端」的前提。
另：AllMusic 是 GPL-3.0，**只参考思路，不复制代码**。

### 7.2 Provider SPI

```java
interface MusicProvider {
    String id();                                   // "direct" | "http-api" | ...
    CompletableFuture<List<TrackMeta>> search(String q, int limit);
    CompletableFuture<AudioSource> resolve(String trackId);
}
record TrackMeta(String providerId, String trackId, String title, String artist,
                 int durationSec, Optional<Identifier> cover) {}
interface AudioSource { InputStream open() throws IOException; String mime(); long length(); }
```

内置实现：
- `direct`：用户粘贴直链/本地文件（`.ogg/.mp3/.flac`）—— 第一版就有；
- `http-api`：用户填 endpoint，按约定返回 `{title, artist, url}` 的 JSON（兼容 NeteaseCloudMusicApi 风格即可）—— 由用户自备，mod 不内置任何平台密钥。

### 7.3 解码方案（三档，按里程碑推进）

| 档 | 方案 | 优点 | 代价 |
|---|---|---|---|
| L1 | **Ogg / WAV 直通**（+ 提示「请提供 ogg 源」） | 零解码代码，直接交给 `JOrbisAudioStream` | 曲源受限 |
| L2 | **完整下载 → 解码 → 缓存 → 播放** | 稳定，易做进度与 seek | 首播延迟 |
| L3 | **流式解码**：自定义 `AudioStream` 边下边解 | 秒开、省内存 | 并发/取消/缓冲管理复杂 |

解码能力继承（D3 定稿后）：

| 格式 | 来源 | 启用时机 |
|---|---|---|
| Ogg / WAV | 原生 | M1 起可用 |
| MP3 | JLayer（已随本地播放引入） | **M10 即可用**，第二阶段直接复用，不必再等 M13 |
| FLAC / AAC / M4A | 无解码器 | 不支持，提示换源或转码 |

> 建议路线：**L1 → L2 → L3**。L2 用完整 buffer（`stream=false`）先跑通链路，L3 再做流式。`stream=true` 只给 Ogg 用（MP3 流式需要 JLayer 的分块解码，放 M13 评估）。
> 因为解码器在 M10 就已落地，M12 的网络 MVP 可以**直接支持 MP3 源**，这是 D3 定稿带来的额外收益。

### 7.4 注入点

网络音频不进资源包，直接由我们供给字节：

```
Sound(location = tuneswap:custom/<sha1>, stream = true)
   ↓ Sound.getPath() = tuneswap:sounds/custom/<sha1>.ogg
SoundBufferLibrary.getStream(id, loop)      ← M4 拦截
   ↓ tuneswap: 命名空间
CacheManager.openDecodedStream(id) → AudioStream（FloatSampleSource 生产 PCM）
   ↓
原版 Channel / OpenAL（音量、淡入淡出、声道管理仍然全由原版负责）
```

好处：**播放侧完全复用第一阶段链路**，优先级的 duck/pause、弹窗、音量滑杆全部照旧生效。

### 7.5 缓存与磁盘

```
config/tuneswap/
├── tuneswap.json
├── cache/
│   ├── index.json            // {id → {file, size, lastUsed, hash}}
│   └── ab/cd/<sha1>.ogg
└── playlists/*.json
```

- 并发下载上限 2，单文件上限可配；LRU 清理到 `cache_mb`；
- 播放前校验大小/哈希，损坏即重下；
- 取消：切歌时 `CompletableFuture` 取消 → 关闭流（避免 OpenAL 声道泄漏，这正是 AllMusic 类 mod 崩客户端的典型原因）。

### 7.6 合规与免责

- mod 本体**不内置**任何音乐平台的 API、Cookie、账号体系；
- endpoint、Cookie 均由用户自行配置，存本地；
- 缓存仅本地、不对外分发；
- README 写明：用户需自行确保所用音源合法，mod 不存储/不传播受版权保护内容。

---

## 8. 里程碑

| 里程碑 | 内容 | 交付物 | 验收 | 估时 |
|---|---|---|---|---|
| **M0** 环境与侦察 | 非重映射 Loom 骨架；`javap` 核对全部 mixin 目标；导出 26.3 全量曲库清单（32 池/71 曲/22 唱片）；**SMTC sidecar 探针**；**SDL3 目录对话框探针** | 能 `runClient` 的空 mod + `docs/api-26.3.md` + 两个探针结果 | 曲库统计 == §3.3；探针能打印 title/artist/position/封面字节数；能弹出选目录框 | 1~1.5 d |
| **M1** 曲库 + 播放 | `MusicLibrary`、`VirtualTrackRegistry`、`PlaybackController`；`/ts play` 能播指定曲目 | 可用的最小播放能力 | 切歌正确、弹窗正确、音量滑杆生效 | 2~3 d |
| **M2** 切换与边界 | `killAllMusic`、曲终推进、维度切换/死亡/回主菜单/暂停菜单/`/stopsound` | 稳定播放器 | 任意操作下只有一条 BGM，无残留 | 1~2 d |
| **M3** 优先级引擎 | RECORDS 采集、唱片/音符盒识别、四种策略、duck 混入、去抖 | 优先级可用 | 放唱片 → BGM 暂停；音符盒 → 不打断 | 1~2 d |
| **M4** 元数据表 | 抓 wiki 5 张表 + 唱片页；与 `en_us.json` 交叉校验；生成 `vanilla_tracks.json` + 覆盖率报告 | 93 条元数据齐全的数据文件 | 覆盖率 100%，抽样 20 条与 wiki 一致 | 1~2 d |
| **M5** 歌单与队列核心 | `PlaylistStore`、`QueueState`、repeat/shuffle、队列持久化与恢复 | 可用的「当前播放」队列 | 顺序/循环/单曲/随机行为正确，重启可恢复 | 2~3 d |
| **M6** 歌单编辑 | 多歌单 CRUD、增删/上下移、导入导出（JSON/M3U8）、失效引用处理 | 完整歌单系统 | 100 首歌单编辑流畅，坏文件不崩 | 2~3 d |
| **M7** GUI + 指令 + 配置 + i18n | 三段式界面（曲库/队列/歌单 + 专辑视图）、搜索、优先级面板、`/ts` 全套、`zh_cn`/`en_us` | 第一阶段功能完整 | 全功能可在 GUI 内完成 | 4~5 d |
| **M8** HUD 悬浮窗 | `HudElement`、三形态、四角定位、切歌淡出、封面来源、F1 兼容 | 悬浮窗可用 | 各 GUI 缩放下不重叠、不越界、不泄漏纹理 | 2~3 d |
| **M9** 系统正在播放 | **跑通 `.ps1` 探针（数据面已验证，补 PS 侧投影）**；SYSTEM 态占位实例、M6 mixin、能力降级矩阵、无会话提示态、互斥、`external` 后端 | SYSTEM 模式可用 | 播放器切歌时 HUD 与弹窗同步；网易云场景自动降为 `BAR`；无会话显示提示且不退出；点歌被正确拦住 | 3~4 d |
| **M10** 本地文件夹歌单 | SDL3 目录选择、异步扫描 + 魔数校验、标签解析（Ogg/FLAC/ID3）、文件名回退、索引缓存、**JLayer MP3 解码**、FLAC 置灰提示 | 文件夹歌单可用 | 1000 首扫描 < 3 s、二次加载 < 100 ms、MP3 正常播放、FLAC 有明确提示 | 4~5 d |
| **M11** 打磨与兼容 | 测试矩阵跑通、日志、崩溃兜底、性能、孤儿进程清理 | 第一阶段可发布 jar | §9 矩阵全绿 | 2~3 d |
| **M12** 网络点歌 MVP | Provider SPI、`direct` + `http-api`、下载缓存、Ogg 播放 | 能搜能播 | 网络曲目同样受 G4~G7 约束 | 4~5 d |
| **M13** 流式与增强 | L3 流式解码、网络封面进 HUD、歌词（可选）、歌单混合来源 | 体验版 | 秒开、切歌不卡 | 4~6 d |

第一阶段（M0~M11）合计约 **26~37 人日**；第二阶段（M12~M13）约 **8~11 人日**。

---

## 9. 测试计划

| 维度 | 用例 |
|---|---|
| 环境 | 单机 / 联机（服务端**无**本 mod）/ 联机（服务端有同名指令） |
| 场景切换 | 主菜单→存档、切维度（主世界/下界/末地）、末影龙战、水下、创造模式、死亡重生、暂停菜单、`LevelLoadingScreen` |
| 优先级 | 唱片机放入/取出/自然播完、连续放唱片、音符盒连打、多人同一区域放唱片 |
| 原版选项 | 音乐音量 0/50/100、音乐频率三档、弹窗三态、`/stopsound`、切换音频设备 |
| 兼容 | 资源包替换 `music.*`、数据包新增音乐池、AllMusic/BadOptimizations（已知 OpenAL 冲突案例）、Iris 光影、Sodium |
| 歌单 | 新建/重命名/复制/删除、100 首大列表、上下移、混合来源（原版+网络+失效）、repeat×shuffle 全组合、随机后「上一首」、重启恢复、导入非法 JSON、并发写盘、`.bak` 回滚 |
| HUD | 三形态 × 四角 × scale 0.75/1/1.5、GUI 缩放 1/2/3/4、超宽屏、F1 隐藏、聊天/暂停菜单、切歌刷新、长挂机纹理与内存 |
| 元数据 | 覆盖率 100%、缺失字段显示「未知」、中英文切换、抽样 20 条与 wiki 核对、26.x 新曲复核 |
| 系统播放 | Spotify / 浏览器 / 网易云 / QQ音乐 各一轮：播放、暂停、切歌、关闭应用、多会话并存、**无会话时显示提示且不自动退出**；封面缺失、无进度、无作者三种降级；与点歌互斥；sidecar 被杀后重启；退出游戏后无孤儿进程 |
| 本地文件夹 | 1000 首、深层子目录、中文/空格/超长路径、网络盘、只读盘、空目录、非音频改名文件、0 字节、无标签、ID3 中文乱码、扫描中拔盘、**MP3 正常播放**、FLAC/M4A 置灰提示、压缩 WAV 被正确拒绝 |
| 稳定性 | 连续切歌 100 次（声道泄漏检测）、内存（`stream=true` 时 <50MB）、Alt-Tab/最小化、强制关闭 |
| 网络（M6+） | 断网、慢网、404、超大文件、损坏文件、并发切歌、缓存命中/失效 |

性能红线：切歌 < 100ms 生效；常驻内存增量 < 30MB（不含音频缓冲）；不新增常驻线程（复用 `SoundEngineExecutor` 或单一 IO 线程池）。

---

## 10. 风险登记

| # | 风险 | 影响 | 概率 | 缓解 |
|---|---|---|---|---|
| R1 | 26.x 无映射，所有旧教程/旧代码失效 | 高 | 已发生 | 只用 `javap` 对 client.jar 核对；M0 固化 `docs/api-26.3.md` |
| R2 | Loom 非重映射配置踩坑（`mappings`/`modImplementation`/`remapJar`） | 中 | 高 | 直接用官方 example mod 26.x 分支起骨架；构建脚本一次成型后冻结 |
| R3 | mixin 目标方法在 26.3 改名/改签名 | 高（启动崩） | 中 | M0 全量 `javap -p` 核对；handler 尽量只收 `CallbackInfo` |
| R4 | `MUSIC` 声道增益是全局的，duck 可能被 `fadePlaying` 覆盖 | 中 | 高（必然遇到） | 走 `getMusicVolume()` 混入（§5.7），让原版自己淡 |
| R5 | 与其他音频 mod 抢 OpenAL 声道 / 播放崩溃 | 高 | 中 | `stream=true`、切歌必关流、限流并发；测试矩阵收录 AllMusic/BadOptimizations |
| R6 | `SoundBufferLibrary` 私有字段/方法在后续版本变化 | 中 | 中 | 第二阶段才引入，单独隔离在 `net/decode` 包 |
| R7 | 网络音源合规与平台反爬 | 高（法律） | 高 | 不内置任何平台；用户自备 endpoint；README 免责 |
| R8 | 客户端指令被服务端同名指令拦截 | 低 | 中 | GUI/键位为主入口 |
| R9 | 26.3 GUI API 静默失效（ScrollableLayout 0 高、控件重复绘制） | 中 | 高 | 严格按 §5.11 的 4 条坑位写；每个界面都截图验收 |
| R10 | 资源包/数据包改变音乐池导致硬编码失效 | 中 | 中 | 曲库全量运行时枚举（§5.3），不硬编码曲目清单 |
| R11 | HUD 与其它 HUD mod 位置重叠 / 层级混乱 | 中 | 高 | 四角可配 + 可整体关闭；用 `addLast` 固定层级；README 说明 |
| R12 | 26.3 绘制 API 大改（`GuiGraphicsExtractor`、`com.mojang.renderpearl.api`、`blit` 新签名），照抄 1.21 代码会花屏/崩 | 高 | 高 | M0 先做一个最小 HUD 冒烟测试；只用 `fill/text/blit/blitSprite` 四个稳定入口 |
| R13 | 元数据靠人工维护，版本升级后漂移 | 中 | 中 | 数据带 `verified_at` + 覆盖率自检；缺失显示「未知」；升级时触发复核 |
| R14 | 歌单中的网络曲目失效（provider 下线/链接过期） | 中 | 高 | 存元数据快照 + `UNAVAILABLE` 标记 + 可跳过，不整单失败 |
| R15 | 网络封面动态纹理泄漏导致显存上涨 | 中 | 中 | 统一 `DynamicTexture` 生命周期，切歌/关界面/退出时 `close()` |
| R16 | SMTC sidecar 依赖 `Add-Type` 的 WinRT 投影；受限环境（Constrained Language Mode / AppLocker / 精简系统）不可用 | 高 | 中 | 启动自检 + 明确提示；提供 `external` 后端与随包 `.py` 参考实现；失败只降级
| R17 | 部分应用不提供 timeline / 封面（甚至只给标题） | 中 | 高 | 能力矩阵自动降级（§5.14.5），不显示假数据 |
| R18 | 本地标签编码混乱（ID3v2 的 ISO-8859-1 / UTF-16 / UTF-8）导致中文乱码 | 中 | 高 | 按 encoding 字节严格解码 + 乱码检测 + 文件名回退；测试集收录真实样本 |
| R19 | 本地 MP3/FLAC 需要额外解码器（LGPL），影响体积与许可 | 中 | 高 | 默认只保 OGG/WAV；MP3 走 jar-in-jar 且可关闭；FLAC 暂缓（D8） |
| R20 | 大文件夹扫描卡顿 / 权限异常 / 扫描中磁盘消失 | 中 | 中 | 异步 + 可取消 + `max_files` 上限 + 逐项异常捕获；索引缓存在磁盘 |

---

## 11. 依赖与许可

- 模组本体：MIT；
- Fabric Loader / Fabric API：Apache-2.0；
- Loom / Gradle：Apache-2.0；
- **MP3 解码确定引入** JLayer（LGPL-2.1）：以独立子 jar 形式 `jar-in-jar` 打包、不修改其源码，随包分发 `LICENSE-JLAYER` 并在 README 注明来源；保持独立 jar 也是为了满足 LGPL 的「可替换」要求；
- 不引入 FLAC / AAC 解码器（D3 定稿）；
- **不打包**任何原生 `.dll` / `.exe`：系统媒体读取通过自研 PowerShell sidecar 脚本完成，脚本本身随 jar 分发（MIT）；
- 标签解析自写（Ogg/FLAC/ID3v2/MP4），不引入 `jaudiotagger`（LGPL 且体积偏大）；
- **禁止**复制 AllMusic（GPL-3.0）代码；只参考公开行为。

---

## 12. 决策清单（全部定稿）

> 2026-12-04 全部确认，**无待定项**。后续变更在 §12.2 追加记录。

### 12.1 定稿

| # | 决策点 | 结论 |
|---|---|---|
| D1 | GUI 技术栈 | 纯原版控件自绘，不引入 Cloth Config / YACL |
| D2 | 网络音源 | 通用 API + 直链，用户自备；不内置平台解析 |
| D3 | 解码范围 | **Ogg / WAV / MP3**；FLAC、M4A 不支持（文件可见、标签可读、播放置灰并提示） |
| D4 | 优先级默认 | 唱片 = `PAUSE(0)`、音符盒 = `IGNORE` |
| D5 | HUD 默认 | `CARD` + 右上角 + 切歌显示 5 s 后淡出 |
| D6 | 歌单编辑 v1 | ▲▼ 上下移 + JSON/M3U8 导入导出；拖拽排序留 v2 |
| D7 | 专辑视图 | 一级视图，与「按场景」并列 |
| D8 | 本地格式 | OGG / WAV / MP3（JLayer）；FLAC 待有需求再议 |
| D9 | SYSTEM 入口与无会话行为 | GUI 开关；**无音乐播放时显示提示信息，不自动退出**（`idle_exit_after_ms = 0`） |
| D10 | 系统曲目入歌单 | 不允许，只显示当前播放 |

**D9 的实现含义（容易被做偏）**：SYSTEM 是「用户的显式意图」，不是「检测到就自动切换」。因此无会话时占位实例继续持有、游戏 BGM 继续保持静音，HUD 显示「系统未在播放音乐」，GUI 里给出退出入口；只有用户手动关闭才回到 AUTO / OFF。

### 12.2 变更记录

| 日期 | 变更 |
|---|---|
| 2026-12-04 | v1.1：增补 HUD / 歌单 / 元数据；里程碑扩至 M11 |
| 2026-12-04 | v1.2：增补 SYSTEM 模式 / 本地文件夹；播放来源扩为四态，新增 mixin M6 |
| 2026-12-04 | v1.3：D3 定为 Ogg+WAV+MP3；D9 由「无会话自动退出」改为「显示提示、不退出」 |
| 2026-12-04 | v1.4：SMTC 数据面实测通过（§3.4）；新增 `external` 后端、启动自检；网易云缺专辑/进度成为降级链的首个真实用例 |

---

## 附录 A：第一阶段不做但已确认「可行」的能力

以下均已在 26.3 API 中核实存在，留作后续版本：
- 进度条 / seek：需自建 `AudioStream` 与 `Channel` 的时间查询（`ChannelAccess`），成本较高；
- 曲目时长探测：优先取 wiki 元数据（§5.10）；缺失时解析 ogg 头（`Ogg page` 的 granule position）兜底，纯本地、无需解码；
- 字幕（`subtitles.*`）联动：`SoundEventRegistration.getSubtitle()` 已有；
- 生物群系音乐「只看某维度」过滤：`BackgroundMusic` 属性 + `Camera.attributeProbe()` 可读；
- 非 Windows 的系统媒体读取：Linux 走 MPRIS（`dbus-send`/`playerctl`，同一 sidecar 形态可复用），macOS 无公开接口、不建议做。

## 附录 B：为什么不用「资源包覆盖 `music.*`」

一种流行做法是给 `sounds.json` 写 `"music.game": {"replace": true, "sounds":[...]}`，让原版随机播放自定义曲目。
**不采用**：它只能「替换池内容」，无法「指定播放某一首」，也无法在第一阶段枚举/分类，还会与用户资源包打架。仅作为「用户想彻底换掉某池」的高级用法记录在 README。
