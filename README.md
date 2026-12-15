# TuneSwap

[English](README-en.md)

TuneSwap 是一个 Fabric 客户端模组，用来指定 Minecraft 播放哪一首背景音乐。

播放仍然交给原版的 `MusicManager` 与声音引擎，因此音量滑块、淡入淡出、`music` 频率设置以及原版
「正在播放」提示都保持原有行为；模组只决定"下一首放什么"。

* Minecraft Java 版 **26.4**（向下同样兼容 **26.4.1** 热修复版），Fabric Loader，**仅客户端**（服务端不需要安装）
* 不添加方块、物品、配方，也不附带任何音频或封面资源

## 功能

| 模块 | 说明 |
|---|---|
| 曲库 | 运行时枚举全部 `music.*` 声音池（包含资源包与其它模组），按主世界 / 生物群系 / 下界 / 末地 / 水下 / 创造 / 菜单分组 |
| 唱片 | 全部 `jukebox_song` 条目，可当作背景音乐播放 |
| 播放模式 | `AUTO`（原版）、`LOCKED`（由模组决定）、`SYSTEM`（跟随系统媒体会话）、`OFF` |
| 队列 | 游标、循环（关 / 全部 / 单曲）、带种子的随机、启动时恢复 |
| 歌单 | 新建、加载、删除、M3U8 导入导出 |
| 优先级 | 唱片机 / 音符盒可对背景音乐执行 `IGNORE`、`PAUSE`、`DUCK`、`STOP` |
| 悬浮窗 | 三种样式、四个角、缩放与不透明度、切歌淡入淡出、随 F1 隐藏 |
| 本地文件夹 | 扫描目录并播放 OGG / WAV / MP3，读取 ID3 / Vorbis / FLAC 标签，可回退到文件名；FLAC 与 M4A 仅列出、置灰 |
| 系统媒体 | Windows SMTC：标题 / 作者 / 专辑 / 封面 / 进度，平台提供多少就显示多少 |

## 快捷键与命令

| 输入 | 作用 |
|---|---|
| `K` | 打开 TuneSwap 界面 |
| `H` | 在悬浮窗「关」与「常显」之间切换 |

```
/tuneswap                    打开界面
/tuneswap play <曲目|id>     播放指定曲目
/tuneswap next | prev | stop 队列控制
/tuneswap list [分类]        把曲库输出到聊天栏
/tuneswap auto | lock | off  切换播放模式
/tuneswap system [on|off]    跟随系统媒体会话
/tuneswap priority disc|noteblock ignore|pause|duck|stop [0-100]
/tuneswap local [目录]       扫描目录（或打开选择器）
/tuneswap playlist save|load|export|import ...
/tuneswap reload             重建曲库（更换资源包后使用）
/tuneswap status             输出当前状态
```

`/ts` 是别名。

## 界面操作

* 左键单击选中，`Ctrl` 增减选择，`Shift` 连选；
* **双击**播放该行，并把**当前列表整体**设为队列（替换原队列）；在「队列」页签内双击表示从该位置继续播放；
* **右键**打开行菜单：播放、设为下一首、加入歌单；
* 左栏的「模式」按钮是一个三态按钮，点击在 `自动 → 点播 → 系统` 之间循环，按钮文字始终显示当前模式。

## 配置文件

首次启动生成 `config/tuneswap/tuneswap.json`，界面上的每个开关都会写回该文件；结构见
`.workbuddy/PLAN.md` §5.13。

歌单存放在 `config/tuneswap/playlists/<id>.json`（原子写入，带 `.bak` 回滚），队列快照是
`config/tuneswap/queue.json`，本地目录的扫描索引在 `config/tuneswap/local/`。

退出存档或服务器后，模组会把模式切回 `AUTO`，把播放控制交还给原版。

### 系统媒体（Windows）

模组启动一个旁路进程读取 SMTC 会话，双方用 NDJSON 通信：

* 默认后端是 `powershell`，脚本为 `config/tuneswap/bin/smtc-bridge.ps1`；
* `"backend": "python"` 改用 `smtc-bridge.py`（需要 `pip install winrt-Windows.Media.Control`）；
* `"backend": "external"` 可换成任何遵循同一协议的程序。

如果系统策略禁止 `Add-Type`，该功能会自行报告不可用，其余部分不受影响；把
`"system": { "enabled": false }` 设为 `false` 则完全不启动旁路进程。

smtc-bridge.ps1 带版本号，升级模组后会在启动时自动替换旧副本；没有版本号的脚本不会被覆盖。

## 构建

```bash
./gradlew build        # 产物在 build/libs/tuneswap-<模组版本>-mc<游戏版本>.jar（如 tuneswap-0.1.0-mc26.4.jar）
./gradlew runClient    # 启动带此模组的开发客户端
```

每次 `git push` 都会触发 `.github/workflows/build.yml`：构建成功后上传模组 jar 作为 artifact，名称与
jar 文件名一致（`tuneswap-<commit hash>-mc26.4`）。workflow 用 commit 短 hash 通过 `-Pversion` 覆盖
`gradle.properties` 里的模组版本，`fabric.mod.json` 中的版本号也随之是该 hash；workflow 里的 action
也全部固定到 commit hash。

构建固定在 JDK 25（`gradle.properties` 中的 `org.gradle.java.home`，因为 PATH 上的 `java`
是 JDK 8，Gradle 9 无法在其上运行）。Gradle 从华为云镜像获取，Fabric 与 Maven 依赖额外优先
尝试 BMCLAPI 镜像。

| 组件 | 版本 |
|---|---|
| Gradle | 9.8.2 |
| Fabric Loom | 1.19.7 |
| Minecraft | 26.4（26.4.1 通用） |
| Fabric Loader / API | 0.20.1 / 0.169.4+26.4 |
| JLayer | 1.0.1（嵌套 jar） |

`./gradlew configureClientLaunch` 会准备好 `run/` 并预先下载 26.4 的资源文件（约 480 MB）。

## 支持的音频格式

| 格式 | 状态 |
|---|---|
| OGG（Vorbis） | 原生 |
| WAV（PCM，8/16/24/32 bit 与 float） | 原生，播放前统一转换为 16 bit |
| MP3 | JLayer（LGPL-2.1，作为独立嵌套 jar 打包） |
| FLAC / M4A / AAC | 可读取标签与封面，播放置灰并给出提示 |

## 许可

模组本体以 Mozilla Public License 2.0 授权，全文见 `LICENSE`。随附的 JLayer 为 LGPL-2.1（jar 内含
`LICENSE-JLAYER`，嵌套 jar 布局保证其可替换）。

TuneSwap 不附带任何音频与专辑封面。本地播放读取的是用户已有的文件；第二阶段的网络提供方接口
默认为空，自行配置的端点由使用者负责。
