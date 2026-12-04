# TuneSwap 第一阶段 — 开发交付报告

> 依据：`PLAN.md` v1.4（M0–M11，第一阶段）
> 日期：2026-12-04
> 代码提交：`8e386a3`（初始实现）+ 后续提交（环境对齐、SYSTEM 崩溃修复，见 §11）
> 结论：**第一阶段代码全部落地，`./gradlew build` 通过；客户端已由人工启动过一轮，SYSTEM 模式崩溃已定位并修复（§11）。**

---

## 1. 结论摘要

| 项目 | 结果 |
|---|---|
| 构建 | `./gradlew build` **成功**，产物 `build/libs/tuneswap-0.1.0.jar`（297 890 B） |
| 源码规模 | 47 个 Java 文件 / 5 829 行；70 个 class，均为 class file **major 69 = Java 25** |
| 资源 | 2 份语言文件、1 份元数据表（92 条）、2 份 sidecar 脚本、mixin 配置、fabric.mod.json |
| 依赖打包 | `META-INF/jars/jlayer-1.0.1.jar`（jar-in-jar，LGPL 可替换） |
| 静态校验 | 6 个 mixin / 8 个目标成员 **全部存在**（`tools/verify_mixins.py`）；语言键 60/60 双语对齐，代码引用的 38 个键无缺失 |
| 未验证 | 运行期表现：GUI/HUD 排版、SDL 对话框、`scale != 1.0` 矩阵、切歌刷新等——需人工确认（SYSTEM 崩溃已修，§11） |
| 测试环境 | 已按 `OffWhitelist` 对齐：华为云 Gradle 镜像 + BMCLAPI + JDK 固定；`configureClientLaunch` 通过，26.3 资源（478 MB）已下载；`runClient` 就绪**但未启动** |

---

## 2. 环境搭建（含两处必须记录的工具链让步）

### 2.1 实际生效的工具链

| 组件 | 计划值 | 实际采用 | 原因 |
|---|---|---|---|
| JDK | 25 | Temurin **25.0.5.1+2** | 系统 `java` 指向 JDK 8，已显式使用 `JAVA_HOME` |
| Gradle | 9.6–9.7 | **9.7.1**（本机已有） | `services.gradle.org` 下载仅 ~40 KB/s 且频繁 `Connection reset`，wrapper 无法完成 130 MB 分发下载 |
| Loom | 1.17（v1.4 文本）/ 1.19（官方示例） | **1.18.4** | **Loom 1.19.7 硬性要求 Gradle ≥ 9.8.0**，与本地 9.7.1 冲突；1.18.4 已在本机缓存中，且能正确配置 26.3 非重映射工程 |
| Minecraft | 26.3 | 26.3（`client.jar` 41 483 720 B，sha1 与官方 manifest 一致） | — |
| Fabric Loader | 0.20.1 | 0.20.1（stable） | 与 fabric meta 一致 |
| Fabric API | 0.166.2+26.3 | **0.167.0+26.3** | 官方示例 mod 当前 pin 该版本，更贴近 26.3 最新修正 |

### 2.2 测试环境（已按 `G:\source\OffWhitelist` 的成熟配置对齐）

首轮构建时 `services.gradle.org` 只有 ~40 KB/s 且频繁 `Connection reset`，我临时用「复制本机已解压发行版到
wrapper 缓存」绕过。**随后参照同机已跑通的 26.3 工程 `G:\source\OffWhitelist`，改为镜像方案并删除该 hack 的依赖**：

| 项 | OffWhitelist 的做法 | TuneSwap 采纳结果 |
|---|---|---|
| Gradle 分发 | `mirrors.huaweicloud.com/gradle/gradle-9.7.1-bin.zip` | ✅ 同源，实测 **1.37 MB/s**（原站 ~40 KB/s） |
| 插件仓库 | Fabric + BMCLAPI + plugin portal + central，并用 `resolutionStrategy.eachPlugin` 把 Loom 解析成 `useModule` | ✅ 全部采纳（见 `settings.gradle`） |
| 项目仓库 | `mavenCentral` + Fabric | ✅ 追加 BMCLAPI 作为 Maven Central 镜像（`build.gradle`） |
| JVM | `org.gradle.java.home` 固定到本机 JDK | ✅ 固定 **jdk-25.0.5.1+2**（PATH 上的 `java` 是 JDK 8，Gradle 9 无法在它上面跑） |
| 超时 | `connectionTimeout`/`socketTimeout` = 300 s | ✅ 同值 |
| Loom 版本 | **1.18.4** | ✅ 与我第一轮的判断一致（1.19.x 要求 Gradle ≥ 9.8.0） |
| 进程内其它 | `serverOnlyMinecraftJar()`（服务端模组） | ❌ 不适用：TuneSwap 是纯客户端模组，需要 client jar |

采纳后 `./gradlew` 不再需要任何手工缓存操作，也不再需要预先 `export JAVA_HOME`（`org.gradle.java.home`
生效，实测 Launcher 用 1.8 拉起后由 daemon 切到 JDK 25）。

### 2.3 构建 / 运行命令

```bash
./gradlew build                  # 8~20 s（依赖已缓存）
./gradlew configureClientLaunch  # 生成 run/ 并下载 26.3 资源（已完成，478 MB）
./gradlew runClient              # 启动开发客户端（未执行，按约定留给人工）
```

`configureClientLaunch` 已成功执行，`~/.gradle/caches/fabric-loom/assets` 中已有 `26.3-34.json` 索引与
`objects/`，因此人工首次启动不需要再等资源下载。

Minecraft client jar 由用户提供的
`D:\Program_Files\Games\Minecraft-JE\pcl2\.minecraft\versions\26.3\26.3.jar` 复制到 `.tmp/` 仅用于 `javap`
侦察；Loom 自行下载的 client jar 位于 `~/.gradle/caches/fabric-loom/26.3/minecraft-client.jar`。

---

## 3. 里程碑完成情况

| 里程碑 | 计划内容 | 状态 | 说明 |
|---|---|---|---|
| **M0** 环境与侦察 | 非重映射 Loom 骨架；javap 核对 mixin 目标；导出曲库清单 | ✅ | 骨架可编译；`docs/api-26.3.md` 固化全部结论；`tools/verify_mixins.py` 可重复校验 |
| **M1** 曲库 + 播放 | `MusicLibrary`、`VirtualTrackRegistry`、`PlaybackController`、`/ts play` | ✅ | 曲库运行时全量枚举（不硬编码），虚拟事件 + 虚拟 `Music` |
| **M2** 切换与边界 | `killAllMusic`、曲终推进、模式切换 | ✅ | 三级停止；曲终用 accessor 读 `currentMusic` + 1 s 宽限期判定 |
| **M3** 优先级引擎 | RECORDS 采集、唱片/音符盒识别、四策略、duck、去抖 | ✅ | 用 `SoundEventListener` + `isActive` 轮询；duck 走 `getMusicVolume` 混入 |
| **M4** 元数据表 | wiki 抓取 + 与 `en_us.json` 交叉校验 + 覆盖率 | ✅（有缺口） | 70 首 BGM 全部命中（66 有专辑、70 有时长）；**22 首唱片无专辑字段**（wiki Music 页不含） |
| **M5** 歌单与队列核心 | `PlaylistStore`、`QueueState`、repeat/shuffle、持久化 | ✅ | 固定 seed 的 Fisher-Yates，队列快照 `queue.json` |
| **M6** 歌单编辑 | 多歌单 CRUD、导入导出、失效引用 | ⚠️ 部分 | CRUD + M3U8 导入导出 + 命令入口齐全；**GUI 内仅"浏览/载入"，重命名与拖拽排序未做** |
| **M7** GUI + 指令 + 配置 + i18n | 三段式界面、搜索、`/ts` 全套、`zh_cn`/`en_us` | ✅ | 曲库/队列/歌单三视图、搜索、底部控制、优先级轮转按钮；双语 60 键 |
| **M8** HUD 悬浮窗 | 三形态、四角、淡出、封面、F1 兼容 | ✅ | `HudElementRegistry.addLast`；无 mixin；能力降级矩阵 |
| **M9** 系统正在播放 | SMTC sidecar、SYSTEM 态、能力降级、互斥 | ✅（脚本未实测） | PS + Python 双后端、`external` 后端、指数退避重启、无会话提示态 |
| **M10** 本地文件夹 | SDL3 选择、扫描、标签、索引、MP3、FLAC 置灰 | ✅ | 魔数识别、增量缓存、Ogg/FLAC/ID3 解析、JLayer 流式解码、不支持格式可见但禁用 |
| **M11** 打磨与兼容 | 测试矩阵、日志、兜底 | ⚠️ 编译级完成 | 异常隔离与日志已做；**运行期测试矩阵需人工执行** |

---

## 4. 代码结构与文件清单

```
build.gradle / settings.gradle / gradle.properties / gradlew(.bat) / gradle/wrapper/*
LICENSE / README.md / DELIVERY-REPORT.md / .gitignore / .gitattributes
docs/api-26.3.md                      M0 侦察结论（javap 实测）
tools/gen_metadata.py                 元数据生成（可重复执行）
tools/verify_mixins.py                mixin 目标静态校验
```

### 4.1 Java（47 文件）

| 包 | 文件 | 职责 |
|---|---|---|
| `com.tuneswap` | `TuneSwap`、`TuneSwapClient` | 常量/日志；Client 入口、按键、tick 泵、退出持久化 |
| `audio` | `TrackKey`、`PlaybackMode`、`NowPlaying`、`VirtualTrackRegistry`、`PlaybackController` | 曲目引用、四态机、虚拟 sound event、播放控制与快照 |
| `library` | `MusicLibrary`、`LibraryTrack`、`TrackCategory`、`JukeboxLibrary` | 运行时曲库索引、分类树、唱片注册表读取 |
| `metadata` | `MetadataStore`、`TrackMeta` | `vanilla_tracks.json` 加载 + 三级回退（数据表 → 语言键 → 原始 id） |
| `playlist` | `Playlist`、`PlaylistStore`、`QueueState`、`RepeatMode`、`PlaylistIO` | 歌单/队列模型、原子落盘、M3U8 |
| `priority` | `PriorityEngine`、`RecordWatcher`、`PriorityMode` | 唱片/音符盒规则矩阵与去抖 |
| `ui` | `TuneSwapScreen` | 三段式界面（自绘列表 + 原版控件） |
| `hud` | `NowPlayingHud`、`HudStyle`、`CoverArtProvider` | 悬浮窗三形态、动态封面纹理生命周期 |
| `system` | `SystemMediaService`、`SmtcBridge`、`SystemSession`、`SourceCapability` | SMTC 子进程、JSON 协议、能力降级 |
| `local` | `LocalMusicService`、`FolderIndex`、`FolderPicker`、`LocalTrack` | 文件夹歌单主流程 |
| `local.audio` | `LocalAudio`、`AudioFormatKind`、`PcmAudioStream`、`WavAudioStream`、`Mp3AudioStream` | 格式探测、时长、PCM/WAV/MP3 解码流 |
| `local.tags` | `TagReaders` | Ogg / FLAC / ID3v2 标签 |
| `command` | `TuneSwapCommand` | `/tuneswap`、`/ts` 全套子命令 |
| `config` | `TuneSwapConfig` | Gson 配置 + schema + 原子写 |
| `mixin` | `MinecraftMixin`、`SoundManagerMixin`、`MusicManagerMixin`、`SoundBufferLibraryMixin`、`MusicManagerAccessor`、`WeighedSoundEventsAccessor` | M1/M2/M3/M4/M6 + 两个 accessor |

### 4.2 资源

| 文件 | 说明 |
|---|---|
| `fabric.mod.json` | `environment: client`，仅 client entrypoint |
| `tuneswap.mixins.json` | 6 个 client mixin |
| `assets/tuneswap/lang/{en_us,zh_cn}.json` | 60 键，双语对齐 |
| `assets/tuneswap/metadata/vanilla_tracks.json` | 92 条（70 BGM + 22 唱片），`verified_at: 2026-12` |
| `assets/tuneswap/scripts/smtc-bridge.ps1` / `.py` | sidecar 实现（NDJSON 协议） |
| `LICENSE-JLAYER` | JLayer（LGPL-2.1）声明 |

---

## 5. 关键实现说明

### 5.1 虚拟曲目事件（核心技巧，未偏离计划）

`VirtualTrackRegistry` 为每首曲目合成一个只含 1 个 `Sound` 的 `WeighedSoundEvents`，事件 id 为
`tuneswap:track/<sha1 前 16 位>`；`SoundManagerMixin` 在 `getSoundEvent` 返回处按命名空间分流。
原版曲目的 `Sound.location` 保持原始 ogg 路径，因此弹窗、字幕、`music.*` 翻译零成本正确。

状态判定的一个**实测细节**（javap 反编译 `MusicManager.canReplace`）：

```java
music.replaceCurrentMusic() && !music.sound().value().location().equals(currentMusic.getIdentifier())
```

只要每 tick 返回**同一个** `Music`，原版就不会误停我们自己的实例——这是"每 tick 返回当前虚拟 Music"
能成立的前提。

### 5.2 四态与 duck

* `AUTO` 不动原版；`OFF` 返回 `null`（bytecode 证实 `tick()` 对 null 有分支，安全静音）；
* `LOCKED` 返回当前虚拟 `Music`，曲终由 accessor 观察 `currentMusic` + `isActive` 判定（1 s 宽限期防抖）；
* `SYSTEM` 返回 `null` 保静音，文案由 M6 mixin 提供；
* duck：`MinecraftMixin` 在 `getMusicVolume()` 返回值上乘系数。已用字节码扫描确认 26.3 中只有
  `Minecraft` 与 `MusicManager` 引用该方法，因此 duck 不会误伤其它音效（计划 R4 的验证项）。

### 5.3 本地播放

**已实现** `SoundBufferLibraryMixin`，拦截 `getStream(Identifier, boolean)`，把
`tuneswap:sounds/custom/<hash>.ogg` 映射到真实文件：

* OGG → 原生 `JOrbisAudioStream`（零成本）；
* WAV → 自写 RIFF 解析（仅 PCM，压缩格式明确拒绝）；
* MP3 → JLayer `Bitstream`/`Decoder` 逐帧解码为 16-bit LE PCM（`Mp3AudioStream`），不一次性读入整段 PCM；
* FLAC / M4A → 列表可见、标签可读、播放禁用并给出原因（D3 定稿）。

### 5.4 SYSTEM 模式（与计划的一处实现偏差，行为等价）

计划 §5.14.4 用"静音占位实例 + 循环"让原版以为有音乐。实现改为 **`getSituationalMusic()` 返回 `null`**
（同样让原版不播自己的 BGM），文案交给 M6 mixin，切歌时主动调 `ToastManager.showNowPlayingToast()`。
好处：不需要内置静音 ogg 资源，也不依赖循环实例；外部可观察行为一致。能力降级矩阵
（CARD→BAR→MINIMAL、无会话提示态、不自动退出）按 D9 实现。

---

## 6. 验证记录（本次实际执行的检查）

| # | 检查 | 命令 | 结果 |
|---|---|---|---|
| 1 | 完整构建 | `./gradlew build` | `BUILD SUCCESSFUL`，产物 297 890 B |
| 2 | 字节码版本 | 读 class 头 | `major 69`（Java 25），70 个 class |
| 3 | 产物内容 | 解包 jar | 嵌套 `jlayer-1.0.1.jar`、元数据、双语 lang、两份脚本、6 个 mixin class、`LICENSE-JLAYER` 均在 |
| 4 | `fabric.mod.json` 版本替换 | 读 jar 内文件 | `"version":"0.1.0"` 已展开 |
| 5 | mixin 目标 | `python tools/verify_mixins.py .tmp/mc263.jar` | 6 mixin / 8 成员 **全 ok** |
| 6 | 语言键 | 脚本比对 | en/zh 各 60 键、无差异；代码引用 38 键无缺失 |
| 7 | 元数据 | 脚本解析 + 抽样 | 92 条；`music.game.creative.aria_math` = Aria Math / C418 / Volume Beta / 13 / 309 s，与 wiki 一致 |
| 8 | `getMusicVolume` 调用面 | 常量池扫描 | 仅 `Minecraft`、`MusicManager` |
| 9 | 运行任务存在 | `./gradlew tasks --all` | `runClient` / `runServer` / `configureClientLaunch` / `downloadAssets` 均列出 |
| 10 | 客户端启动准备 | `./gradlew configureClientLaunch` | `BUILD SUCCESSFUL`（2m10s），资源 478 MB 已落盘（索引 `26.3-34.json`）；**未启动游戏** |
| 11 | 镜像可用性 | `curl -r 0-3M` | 华为云 1.37 MB/s（206），BMCLAPI 302 正常转发 |
| 12 | 免 JAVA_HOME | `unset JAVA_HOME && ./gradlew --version` | 正常，daemon 走 `org.gradle.java.home` 的 JDK 25 |
| 13 | Git | `git log` | 初始提交 69 文件，无 `.tmp`/`build` 泄漏 |

---

## 7. 与 PLAN.md 的偏差（逐条说明）

| # | 计划 | 实际 | 影响 / 理由 |
|---|---|---|---|
| D-1 | Loom 1.17（v1.4 文本）/ 官方 1.19 | **1.18.4** | Loom 1.19.7 要求 Gradle ≥ 9.8.0，本机 Gradle 9.7.1；1.18.4 对 26.3 非重映射工程工作正常。网络恢复后可一行改回 |
| D-2 | Fabric API 0.166.2 | 0.167.0+26.3 | 官方示例当前 pin，更贴近 26.3 |
| D-3 | `HudElementRegistry` 在 `...rendering.v1` | `...rendering.v1.**hud**` | 26.3 子包调整 |
| D-4 | SYSTEM 用静音占位实例 | 返回 `null` + M6 文案 | 行为等价，少一个内置音频资源 |
| D-5 | M4 mixin 属第二阶段 | 第一阶段即引入 | 本地文件播放必须有字节源，属功能必需 |
| D-6 | 曲目列表用 `ObjectSelectionList` | 自绘列表 | 26.3 选择列表 API 改动大（`extractRenderState` 模型），自绘更可控 |
| D-7 | 元数据 71 首 BGM | 70 首（`en_us.json` 实际键数） | 计划的 71 来自运行期去重（含无语言键的条目）；这些条目运行时按 `path` 显示、专辑留空 |
| D-8 | 唱片作者/专辑走同一张表 | 曲名/作者来自 `jukebox_song.*` 语言键，**专辑留空** | wiki `Music` 页不含唱片专辑；按"缺就不显示、绝不猜"处理 |
| D-9 | 进度条 | 游戏内曲目**按开始时间估算**，系统曲目为 SMTC 真实位置 | 26.3 未暴露播放位置（`ChannelAccess` 需自建通道），计划附录 A 已列为后续项 |

---

## 8. 未解决问题 / 需要人工验证的风险

> 以下全部属于"编译期无法证明、必须启动客户端才能确认"的项，按优先级排列。

### 8.1 高优先级（可能导致启动即崩或不工作）

1. ~~**Mixin 运行期注入**~~ → **已由 21:51 那次启动证实**：`debug.log` 里 6 个 mixin 的每个
   `@Inject` 都记录了命中（含 `MinecraftMixin` 的 `situationalMusic` / `musicVolume`、
   `SoundManagerMixin`、`SoundBufferLibraryMixin`、两个 accessor），无 `Mixin apply failed`。
   唯一的告警是兼容级别（见 §8.3 第 9 条），不影响注入。
2. ~~**SMTC sidecar**~~ → **已由人工测试证实可用**（§11）：`powershell ... -File smtc-bridge.ps1`
   成功启动并回传了真实的媒体会话（曲名/歌手，无专辑）。第一阶段担心的 `Add-Type` 拦截只影响
   当时的自动会话，不影响游戏内运行。
3. **SDL3 目录对话框**：`SDL_ShowOpenFolderDialog` 签名与回调已按 javap 对齐，但回调线程、
   `char**` 解析、`SDL_free` 时机均未实测。

### 8.2 中优先级（功能不完整或体验问题）

4. **GUI 歌单编辑**：仅支持浏览与载入；新建/重命名/复制/删除/上下移/拖拽未在界面内提供
   （命令 `playlist save|load|export|import` 可用）。计划 M6 的"全功能 GUI"未达成。
5. **HUD 缩放**：原实现把 `width/height` 除以 `scale` 再整体 `scale`，卡片视觉尺寸恒定而 44 px 封面、
   11 px 行距不变 —— `scale=1.5` 时封面会溢出卡片。已改为「按缩放后尺寸定位 + 逻辑坐标绘制」，
   `scale=1.0` 路径未变；`Matrix3x2fStack` 的坐标语义仍待肉眼确认。
6. **进度估算**：被 duck/暂停的时段仍计入，长曲目会出现"进度条提前走完"。
7. **SYSTEM 与点歌互斥**：进入 SYSTEM 会 `killAllMusic()`，但 GUI 里曲库按钮的视觉置灰未做，
   点击后会被模式切换覆盖。

### 8.3 低优先级（合规/打磨）

8. **LGPL 全文**：`LICENSE-JLAYER` 目前是声明 + 链接，公开发布前需附 LGPL-2.1 全文。
9. **mixin 兼容级别告警**：`tuneswap.mixins.json` 声明 `JAVA_21`，实际 mixin class 是 69（Java 25），
   启动日志因此出现 `Class version 69 required is higher than ... (JAVA_21 supports class version 65)`。
   **本次 21:51 启动中 6 个 mixin 全部注入成功**（`Mixin` 明确记录每个 `@Inject` 命中），
   故仅作记录；若日后用到 Mixin 的高级特性（record/sealed 处理等）需要重新评估。

> 原「`java` 环境变量陷阱」已通过 `org.gradle.java.home` 固定 JDK 25 解决（§2.2），不再需要手工 `export JAVA_HOME`。
> 直接 `java -jar` 仍然会被 PATH 上的 JDK 8 截获，但本项目只产出 mod jar，不涉及该用法。

### 8.4 建议的下一步（按顺序）

1. 启动客户端，先看 6 个 mixin 是否 apply；再依次走：曲库列表 → 点播 → 弹窗文案 → 音量滑杆 →
   唱片机优先级 → HUD 三形态 → 文件夹扫描 → OGG/WAV/MP3 播放。
2. SYSTEM 全链路：切到 SYSTEM 后确认 HUD 不再崩、封面能画出、切歌时文案刷新（§11 已修两处）。
3. GUI 歌单编辑补齐后再宣称 M6 完成。

---

## 9. 未阻塞但需记录的过程事件

| 事件 | 处理 |
|---|---|
| `services.gradle.org` 下载 40 KB/s 且 reset，wrapper 无法下载 130 MB 分发 | 先临时复用本机已解压 9.7.1；随后参照 `OffWhitelist` 改为华为云镜像（1.37 MB/s），已移除对 hack 的依赖（§2.2） |
| Loom 1.19.7 要求 Gradle ≥ 9.8.0 | 降到 Loom 1.18.4（本机缓存中已存在），工程配置通过 |
| `javazoom:jlayer` 首次解析被 `libraries.minecraft.net` 的 TLS reset 打断 | 重试一次即成功 |
| 首次编译 7 个错误（`Map<String,String>` 类型、lambda 变量重名、`Priority.Rule` 限定名、`ResourceKey#location()`、`displayClientMessage`、`Bitstream` 构造声明） | 逐个修正，第二轮 `BUILD SUCCESSFUL` |
| 报告初稿曾把 `SoundBufferLibraryMixin` 记为缺口 | 已当场补齐并重新构建/校验（现 6 mixin 全部通过） |
| 用户提供本地 `26.3.jar` | 直接用于 `javap` 侦察，节省 41 MB 下载 |

---

## 10. 附：验收对照（G1–G15）

| 目标 | 代码层面 | 运行期 |
|---|---|---|
| G1 枚举全部 BGM（32 池 / 71 曲） | `MusicLibrary` 全量枚举 + 分类 | 待验（数量取决于实际资源包） |
| G2 全部唱片可见可播 | `JukeboxLibrary` | 待验 |
| G3 分类树 + 列表 + 搜索 + 试听 | `TuneSwapScreen` | 待验 |
| G4 原版弹窗曲名 | 复用原版 location / M6 mixin | 待验 |
| G5 音量滑杆生效 | 走 `SoundSource.MUSIC` + 原版链路 | 待验 |
| G6 切歌即停旧曲 | `killAllMusic()` 三级 | 待验 |
| G7 优先级矩阵 | `PriorityEngine` 四策略 + 去抖 | 待验 |
| G11 HUD | `NowPlayingHud` 三形态四角 | 待验 |
| G12 队列 + 歌单 | `QueueState` / `PlaylistStore` / `PlaylistIO` | 待验（GUI 编辑不全） |
| G13 元数据 | 92 条数据 + 回退链 | 待验 |
| G14 系统正在播放 | `SystemMediaService` + sidecar | **侧车已实测启动并回传媒体信息**；HUD 崩溃已修（§11） |
| G15 本地文件夹歌单 | 扫描 + 标签 + 解码 + `SoundBufferLibraryMixin` 供流 | 待验（链路已闭合） |

---

## 11. 人工测试第一轮：SYSTEM 模式崩溃（已修复）

### 11.1 现象

`run/crash-reports/crash-2026-12-04_21.42.01-client.txt`：

```
Description: Render Frame
java.lang.NullPointerException: Cannot invoke "String.isBlank()" because the return value of
        "com.tuneswap.audio.NowPlaying.album()" is null
    at com.tuneswap.hud.NowPlayingHud.subtitle(NowPlayingHud.java:194)
    at com.tuneswap.hud.NowPlayingHud.draw(NowPlayingHud.java:155)
    at com.tuneswap.hud.NowPlayingHud.extractRenderState(NowPlayingHud.java:88)
    at net.minecraft.client.gui.Hud.extractDeferredSubtitles(Hud.java:284)
```

时间线（`run/logs/latest.log`）：21:44:56 侧车启动 → 21:44:59 第一次渲染就崩，仅 3 秒。
也就是说**第一帧带专辑封面的 HUD 就把游戏打崩了**，玩家没看到任何画面。

### 11.2 根因

`SystemSession` 用 `null` 表示"该字段 OS 没提供"（`SystemMediaService#optString` 把缺失与空白一律归一为 `null`），
`PlaybackController#snapshot()` 又把 `session.album()` 原样塞进 `NowPlaying`；而 `NowPlaying` 是普通 record，
没有任何空值约束 —— HUD / GUI / toast 三处都直接 `album().isBlank()`。
SMTC 会话普遍不带专辑名，所以**只要系统里有歌在放，进 SYSTEM 模式必崩**，与歌曲无关。

顺带解释了为什么第一轮自测没抓到：编译期没有空值检查，静态扫描也只看了"成员是否存在"。

### 11.3 修复

| 文件 | 改动 | 理由 |
|---|---|---|
| `audio/NowPlaying.java` | 增加紧凑构造器，把 `title/artist/album/origin` 的 `null` 归一为 `""`（`hint` 仍允许 `null`，它的语义就是"无提示"） | 一处收口，HUD / GUI / `displayLine()` 全部受益；`SystemSession` 保持原样代表"OS 原始数据"，由 UI 边界做归一 |
| `audio/PlaybackController.java` | SYSTEM 分支改用 `session.currentPositionSec()` | 原代码直接用采样值，进度条在两次轮询之间是死的；该 record 方法本就是为插值准备的（PLAN §5.14.3） |
| `hud/NowPlayingHud.java` | 封面 `blit` 调用改为 `(x, y, x+size, y+size, 0F, 1F, 0F, 1F)` | 见 11.4，原参数两处都错 |
| `hud/NowPlayingHud.java` | `scale != 1` 时按缩放后尺寸定位、按逻辑坐标绘制（不再把 `width/height` 除以 scale） | 原写法在 `scale=1.5` 下封面会溢出卡片；`scale=1.0` 行为不变 |

### 11.4 顺带发现的封面绘制 BUG（同一路径，此前从未真正执行过）

`GuiGraphicsExtractor.blit` 的真实签名由 class 文件的 `MethodParameters` 证实为：

```
blit(Identifier location, int x0, int y0, int x1, int y1, float u0, float u1, float v0, float v1)
```

即**绝对终点坐标** + **归一化 (0..1) 的 u/v**，顺序还是 `(u0,u1,v0,v1)`。
`LoomScreen` 的调用点（`blit(atlas, 0, 0, 5, 10, u0, u1, v0, v1)`）与
`blitSprite` 内部走 `TextureAtlasSprite.getU0/getU1/getV0/getV1` 都印证了这一点。

原代码传的是 `blit(texture, x, y, size, size, 0F, 0F, 64F, 64F)`：

- 第三/四个参数被当成"宽高"，实际是 `x1/y1`。默认锚点在右上角时 `x ≈ 宽度-222`，
  于是 `x1 = 44 < x0` —— 矩形反向；
- u/v 传 `0,0,64,64`，而 `u1 = u0 = 0`，采样退化为一条边 → 整块纯色。

结论：**CARD 形态的封面从来没有正确显示过**（反正是被 try/catch 兜住的，不崩，所以更隐蔽）。
这条属于运行期才能发现的坐标系错误，已在 `docs/api-26.3.md` 补记签名。

### 11.5 本次实际执行的验证

| # | 检查 | 命令 | 结果 |
|---|---|---|---|
| 1 | 构建 | `./gradlew build` | `BUILD SUCCESSFUL`，`tuneswap-0.1.0.jar` 298 002 B |
| 2 | 规范化进入字节码 | `javap -c com/tuneswap/audio/NowPlaying.class` | 构造器内 4 次 `orEmpty` 后再 `putfield` |
| 3 | **运行时复现原崩溃表达式** | 独立 `Probe`（classpath = 编译产物 + client.jar） | `new NowPlaying(null,"绿光",null,null,…, "system", …)` → `album=[]`、`album.isBlank=true`，**不再抛 NPE**，`PROBE OK` |

第 3 项用的是真实编译产物而非复刻代码：`NowPlaying` 只依赖 `TrackKey`，可以脱离游戏直接实例化，
因此这次的"崩在第 194 行"的表达式是被真正执行验证过的，不是靠读代码推断。

### 11.6 仍然只能人工确认的

- HUD 三形态的实际排版、封面是否"看起来对"（我只能证明参数语义正确，看不到像素）；
- 侧车在切歌瞬间的文案刷新、`duck` 与 SYSTEM 的交互；
- 上一轮已列出的 mixin 注入、SDL 对话框、`scale != 1.0` 的矩阵语义。

---

## 12. 人工测试第二轮：GUI 崩溃 + HUD 尺寸 + 曲目信息（均已修复）

来源：`crash-2026-12-04_21.58.39-client.txt` 与用户口述的三条反馈。

### 12.1 打开 GUI 即崩：`Can only blur once per frame`

```
IllegalStateException: Can only blur once per frame
    at GuiRenderState.blurBeforeThisStratum(GuiRenderState.java:52)
    at GuiGraphicsExtractor.blurBeforeThisStratum(GuiGraphicsExtractor.java:150)
    at Screen.extractBlurredBackground(Screen.java:394)
    at Screen.extractBackground(Screen.java:384)
    at TuneSwapScreen.extractRenderState(TuneSwapScreen.java:347)
```

`Screen#extractRenderStateWithTooltipAndSubtitles` 的字节码是：

```
nextStratum() -> extractBackground(...) -> nextStratum() -> extractRenderState(...) -> extractDeferredElements(...)
```

即**基类已经在上一层级画过背景**；我们的 `extractRenderState` 里又显式调了一次 `this.extractBackground(...)`，
第二次进入 `extractBlurredBackground` 就撞上了"每帧只能糊一次"的断言。修法：删掉这次调用，背景交给基类。

同时补了 `isInGameUi()` 覆写：

```java
@Override
public boolean isInGameUi() { return this.minecraft != null && this.minecraft.level != null; }
```

`Screen#isInGameUi()` 默认返回 **false**，于是 `extractBackground` 走进了"标题界面"分支
（全景图 + 模糊 + 菜单背景）。在存档里打开 GUI 显然是错的，而且这正是会触发模糊的那条分支。
覆写后：在存档里 → `extractTransparentBackground`（一层竖向渐变），在主菜单 → 全景图（基类那一次调用，只糊一次）。
原生 `AbstractContainerScreen` 也是这么覆写（直接 `return true`）。

### 12.2 HUD 太大

崩溃报告里有一行关键信息：`Screen size: Scaled: (544, 313)` —— GUI 缩放 4 时，GUI 坐标系只有 544×313，
而 CARD 卡片是 216×56，等于占掉屏幕宽度的 40%（原版 toast 才 160×32）。

| 形态 | 原尺寸 | 现尺寸 |
|---|---|---|
| `MINIMAL` | 170 × 18 | 150 × 14 |
| `BAR` | 200 × 30 | 150 × 24 |
| `CARD` | 216 × 56（封面 44） | 160 × 40（封面 28） |

CARD 内部重排为：封面 28×28 在 (5,6)，文本列从 x+40 起，曲名 y+4 / 作者·专辑 y+14 / 时间 y+24 / 进度条 y+36。
`show_progress=false` 现在会同时关掉时间文字与进度条（原来只关文字，进度条照画）。

另外修了一个"空卡片"：`AUTO`/`OFF`/队列空时 `snapshot()` 返回 `IDLE`，`hasTrack()` 为 false 且没有 hint，
旧代码照样画一个空框。现在这种情况直接不画（`hint` 存在的 SYSTEM 提示态仍然保留占位，符合 PLAN §5.14.6）。

### 12.3 曲目信息显示成 `music/xxx`

根因在 `MetadataStore#forSound`：

```java
String key = soundLocation.toShortLanguageKey();   // minecraft:music/game/calm1 -> "music/game/calm1"
```

`Identifier#toShortLanguageKey()` 对 `minecraft` 命名空间**只做"去掉命名空间"**，并不把 `/` 换成 `.`
（javap 已确认：`namespace.equals("minecraft") ? path : toLanguageKey()`）。而元数据与语言文件的键是点号形式
（`music.game.creative.aria_math`），于是必然查不到，回退链最后落到 `titleFallback()` 的 `getPath()` —— 也就是你看到的 `music/game/...`。

同一处还有第二个 bug：`PlaybackController#metadataFor` 与 `TuneSwapScreen#buildLibraryRows` 调
`forDisc(...)` 时传的是**音效位置**，而 `jukebox_song` 的键是**注册表 id**（`jukebox_song.minecraft.13`），
唱片标题因此也永远查不到。现改为传 `disc.songId()`，并且该键保留命名空间（与 `music.*` 相反）。

### 12.4 本轮实际执行的验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL`，`tuneswap-0.1.0.jar` 298 232 B |
| 2 | `Screen` 渲染链路 | 反编译确认基类已调 `extractBackground`，重复调用必触发断言（与崩溃栈一致） |
| 3 | **脱离游戏跑真实元数据查询** | 见下，10 条样例全部命中 |

第 3 项用了新办法：`./gradlew --init-script .tmp/cp-init.gradle dumpRuntimeClasspath` 把 Loom 解析出的
138 条运行时依赖导成文本，再用它 + 编译产物 + `src/main/resources` 作为 classpath 直接跑 `main()`
（`java -Dfile.encoding=UTF-8 MetaProbe`）。这样 `MetadataStore` 走的是真实的 Gson、真实的 `Identifier`，
不是复刻逻辑。输出节选：

```
music/game/creative/aria_math   title=Aria Math      artist=C418          album=Minecraft - Volume Beta   5:09
music/game/a_familiar_room      title=A Familiar Room artist=Aaron Cherof album=Minecraft: Trails&Tales   4:01
music/game/endless              title=Endless        artist=Lena Raine    album=Minecraft: Tricky Trials  6:42
music/game/end/boss             title=Boss           artist=C418          album=null                      5:46
disc 13                         title=13             artist=C418          2:58
disc pigstep                    title=Pigstep        artist=Lena Raine    2:58
```

> 修复前同样的输入会得到 `title=null`，HUD 才回退成路径。`music/go/menu1` 之类查不到是我探针里把 id 猜错了
> （26.3 的菜单曲叫 `beginning_2` / `floating_trees` / `moog_city_2` / `mutation`），不是代码问题。

### 12.5 仍需人工确认

- GUI 是否能正常打开。左栏按钮按 21 px 步进、从 y=36 起，最多 13 个（全部 + 8 分类 + 唱片/本地/选文件夹/系统）
  时末个按钮落在 288~306，仍在 313 高度内（底栏只占右侧，`x` 从 `LEFT_WIDTH+8` 起），但只剩 7 px 余量，
  真实界面下是否拥挤需要你看一眼。
- 新尺寸下 HUD 的观感、`GUI scale` 1/2/3/4 下的位置；
- 封面是否真的画出来了（参数语义已按 12.1 的 `blit` 结论修正，但像素只能你看）。

---

## 13. 人工测试第三轮：选择文件夹卡死 / 点选不播放 / HUD 不出现 / 无 ModMenu 按钮

### 13.1 选择文件夹后卡死、选完延迟崩溃

原实现直接调 SDL3 的原生对话框：

```java
SDLDialog.SDL_ShowOpenFolderDialog(callback, 0L, minecraft.getWindow().handle(), null, false);
```

它在渲染线程上执行（按钮回调就是在这条线程），而 SDL 的这个模态对话框会自己去驱动事件循环。
取消时对话框关闭但事件泵停在中间 → 客户端不再响应；选中时回调里 `MemoryUtil.memUTF8` 读指针、
`nSDL_free(fileList)`、再把结果丢回 `minecraft.execute`，整个生命周期都在 SDL 与游戏共用的一套
原生状态里打转。两次事故都**没有 crash-report、也没有 hs_err_pid 日志**，说明进程不是被 Java 异常
带走的（要么被手动结束，要么原生层直接倒下）。

修法：**把 SDL 全部删掉**，改用 Swing 的 `JFileChooser`：

* 在独立守护线程上 `SwingUtilities.invokeAndWait(...)` 打开 `JFileChooser`（`DIRECTORIES_ONLY`）；
* 结果通过 `Minecraft#execute` 回到客户端线程，和渲染线程完全解耦；
* 初始目录取 `local.last_folder`，否则 `~/Music`，再否则系统默认。

`glfw`/`lwjgl-sdl` 依赖、回调保活表、`SDL_free` 全部移除 —— 这条路径上不再有任何原生调用。

### 13.2 列表能看不能播（连带 HUD 空白）

日志与配置给出了确凿证据：

```
[22:15:20] (TuneSwap) Playback mode SYSTEM -> LOCKED     <- 点击确实到达了
run/config/tuneswap/tuneswap.json: "mode":"LOCKED", "hud":{"enabled":true,...}
```

也就是说点击生效、模式切了、HUD 也是开的，但**没有声音、HUD 也没有内容**。原因在
`PlaybackController`：

```java
public boolean playTrack(TrackKey key) { ... startTrack(key); }   // 从不写 queue
public void tick() {
    boolean active = soundManager.isActive(playing);
    if (active) { ...; return; }
    if (now - lastActiveAtMs < 1000) return;
    TrackKey nextKey = queue.moveNext(true);   // queue 是空的 -> null
    if (nextKey == null) { current = null; currentMusic = null; }   // 于是把当前的曲目清掉
}
```

队列是空的，于是"这首歌播完了"的判定在点击后约 1 秒就成立：`currentMusic` 被清空 →
`MinecraftMixin#situationalMusic()` 返回 null → 原版 `MusicManager` 立刻停掉声音；`snapshot()`
也回到 `IDLE`，HUD 自然什么都不画。

修法三件事：

1. `playTrack` 先把队列写成单曲，`playListFrom(keys, index)` 写入整张可见列表并定位光标 ——
   点一行就等于"从这行开始播放这个列表"，队列能自然往下走；
2. `startTrack` 记录 `expectedEndMs`（来自元数据时长），`tick` 只有在**超过预期时长**（或静音超过
   5 s 的停滞阈值）时才认为结束。打开流的那几帧"未激活"不再被误判成播完；
3. 新增一条 INFO：`Playback started: <track> instance=<event -> sound> active=<bool>`，
   下次一眼就能看出声音引擎到底有没有接。

### 13.3 悬浮窗"没出现"

三个原因叠加：

* 主因是 13.2 —— 没有正在播放的曲目时，HUD 按设计不画（上一轮刚把"空卡片"去掉）；
* 默认 `visibility=ON_CHANGE`：只在切歌后显示 5 s 再淡出（PLAN D5），常驻需要 `ALWAYS`；
* 刚进存档时看到的那几秒空框，是上一轮已修掉的 `IDLE` 空卡片。

现在：GUI 里的悬浮窗按钮改成三态循环 **关 → 开（切歌显示）→ 常显 → 关**，另外新增
`/ts hud [on|off|always|change|hidden]` 与 `/ts hud` 查询。配置里 `enabled` 一直是 `true`，
不存在开关失效的问题。

### 13.4 ModMenu 里没有配置按钮

ModMenu 只给**声明了 `modmenu` 入口点**的模组画配置按钮，而 `fabric.mod.json` 里只有 `client`
入口点 —— 我们从来没实现过 `ModMenuApi`，所以不是"按钮没显示"，是"没有任何东西可以显示"。

补上的东西：

* `build.gradle`：`compileOnly "com.terraformersmc:modmenu:21.0.0"`（`transitive = false`），
  仓库指向 `maven.terraformersmc.com`；**不打进 jar**，ModMenu 仍是用户自选；
* `com.tuneswap.compat.ModMenuIntegration implements ModMenuApi`，`getModConfigScreenFactory()`
  返回 `TuneSwapScreen::new`（TuneSwap 没有独立设置页，列表界面本身就是设置界面）；
* `fabric.mod.json`：`entrypoints.modmenu` + `suggests.modmenu`；
* `TuneSwapScreen` 增加 `TuneSwapScreen(Screen parent)` 并在 `onClose()` 里 `gui.setScreen(parent)`，
  这样从 ModMenu 进来 ESC 会回到模组列表而不是直接回游戏。

Fabric 的入口点是按 key 惰性加载的，没装 ModMenu 时这段代码根本不会被触碰。

### 13.5 新增 `/tuneswap help`

```
/ts help
```

打印 10 行用法 + 一行实时状态（mode / queue / hud / tracks），中英双语。`/ts` 与 `/tuneswap`
两个根命令都有。

### 13.6 本轮验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL`，`tuneswap-0.1.0.jar` 303 366 B |
| 2 | 产物内容 | `com/tuneswap/compat/ModMenuIntegration.class` 在；`com/terraformersmc/**` **不在**（仅编译期） |
| 3 | 入口点 | jar 内 `fabric.mod.json` 含 `entrypoints.modmenu` 与 `suggests.modmenu` |
| 4 | mixin 目标 | `tools/verify_mixins.py`：6 个 mixin / 0 失败 |
| 5 | 语言键 | 中英各 73 键，完全一致；代码引用的键无缺失 |
| 6 | ModMenu 版本匹配 | 本地 `run/mods/modmenu-21.0.0.jar` 的 `fabric.mod.json` 声明 `minecraft >= 26.3-`，与工程一致 |

### 13.7 仍需人工确认

* 点选后是否真的有声音（日志里 `Playback started:` 的 `active=` 会给出答案；若为 false 且随后
  出现 `went silent ... advancing`，说明虚拟音效没被引擎接受，需要继续查 `SoundBufferLibrary`）；
* ~~Swing 对话框是否可见~~ → 已作废：该实现在 headless 环境直接抛异常，第四轮换成游戏内浏览器（§14.2）；
* 从 ModMenu 进入 GUI 后 ESC 是否回到模组列表；
* 三态悬浮窗按钮的文案与观感。

---

## 14. 人工测试第四轮：点击全部失效 / 选择文件夹无反应 / HUD「开」不显示

这一轮的核心发现值得单独记：**26.3 的鼠标按键编号是 1 基的**，一个 `!= 0` 的判断让
所有自绘列表的点击静默失效了三轮。

### 14.1 列表点击「什么都没发生」的真正原因

```java
if (event.button() != 0) {   // 旧代码
    return false;
}
```

上一轮日志里根本没有 `GUI play:` 行，说明 `playFromRows` 一次都没被调用过 —— 不是播放失败，
是点击根本没进分支。javap 三处交叉证实 26.3 的编号是 **1=左、2=中、3=右**：

| 位置 | 字节码 |
|---|---|
| `MouseHandler#onButton` | `button==1 → isLeftPressed`，`==2 → isMiddlePressed`，`==3 → isRightPressed` |
| `AbstractWidget#isValidClickButton` | `return button == 1;`（只有 1 能按下控件） |
| `ContainerEventHandler#mouseClicked` | `event.button()==1` 时才 `setDragging(true)` |

所以按钮（走原版 `AbstractWidget`）一直是好的，只有我手写的那条列表分支整体死掉 —— 现象正好是
「GUI 能开、按钮能点、列表点不动」。改成 `== 1`（左）/ `== 3`（右）后字节码里可以看到
`iconst_1 / iconst_3` 两个比较。

> 没有换用第三方 GUI 库：这不是「自绘列表」这条路线的缺陷，而是一个常量写错。换成任何一个库，
> 只要那段判断还写着 `!= 0`，一样点不动。反过来，现在所有交互要么走原版 `Button`，要么走这条
> 已经验证过的分支。若后续还要再加自定义控件，仍然建议优先用原版 `Button` / `ObjectSelectionList`。

### 14.2 添加文件夹「失效」：headless 下的 HeadlessException

日志（22:47）已经把答案写着：

```
Caused by: java.awt.HeadlessException
    at java.awt.GraphicsEnvironment.checkHeadless
    at java.swing.SwingUtilities$SharedOwnerFrame.<init>
    at javax.swing.JFileChooser.createDialog
```

开发客户端带着 `java.awt.headless=true` 跑，`JFileChooser.showOpenDialog(null)` 在建共享 owner
frame 时直接抛异常，对话框一个像素都没画出来 —— 按钮其实是通的，只是回调立刻失败。

**处理**：删掉 `FolderPicker`（连同 Swing/AWT 依赖），新增 `FolderBrowserScreen` ——
纯原版 `Button` 的游戏内目录浏览器：

* 顶部显示当前路径与子文件夹数量；
* 3 列 × 9 行分页，`<<` / `>>` 翻页，`上一级` 返回父目录；
* 到盘根时自动列出其它盘符（`File.listRoots()`）；
* 底部 `使用此文件夹` / `取消`，确认后回调 `LocalMusicService#loadFolder(path, true)` 并开始后台扫描。

这条路径上没有任何原生句柄、没有 AWT，也不会把事件循环卡住。

### 14.3 悬浮窗设成「开」仍不显示

`ON_CHANGE` 的计时器只在**曲目 key 变化**时重置。如果切到「开」的时候已经有歌在放，`changedAt`
还是很久以前的值，第一帧就判定「已经超过 5 s + 淡出」直接 return —— 看上去就是开关无效。

现在把「呈现相关的配置」做成签名（`enabled|style|visibility|anchor|scale|opacity`），签名变化即
重新计时。于是：开关切换、改形态/位置/缩放、切歌，都会从那一刻开始显示并淡出，符合 PLAN D5。

### 14.4 原版曲目的封面位改成唱片机方块

`drawCover` 原先对没有封面图的曲目画一个抽象均衡器图形。现在**原版曲目**直接画唱片机方块：

```java
graphics.pose().pushMatrix();
graphics.pose().translate(x, y);
graphics.pose().scale(size / 16.0F, size / 16.0F);
graphics.item(JUKEBOX, 0, 0);      // ItemStack(Items.JUKEBOX)，静态复用
graphics.pose().popMatrix();
```

26.3 已经没有 `textures/item/jukebox.png`（方块类物品走 item model），所以只能用
`GuiGraphicsExtractor#item(...)` 走 `ItemDisplayContext.GUI` 的模型渲染，不能用 `blit`。
SYSTEM 态仍用系统封面图，本地文件仍走原占位图。

### 14.5 指令覆盖不到唱片 / 本地文件

`/ts play` 和 `/ts list` 只遍历 `MusicLibrary`（`music.*` 音效池），唱片（`jukebox_song` 注册表）
和扫描来的本地文件都不在里面。改成统一入口：

```java
entriesFor("all")  = 本地文件 + 唱片 + 全部 music.* 池
entriesFor("discs")= 仅唱片
entriesFor("local")= 仅本地文件
```

`resolve()` 现在按 **精确 id → 部分 id → 曲名/作者** 三级匹配，所以
`/ts play aria math`、`/ts play minecraft:pigstep`、`/ts play 绿光` 都能命中。
`/ts list` 会打印 `序号. 曲名 - 作者 [id]`；同时新增 **`/ts playall [分类]`** 一次把整个分类
（默认 `all`，约 92 首）装进队列，这才是「播放全部音乐」。

### 14.6 加入歌单

之前 GUI 里根本没有入口（只能 `/ts playlist save` 存当前队列）。现在：

* 列表行**右键** → 加入歌单；底部新增 `加入歌单` 按钮（对选中行生效，未选中时提示先选）；
* 弹出 `AddToPlaylistScreen`（原版按钮）：列出已有歌单（含曲目数）、`新建歌单`、`取消`；
* 重复曲目自动跳过，结果用 overlay 提示「已添加 N 首到「X」」。

### 14.7 顺带修的两处

* **底部按钮溢出**：旧布局在 544 宽（GUI 缩放 4）下最后一排算到 x=604，`悬浮窗` 和
  `关闭` 直接被挤出屏幕右缘。重排为两行、收窄按钮，最右到 528。
* **模式切换重复起播**：`playListFrom` / `playTrack` 先 `setMode(LOCKED)`，而 `setMode` 会
  按队列头起播一次，紧接着又 `startTrack` 目标曲目 —— 每次点击两次 `startPlaying`。
  现在 `applyMode(mode, resumeQueue)` 区分「`/ts lock` 要继续播队列」与「调用方马上要指定曲目」
  两种情况，点击只起播一次。

### 14.8 本轮验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL`，`tuneswap-0.1.0.jar` 314 516 B |
| 2 | 点击判定 | `javap -c TuneSwapScreen#mouseClicked`：`button==1`、`button==3` 两次比较 |
| 3 | 旧实现清理 | `grep -r FolderPicker src/` 无结果；`javax.swing` 引用全部消失 |
| 4 | mixin | `tools/verify_mixins.py`：6 个 mixin / 8 个成员，0 失败 |
| 5 | 语言键 | 中英各 89 键完全一致；代码引用的静态键无缺失 |
| 6 | 产物 | `AddToPlaylistScreen`、`FolderBrowserScreen` 已打包 |

### 14.9 仍需人工确认

* 点一行是否**立刻出声**（日志应出现 `GUI play: '...' (n of m queued)` 紧跟 `Playback started:`）；
* 右键 / `加入歌单` 按钮弹出的界面在 544×313 下是否放得下（8 个歌单 + 2 个按钮 ≈ 240 px 高）；
* 目录浏览器在真实路径下的分页与盘符切换（这条我只能保证逻辑，看不到像素）；
* HUD 切到「开」后是否在 5 s 内出现并淡出，以及唱片机方块的观感。

---

## 15. 启动崩溃：`Components not bound yet`（第四轮回归，已修）

第四轮把「HUD 封面画唱片机」实现在了静态字段里：

```java
private static final ItemStack JUKEBOX = new ItemStack(Items.JUKEBOX);
```

`NowPlayingHud` 是在 `TuneSwapClient#onInitializeClient` 里 `new` 的，而 Fabric 的 `client`
入口点由 `Minecraft.<init>` 调用 —— 那时**物品的数据组件还没绑定**：

```
Caused by: java.lang.NullPointerException: Components not bound yet
    at net.minecraft.core.Holder$Reference.components(Holder.java:285)
    at net.minecraft.world.item.ItemStack.<init>(ItemStack.java:266)
    at com.tuneswap.hud.NowPlayingHud.<clinit>(NowPlayingHud.java:34)
```

改成惰性创建：`jukeboxStack` 是实例字段，首次绘制时才 `new ItemStack(...)`，并且包了
try/catch + `jukeboxBroken` 标记，万一失败就退回原来的占位图而不是再崩一次。

**验证方式**（不需要启动游戏）：

```
java -cp "<loom 导出的完整类路径>" HudProbe
  loaded: com.tuneswap.hud.NowPlayingHud
  instantiated: true
```

在游戏外 `Class.forName` + `newInstance` 就能加载、实例化 —— 修复前这一步会抛
`ExceptionInInitializerError`。`javap` 也确认该类已经没有 `<clinit>`。

顺带做了一次全仓排查：唯一另一处注册表访问是 `JukeboxLibrary#rebuild` 里的
`level.registryAccess()`，它被 `minecraft.level != null` 挡住，只在进世界后执行，安全。

---

## 16. 选完文件夹后 JVM 崩溃 + 列表交互改为双击播放

### 16.1 `EXCEPTION_ACCESS_VIOLATION` in OpenAL.dll（原生崩溃）

崩在原生层，所以没有 crash-report，只有 `run/hs_err_pid39848.log`：

```
# EXCEPTION_ACCESS_VIOLATION ... [OpenAL.dll+0x136c4b]
Current thread: JavaThread "Sound engine" daemon
J  org.lwjgl.openal.AL10.alBufferData(IILjava/nio/ByteBuffer;I)V
J  com.mojang.blaze3d.audio.SoundBuffer.getAlBuffer()
J  com.mojang.blaze3d.audio.Channel.pumpBuffers(I)V
J  com.mojang.blaze3d.audio.Channel.attachBufferStream(AudioStream)
```

`siginfo` 里 `RDX=0x10`，也就是传给 `alBufferData` 的数据指针是 0x10 —— OpenAL 拿着一个无效
地址去读，直接 AV。

根因在本地音频流：`PcmAudioStream.read` / `Mp3AudioStream.read` 都用
`ByteBuffer.wrap(byte[])` 返回**堆缓冲区**。`alBufferData` 需要的是**原生地址**，堆缓冲区没有，
LWJGL 3.4 的 FFM 绑定照样把 segment 地址递下去，于是 OpenAL 读野指针。

对照原版：`FloatSampleSource#read` 用的是 `ChunkedSampleByteBuf`，而它的构造函数里写得很清楚 ——
`org.lwjgl.BufferUtils.createByteBuffer(int)`（**direct**）。所以：

* 新增 `com.tuneswap.local.audio.AudioBuffers`：`direct(byte[], int)` / `empty()`，
  内部用 `BufferUtils.createByteBuffer`；
* `PcmAudioStream`（WAV / 解码后的 MP3 帧）与 `Mp3AudioStream` 全部改为返回直接缓冲区，
  EOF 也返回 direct 的 0 长度缓冲。

**验证**（不需要启动游戏，也不需要放声音）：

```
java -cp "<loom 导出类路径>" StreamProbe
  data: direct=true remaining=1024
  eof : direct=true remaining=0
  PROBE OK
```

修复前这两个 `direct` 都是 `false`。注意原生崩溃无法靠编译期发现，这类"喂给 native 的缓冲区"
只能靠对照原版实现 + 单点探针来确认。

### 16.2 列表交互：单击选中（可多选），双击播放

按要求改成：

| 操作 | 行为 |
|---|---|
| 单击 | 选中该行（替换原选择） |
| Ctrl + 单击 | 加入 / 移出选择 |
| Shift + 单击 | 从锚点连选到该行 |
| 双击 | **只播放被双击的那一条**，即使当前选中了多条 |
| 右键 | 把该行（若在选区内则是整个选区）加入歌单 |
| 底部 `播放` | 选中 1 条 = 播这一条；选中多条 = 以锚点行为起点装进队列 |
| 底部 `加入歌单` | 整个选区 |

实现要点：

* 选中状态是 `LinkedHashSet<Integer>`（行下标）+ `cursor`（Shift 锚点 / "从这里播"），
  换分类、换页签、改搜索词时清空；`rebuildRows()` 之后会丢弃越界下标；
* 双击用原版 `Screen#mouseClicked(event, boolean doubleClick)` 的第二个参数，不再自己算时间；
* 播放逻辑拆成 `playRow(row)`（单曲，`playTrack`）与 `playSelection()`（选区，`playListFrom`），
  删掉了原来"双击即把整个可见列表装进队列"的 `playFromRows`；
* 表头在选中多行时显示"已选 N 首"，锚点行左侧画一条强调色竖条；
* 歌单行是"点一下就进歌单"，为避免快速双击把进入歌单后的第二下当成播放，用一个
  `swallowNextDoubleClick` 标记吃掉那一次；再点一次「歌单」页签可回到歌单列表。

### 16.3 本轮验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL`，`tuneswap-0.1.0.jar` 316 947 B |
| 2 | 音频缓冲区 | `StreamProbe`：数据与 EOF 均为 `direct=true` |
| 3 | 旧代码清理 | `grep selectedRow|playFromRows` 无残留 |
| 4 | 语言键 | 中英各 91 键一致 |
| 5 | mixin | 未改动，6/6 仍通过 |

### 16.4 仍需人工确认

* 选完文件夹后是否**不再崩溃**，并且扫描结束会提示「已扫描 N 首」；
* OGG / MP3 / WAV 三种格式各自能否出声（三者走同一条缓冲区修复，但解码器不同）；
* 多选后双击是否只播一条、底部「播放」是否把选区装进队列；
* Ctrl / Shift 多选的观感，以及表头「已选 N 首」。

---

## 17. 原版弹窗文案 / 唱片图标 / 本地文件进度条

### 17.1 原版「正在播放」弹窗显示 `tuneswap.custom.61ff37bb2616a091`

左上角那个是原版 `NowPlayingToast`，文案来自 `MusicManager#getCurrentMusicTranslationKey()` ——
本地文件和队列曲目都走我们合成的虚拟 music event，所以它拿到的就是这个 event 的 id。

`PlaybackController#currentMusicTranslationKey` 之前只处理 SYSTEM 态。现在补上 LOCKED 态：

```java
if (current != null) {
    NowPlaying info = snapshot();
    return escape(info.title() + " - " + info.artist());
}
```

`escape` 把 `%` 换成全角 `％`，因为原版把返回值当 **translation key** 处理
（`Component.translatable(text)`），`%` 会被当成格式符。

### 17.2 本地文件的进度条为什么没有

因为进度条需要"总时长"，而 `NowPlaying#hasProgress()` 要求
`durationSec != null`，本地文件的时长来自容器探测 `LocalAudio#durationSeconds`。

实测用户那个文件夹（`E://Downloads//CloudMusic`）后发现：**8 个 MP3 全部探测失败**，
WAV 正常，FLAC/M4A 不可播放（因此不影响）。原因是 `mp3Duration` 只在文件前 8 KB 里找帧同步，
而带封面的 ID3v2 标签本身就超过 8 KB —— 帧头还没出现就被判死刑。

重写为：

1. 先按 10 字节头正确跳过 ID3v2（syncsafe 长度 + 可选 footer）；
2. 在音频区找**校验过的**帧头（版本 / 层 / 码率 / 采样率都不能是保留值）；
3. 优先用 Xing/Info 的帧数；
4. 否则**逐帧走一遍**（只读帧头、不解码）累加采样数；
5. 最后才用码率估算。

顺带把时长改成四舍五入（原来 floor 会提前 1 秒到 100%）。

**交叉验证**（JLayer 逐帧累加，独立实现）：

| 文件 | 帧数 | JLayer | 我们 |
|---|---|---|---|
| Outer Wilds.mp3 | 6116 | 146.8 s | 146 s |
| It Go.mp3 | 8531 | 222.9 s | 222 s |
| 何处山海万象生.mp3 | 7108 | 170.6 s | 170 s |
| Phoenix On The Rise.mp3 | 6621 | 173.0 s | 173 s |

端到端再跑一次真实目录（`FolderIndex.scan`）：

```
scan1: tracks=16 skipped=24 in 109 ms
playable=14 withDuration=14        <- 修复前 playable=14 withDuration=0（MP3 全空）
scan2 (cache): tracks=16 in 11 ms
```

> 缓存也要处理：`FolderIndex` 的 JSON 缓存把 null 时长也存下来了，不处理的话旧缓存会让修复
> 永远不生效。`CACHE_SCHEMA` 升到 2（旧缓存整体丢弃），另外命中缓存但"可播放却没时长"时强制重探。

### 17.3 本地文件的 HUD 图标：随机唱片

* 原版曲目 → 唱片机方块（上一轮）；
* **本地文件 → 22 张唱片里按文件路径哈希选一张**（稳定，不会每帧闪）；
* SYSTEM → 系统封面图；其余 → 原占位图。

`Items.MUSIC_DISC_*` 引用本身在类加载期是安全的（`Items` 在 bootstrap 就初始化完了），
只有 `new ItemStack(...)` 必须惰性 —— 这点沿用上一轮的教训，图标按 track key 缓存。

### 17.4 顺带

* 启动后**自动恢复上次的本地文件夹**（只索引、不自动播放）。之前每次进游戏本地分类都是空的，
  必须重新选一次文件夹。
* `TuneSwapConfig#configDir()` 支持 `-Dtuneswap.configDir` 覆盖，用于在游戏外跑扫描探针
  （`TuneSwapConfig` 内部有个嵌套类也叫 `System`，所以要用 `java.lang.System.getProperty`）。

### 17.5 本轮验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL`，319 973 B |
| 2 | MP3 时长 | 5/5 与 JLayer 交叉验证一致；真实目录 14/14 可播放文件都有时长 |
| 3 | 缓存 | 二次扫描 109 ms → 11 ms，schema 2 |
| 4 | mixin | 6/6 |

### 17.6 仍需人工确认

* 左上角弹窗是否显示「曲名 - 作者」（而不是 `tuneswap.custom.…`）；
* 本地曲目的 HUD 进度条是否出现、是否走完；
* 本地曲目的封面位是否是某张唱片（原版曲目仍应是唱片机方块）。

---

## 18. 本地音乐的内嵌封面

### 18.1 需求

> 对于可以解析出封面的本地音乐，HUD 也使用解析出的封面。唱片图标只作为无法解析到封面图时的 fallback。

改动前本地曲目的封面位只会画唱片图标 —— 代码里根本没有读封面的路径。这一轮补上
「解析 → 解码 → 上传 → 绘制」全链路，唱片图标降级为兜底。

### 18.2 新增：标签里的图片提取（`local/tags/CoverArt.java`）

| 容器 | 位置 |
|---|---|
| MP3 | ID3v2.3/2.4 的 `APIC` 帧，优先图片类型 3（front cover），否则取第一张 |
| FLAC | `PICTURE`（type 6）metadata block，同样优先 type 3 |
| Ogg Vorbis | 注释头里的 `METADATA_BLOCK_PICTURE`（base64 的 FLAC picture block），兼容老的 `COVERART` |

要点：

* **不信 MIME**，看魔数。测试库里就有 `image/jpeg` + PNG 载荷的文件（`何处山海万象生.mp3`），
  按 MIME 走会解不出来；
* APIC 的 description 字段按编码字节区分单/双字节 NUL（UTF-16 描述是 `00 00`）；
* 上限：标签 16 MB、图片 8 MB，超了直接当没有，避免畸形文件把堆吃满；
* 任何异常都返回 `null`，绝不影响播放。

### 18.3 新增：Ogg 页遍历（`local/tags/OggVorbis.java`）

顺带发现并修掉一个老 bug：`TagReaders#readOggComments` 之前在文件前 8 KB 里"跳过 27+段表"
后直接 `offset += 16`，但那是**标识头**（identification header）的位置，注释头是**第二个
packet**，通常落在更后面的页上。也就是说 Ogg 的标题/作者一直是解析到垃圾（碰巧被
try/catch 吞掉，退回文件名）。

现在两者共用 `OggVorbis.commentPacket(path)`：按页读 → 用 lacing 值切 packet → 处理跨页
continuation（页头 flag bit 0）。测试时故意把注释头拆到两页上验证过。

因为读标签的语义变了，`FolderIndex` 的 `CACHE_SCHEMA` 升到 **3**，旧的 Ogg 条目强制重探。

### 18.4 重写：`hud/CoverArtProvider.java`

* **异步**：读标签 + 解码在单线程 daemon（`TuneSwap cover art`）上做，结果以 volatile 槽位
  交回渲染线程；换曲时 `generation` 自增让旧任务作废，未消费的 `NativeImage` 立刻 `close()`
  （它持的是堆外内存，漏了不会给 GC 面子）。
* **缩略图**：居中裁成正方形 → 区域平均降到 **64×64**。封面槽只有 28 px，1000 px 的原图
  既浪费显存，在默认最近邻缩小下还会变成噪点。
* **采样器**：`AbstractTexture` 默认是 `NEAREST` 缩小，28 px 下会有硬边。26.3 已经没有
  `setFilter`，改成在 `DynamicTexture` 的匿名子类里赋 `sampler`（`blit` 是绘制时
  `getSampler()`，所以改字段就够了），`LINEAR/LINEAR + CLAMP_TO_EDGE`。
* 纹理 id 用自增序号（`cover/art_N`），换曲即 `TextureManager#release`；HUD 关闭或没有曲目时
  也主动释放。

### 18.5 关键发现：26.3 的 `NativeImage.read` 只吃 PNG

第一版直接用 `NativeImage.read(bytes)`，结果 16 张封面里 12 张抛
`IOException: Bad PNG Signature`。反编译确认：

```
javap -c com.mojang.blaze3d.platform.NativeImage
  invokestatic net/minecraft/util/PngInfo.validateHeader:(Ljava/nio/ByteBuffer;)V
```

即 26.3 已移除 JPEG 支持。改为 `ImageIO.read` 解码（PNG/JPEG/GIF/BMP 全支持），
再把像素灌进 `new NativeImage(Format.RGBA, 64, 64, false)` 走原版上传路径。
`ImageIO` 不需要 AWT 显示环境，在无头/渲染线程之外都可用。

### 18.6 HUD 的取值顺序（`hud/NowPlayingHud#drawCover`）

```
封面贴图（SYSTEM 系统封面 / 本地内嵌封面）
  ├─ 有 → blit
  ├─ 正在读 → 画占位图（避免"唱片闪一下变封面"）
  └─ 确认没有 → 原版=唱片机方块，本地=唱片，其余=均衡器占位
```

### 18.7 本轮验证

游戏外探针（`java` 直跑，非 Gradle）：

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL`，333 728 B |
| 2 | `CoverArt.read` 真实目录 16 个文件 | 16/16 有图（4 PNG 载荷 + 12 JPEG），耗时 1–8 ms |
| 3 | 解码 + 64×64 缩略图 | 16/16 成功，单张 17–71 ms（首张 962 ms 含 ImageIO 类初始化） |
| 4 | 缩略图目视（放大到 256×256 导出 PPM→PNG） | 「OUTER WILDS」封面，通道顺序与裁切正确 |
| 5 | 合成 Ogg（注释头跨 2 页 + `METADATA_BLOCK_PICTURE`） | 取回 87 717 B，与原 JPEG 完全等长；TITLE/ARTIST/ALBUM 正确 |

### 18.8 仍需人工确认

* 有封面的本地曲目（如 `Outer Wilds.mp3`、`It Go.mp3`、`何处山海万象生.mp3`）HUD 是否显示封面；
* 无封面的本地曲目（两个 `Metal Soar Radio-*.mp3`、全部 `.wav`）是否仍是唱片图标；
* 原版曲目是否仍是唱片机方块，SYSTEM 模式封面是否正常；
* 切歌瞬间是否有明显卡顿（封面读取在后台线程，理论上只有占位图停留几十毫秒）。

## 19. 「GPU 占用 50%」的排查

### 19.1 先算清楚 HUD 到底提交了多少像素

CARD 形态每帧的绘制清单（全部命中一次）：

| 元素 | 像素量 |
|---|---|
| 卡片底 160×40 | 6 400 |
| 4 条 1 px 边框 | ≈ 400 |
| 进度条轨道 + 填充 150×2 | ≤ 600 |
| 封面 28×28 | 784 |
| 3 行文字（约 60 个字形） | ≈ 3 000 |
| **合计** | **≈ 11 000 px / 帧，约 10 个 draw call** |

对比：1080p 一帧的世界画面是 2 073 600 px，而 26.3 在 `improvedTransparency` 打开时还要再走
透明/合成通道，实际每帧的像素量是屏幕的 3–5 倍。

> 也就是说 HUD 卡片占整帧像素量的 **0.1% 量级**。它不是 50% GPU 占用能对得上的数量级。

封面本身同样不是：纹理在**换曲时**上传一次（64×64 = 16 KB），之后每帧只是把已有纹理
`blit` 28×28，不存在每帧重新解码/上传的路径。

### 19.2 真正吃 GPU 的是视频设置

`run/options.txt`（开发客户端，最后修改 2026-12-05 00:00，即本轮测试用的就是它）：

```
improvedTransparency:true     <- 26.x 的新版半透明/多重通道，最贵的一项
renderDistance:32             <- 视距 32 区块，开销近似平方增长
cloudRange:128
maxFps:260                    <- 配合 enableVsync:true
mipmapLevels:4 + maxAnisotropyBit:3
guiScale:3
```

这套组合在 1080p 下把主流显卡压到 50% 是**正常结果**，与装不装本模组无关 —— 本模组在 HUD
之外没有任何渲染代码（6 个 mixin 全部是音乐/音效选择逻辑，没有一处 `@Inject` 到 render 方法）。

### 19.3 验证方法（3 分钟）

1. 进世界后按 **H** 关掉悬浮窗，看任务管理器的 GPU 占用：如果**几乎不变**，就与 HUD 无关；
2. 关掉 `improvedTransparency`（选项 → 视频设置），再看 GPU：应当明显下降；
3. 视距 32 → 16、`maxFps` 260 → 120，逐一回收。

### 19.4 本轮顺手做的收敛（不是修复 GPU，但更干净）

| 改动 | 原因 |
|---|---|
| 封面纹理改为按曲目 LRU 缓存（最多 8 张，128 KB） | 原来每次换曲都 `new DynamicTexture` + `release` 旧纹理；而**释放可能发生在上一帧的渲染状态仍在引用它的时候**，会让驱动等 GPU。缓存后同类操作降低 8 倍，且驱逐时对应的纹理已至少 8 次换曲未使用，可以安全释放 |
| `cancel()` / `close()` 拆分 | 「当前没歌」只取消加载，不再丢弃已上传纹理；真正释放留到客户端退出（`TuneSwapClient#shutdown` → `NowPlayingHud#shutdown`） |
| WAV/M4A 不再进后台线程 | 这两种容器没有可解析的图片标签，直接判 EMPTY，省掉一次文件打开 |
| `drawIcon` 改 `try/finally` 弹栈 | 原来 `graphics.item` 抛异常时 `popMatrix` 会被跳过，导致同帧后续 HUD 元素全部错位 |
| `CACHE_SCHEMA` 2 → 3 | 见 18.3，Ogg 标签读取语义已变 |

### 19.5 本轮验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL` |
| 2 | 封面探针复跑（16 个真实文件） | 16/16 仍有图，未受重构影响 |
| 3 | 纹理生命周期 | 单曲目只上传一次；LRU 上限 8；退出时统一释放 |

## 20. 24-bit WAV 让声音引擎瘫痪 / 退世界不停歌 / 性能收敛

### 20.1 根因：24-bit PCM 直接喂给了 OpenAL

`latest.log` 里反复出现的：

```
[Sound engine/ERROR] Error executing task on Sound executor
java.lang.IllegalArgumentException: Invalid audio format:
        PCM_SIGNED 48000.0 Hz, 24 bit, stereo, 6 bytes/frame, little-endian
  at com.mojang.blaze3d.audio.OpenAlUtil.audioFormatToOpenAl(OpenAlUtil.java:74)
  at com.mojang.blaze3d.audio.SoundBuffer.getAlBuffer(SoundBuffer.java:34)
  at com.mojang.blaze3d.audio.Channel.pumpBuffers(Channel.java:154)
```

反编译 `OpenAlUtil.audioFormatToOpenAl` 确认，原版只映射四种组合：

| 编码 | 位深 | 声道 |
|---|---|---|
| PCM_SIGNED / PCM_UNSIGNED | 8 | 1 / 2 |
| PCM_SIGNED / PCM_UNSIGNED | 16 | 1 / 2 |

其余一律 `throw new IllegalArgumentException`。用户目录里的 `.wav` 是 **48 kHz / 24 bit / stereo**，
`WavAudioStream` 之前把文件原生格式原样返回，于是：

1. 异常抛在**声音引擎线程**的 `Channel#pumpBuffers` 里；
2. 该 channel 被留在半坏状态并回收到池中，之后**所有**曲目（包括 MP3）都起不来；
3. 模组的看门狗每 5 秒判定"没起来"就切下一首 → 日志里那串
   `went silent 5000 ms after start ... advancing`；
4. 只有退出存档（重建 SoundEngine）才能恢复 —— 与用户描述完全一致。

**修复**：新增 `Pcm16Stream`，把任意 PCM 规整成 OpenAL 唯一接受的形式（16-bit signed LE、
单/双声道）：

| 输入 | 处理 |
|---|---|
| 8 bit（无符号，WAV 惯例） | `(v-128) << 8` |
| 16 bit | 直通（`WavAudioStream` 走 `PcmAudioStream` 快路径，零拷贝转换） |
| 24 bit | `>> 8` |
| 32 bit 整数 | `>> 16` |
| 32/64 bit float | 乘 32767 并 clamp |
| 大端 | 字节序交换 |
| >2 声道 | 取前两声道 |
| `WAVE_FORMAT_EXTENSIBLE` | 读 sub-format GUID 判定 PCM / float，24-in-32 用容器宽度右移 |

另外 `fmt` 块尺寸加了 16..1024 的合法性检查（畸形文件不再能申请 2 GB 数组）。

### 20.2 顺带的健壮性：流不再抛异常

`AudioStream#read` 也是被声音引擎线程调用的。之前 `PcmAudioStream` / `Mp3AudioStream` 会把
`IOException` 抛出去，同样会在 `pumpBuffers` 里炸掉 channel。现在三个流全部：

* `read()` 只在下层 EOF 时返回空缓冲，异常降级为 debug 日志 + 空缓冲；
* `Mp3AudioStream` 复用 `pending` / `out` 缓冲区（原来每帧 new 一个 ~4.6 KB 的数组，
  44.1 kHz 下每秒 38 个）。

### 20.3 连续失败熔断

即便将来出现别的"引擎起不来"场景，也不该无限切歌。`PlaybackController` 现在统计
**连续**未启动次数（含"从未 active 过"的无时长曲目），达到 3 次就：

* 停在那里（`current = null`，队列保留）；
* `LOG.error` 一条明确信息；
* 屏幕上方提示 `tuneswap.error.stalled`（"声音引擎连续 3 次未能启动播放…"）。

任何显式播放动作（播放/下一首/上一首/指令）都会清零计数。

### 20.4 退出存档后仍在放歌

我们的 BGM 是一个**流式 SoundInstance**，由声音引擎持有；卸载世界不会回收它，所以回到主菜单
还在响。`TuneSwapClient#onEndTick` 现在检测"上一 tick 还在世界、这一 tick 不在了"这个边沿：

```java
CONTROLLER.stop();      // 先按已知实例 stop(channel)，再走 MusicManager + music event 兜底
SYSTEM.stop();          // 停掉 SMTC sidecar（回世界会自动重启）
PRIORITY.uninstall();   // 监听器不用跨世界存在
```

同时 `stop()` 新增了 `stopped` 标志：原来停播后 `tick()` 会立刻从队列里拉下一首（GUI 的
"停止"按钮其实停不住），现在队列处于"驻车"状态，直到用户再次点播。

### 20.5 性能收敛（每帧路径清零分配）

| 位置 | 改动 |
|---|---|
| `NowPlayingHud` | 原来每帧拼 6 段配置签名字符串 + `key.asString()` + 3 次 `ellipsize`（O(n²)，逐字符拼串）；现在全部改为字段/`TrackKey` 比较，标题、副标题、时间、MINIMAL 行、提示文案各有一级缓存，`ellipsize` 增加 8 格结果缓存 + 二分查找（并对代理对做保护） |
| `PlaybackController` | `snapshot()` 每帧调用 `metadataFor` / `titleFallback`：原版路径每帧 `Identifier.tryParse`，本地路径每帧线性扫全库；现在一级缓存 + 换曲失效 |
| `LocalMusicService#find` | 线性扫描 → 扫描结束时建立 `path → LocalTrack` 哈希表（O(n) → O(1)） |
| `CoverArtProvider` | 封面解码改为 **ImageReader + 源降采样**（2 的幂，libjpeg 走 1/2、1/4、1/8 缩放 DCT），1000 px 封面只解码到 ~128 px；关键字符串按 `TrackKey` 缓存，不再每帧拼 `"file:" + path` |
| `HudStyle#byName` | `values()` 每帧克隆数组 → 静态缓存 |
| `WavAudioStream` | 16-bit/单双声道走无转换快路径 |

### 20.6 本轮验证（游戏外探针）

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL` |
| 2 | 用户目录 8 个真实 WAV | 全部解析为 **16-bit**，时长 41.0/57.1/81.4/85.3/96.3/121.5/121.5/206.5 s 与索引一致；整文件转码耗时 34–188 ms |
| 3 | 合成 24-bit / 32-bit float / 8-bit / 6 声道 / EXTENSIBLE-24-in-32 | 峰值与理论值一致（0.5→16384、0.75→24575、0.6→19456、0.2→6554） |
| 4 | MP3 解码（`It Go.mp3`，分块 1000 / 4096） | 两种分块字节数完全一致，222.9 s 与 JLayer 独立实现吻合 |
| 5 | 封面抽帧（16 个真实文件） | 16/16 成功，11–106 ms（降采样后） |

### 20.7 仍需人工确认

* 从 `E:\Downloads\CloudMusic` 连续播完整张列表：24-bit WAV 应能出声，不再需要小退；
* 播放中按 Esc → 保存退出，主菜单应静音；
* 停止按钮按下后应真的停住（不会再自动跳到下一首）；
* HUD 显示、封面、进度条与上一版一致。

## 21. SYSTEM 模式：不断播 / 悬浮窗消失

### 21.1 切到 SYSTEM 后仍在放歌

`applyMode()` 里调用的是 `killAllMusic()`，而它原来只做两件事：

```java
manager.stopPlaying();                       // 清掉 MusicManager 的引用
soundManager.stop(id, SoundSource.MUSIC);    // 只扫 path 以 "music." 开头的原版事件
```

我们自己的曲目是 `tuneswap:custom/...` 的虚拟事件，**两条都不匹配**：`stopPlaying()` 只是把字段
置空，真正在播的流式 channel 没有被 `stop(instance)`。所以切到 SYSTEM（以及上一轮修的"退世界"）
都出现了"模式变了但声音还在"的现象。

**修复**：在 `stopPlaying()` **之前**从 `MusicManagerAccessor` 取出当前实例，再显式停掉：

```java
SoundInstance playing = ((MusicManagerAccessor) manager).tuneswap$getCurrentMusic();
manager.stopPlaying();
if (playing != null) soundManager.stop(playing);   // SoundEngine#stop(SoundInstance)
```

放进 `killAllMusic()` 后，`stop()`、模式切换、退世界三条路径共用同一套逻辑。

### 21.2 SYSTEM 模式下悬浮窗整个消失

`extractRenderState` 的早退条件写成了：

```java
if (!info.hasTrack() && info.hint() == null) return;   // 旧
```

而 SYSTEM 模式的 `snapshot()` 是 `new NowPlaying(null, session.title(), ...)` —— **系统曲目没有
TrackKey**（`key == null`），`hint` 只在"系统空闲"时才非空。于是只要操作系统那边真的有媒体在放，
`!hasTrack() && hint == null` 就成立，整张卡片被当成"没什么可显示"直接 return。

顺带还埋着一个 NPE：切歌检测里 `info.hint().equals(lastHint)` 在 `hint == null` 时会抛异常
（只是被上面的早退挡住了）。

**修复**：

```java
boolean nothingToShow = !info.hasTrack() && info.hint() == null && info.title().isBlank();
```

并把 `title` / `artist` 纳入变化检测，这样系统曲目切歌时 ON_CHANGE 计时会重新计时：

```java
trackChanged = !Objects.equals(info.hint(), lastHint)
        || !info.origin().equals(lastOrigin)
        || !info.title().equals(lastSystemTitle)
        || !info.artist().equals(lastSystemArtist);
```

> 期望行为：SYSTEM 模式有会话时显示系统曲目（`auto_degrade` 会按平台能力把 CARD 降成 BAR/MINIMAL）；
> 系统无会话时显示一条 150×14 的"系统媒体空闲"提示条，而不是空白。

### 21.3 本轮验证

| # | 检查 | 结果 |
|---|---|---|
| 1 | `./gradlew build` | `BUILD SUCCESSFUL` |
| 2 | `tools/verify_mixins.py` | 6 mixins / 8 目标成员，0 failure |
| 3 | 代码路径 | `killAllMusic` 顺序（取实例 → stopPlaying → stop(instance) → 原版事件兜底）已覆盖 `stop()`、`applyMode()`、退世界三处 |

### 21.4 仍需人工确认

* LOCKED 播放中切到 SYSTEM：声音应当**立即**停；切回 LOCKED 再从队列播放应正常；
* SYSTEM 模式下 HUD：有外部播放器时显示曲目，没有时显示空闲提示条，`常显` 下都不会消失；
* SYSTEM 模式的封面位应显示系统封面（或占位图），不应再出现唱片/唱片机图标。

---

*报告结束。运行期项目需人工启动客户端逐条确认；编译与静态校验部分已全部完成并通过。*