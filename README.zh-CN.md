# CodecBench — Android 编解码性能基准测试 APP

[English](README.md) | **简体中文**

打包 ID（applicationId）：`io.github.smanx.codecbench`（代码 namespace/源码包名仍为 `com.n1.codecbench`）　|　minSdk 21 (Android 5.0)　|　targetSdk 35　|　Kotlin + Jetpack Compose

在真机上直接调用 `MediaCodec`，自动生成多分辨率测试视频，对 **H.264 / H.265 / VP9 / AV1** 的
**编码、解码、端到端（编码+解码）**、**硬件实现 / 软件实现**做基准测试，输出**平均每帧延迟、P50/P90/P99、吞吐 fps、首帧延迟、CPU 占用**等指标，并自动生成结论与可分享报告。

> 模拟器通常没有真实硬件编解码器，请安装到真机测试（`./gradlew installDebug` 或 Android Studio 运行）。

## 功能

0. **中英文切换**：首次启动按系统语言自动选择——检测到中文相关环境（语言 `zh*`、文字 Hans/Hant、地区 CN/TW/HK/MO）显示中文，否则英文；配置页右上角可手动切换（中文 / English）并持久化，之后启动保持手动选择。
1. **测试项勾选**（配置页）
   - 测试模式：编码 / 解码 / 端到端（可多选）
   - 编码格式：H.264、H.265、VP9、AV1
   - 分辨率：480p(848×480)、720p(1280×720)、1080p(1920×1080)、1440p(2560×1440)、4K(3840×2160)
   - 方向：横屏 / 竖屏（竖屏自动交换宽高）
   - 帧率：24 / 30 / 60 / 120 fps
   - 实现：硬件 / 软件
   - 高级参数：单轮时长、重复轮数、预热时长、降温间隔、I 帧间隔、固定码率（留空自动）、解码输出方式（Surface / ByteBuffer）
   - 实时显示：用例总数、支持/跳过数量（含不支持原因）、待生成片源数、预计耗时
2. **测试视频自动生成**：按 (格式, 分辨率, 方向, 帧率) 用最佳可用编码器（优先硬件）将 GLES 动态测试图编码为 MP4 并缓存；在「视频」页可查看/删除/清空。
3. **基准测试执行**（前台服务 + WakeLock + 保持亮屏，切后台/息屏不中断）
   - 每个用例：预热 →「不限速吞吐阶段」+「按目标帧率节拍延迟阶段」各重复 N 轮 → 统计汇总
   - 解码默认输出到 Surface（SurfaceTexture 消费 + `OnFrameRenderedListener` 真实渲染时间；回调缺失自动回退到输出释放时间）
   - 实时记录进程 CPU%、热状态、电池温度；不支持或失败的组合自动跳过/记录原因，不中断整轮
   - 支持取消（循环内及时响应）、日志实时滚动
4. **报告与导出**
   - 自动结论：最快方案、硬/软对比、编码格式对比、帧率达标情况、分辨率扩展性、横竖屏对比、稳定性/温度告警、选型建议
   - 导出 **Markdown / HTML / CSV / JSON**，支持单个导出分享或「导出全部并分享」
   - 历史报告中自动保存，可在「历史」页回看/打开/删除

## 指标定义

| 指标 | 说明 |
|---|---|
| 平均延迟 (avgMs) | **节拍阶段**每帧「提交→编码输出 / 解码渲染」延迟的算术平均（核心指标） |
| P50/P90/P99/最大/标准差 | 每帧延迟的分位数、最大值、标准差（抖动） |
| 吞吐 (throughputFps) | **不限速阶段** 输出帧数 / (最后输出时刻 - 首次提交时刻)，反映最大处理能力 |
| 首帧延迟 (firstFrameMs) | 编码/解码器初始化开始 → 第一帧输出/渲染 |
| 初始化 (initMs) | 创建编解码器、configure、start、创建 Surface/渲染器耗时 |
| 实时达标 | 吞吐 ≥ 目标帧率 |
| CPU% | 用例期间进程 CPU 时间 / 墙钟时间（多核可超过 100%） |
| 丢帧 | 预期帧数 - 实际输出帧数 |

端到端延迟为「合成帧提交编码器 → 解码渲染完成」的全链路延迟。

## 工程结构

```
app/src/main/java/com/n1/codecbench/
├── MainActivity.kt                 导航：配置 / 运行 / 报告 / 历史 / 视频
├── domain/                         数据模型、矩阵生成、统计、结论生成
│   ├── Models.kt  Stats.kt  TestMatrixBuilder.kt  ConclusionGenerator.kt
├── codec/                          MediaCodec 基准引擎
│   ├── CodecCatalog.kt             枚举编解码器并区分硬/软、能力摘要
│   ├── CapabilityValidator.kt      用例支持性校验（分辨率/帧率/编码器 Surface 输入等）+ 自动码率
│   ├── EglRenderer.kt              EncoderRenderer(输入 Surface 渲染动态测试图) / DecodeSink(SurfaceTexture 消费)
│   ├── EncoderEngine.kt            编码：吞吐 + 节拍延迟 (+ MediaMuxer 落盘)
│   ├── DecoderEngine.kt            解码：吞吐 + 节拍延迟 (Surface / ByteBuffer)
│   ├── EndToEndEngine.kt           端到端：编码输出直送解码器
│   └── VideoGenerator.kt           测试片源生成与缓存
├── engine/BenchmarkController.kt   测试编排：生成片源 → 逐用例执行 → 汇总 → 保存报告
├── service/BenchmarkService.kt     前台服务(保活+WakeLock)
├── data/                           JSON 文件存储：片源索引、报告、导出(md/html/csv/json)
├── ui/                             Compose 页面与 ViewModel
└── util/                           设备信息、热状态、CPU、分享
```

## 构建与安装

- **直接安装现成 APK**：`dist/CodecBench-debug.apk`（已在本环境实际编译通过；debug 签名，可直接 `adb install -r dist/CodecBench-debug.apk` 或拷贝到手机安装）。
- 要求：JDK 17、Android SDK（platform 35、build-tools 35.0.0）。

```bash
# 方式一：Android Studio 直接打开本目录同步运行
# 方式二：命令行（确保 local.properties 的 sdk.dir 或 ANDROID_HOME 指向 Android SDK）
chmod +x gradlew          # 拷贝后如丢失可执行位
sh gradlew assembleDebug  # 生成 app/build/outputs/apk/debug/app-debug.apk
sh gradlew installDebug   # 安装到已连接设备
sh gradlew testDebugUnitTest  # 运行纯逻辑单元测试（矩阵/统计/结论/报告导出）
```

> 说明：
> - 本目录位于 Android 的 `/storage/emulated/0`（noexec 挂载），在该环境下不能直接 `./gradlew`，请用 `sh gradlew` 或复制到电脑/其他可执行目录构建。
> - `settings.gradle.kts` 与 `gradle-wrapper.properties` 优先使用阿里云/Tencent 镜像（本环境访问官方源较慢）；如在其他网络环境可改回 `google()`/`mavenCentral()` 与 `services.gradle.org`。
> - 本环境验证记录：`assembleDebug` 成功、`testDebugUnitTest` 5 项全部通过、`lintDebug` 0 errors / 0 warnings。

## CI / 发布（GitHub Actions）

工作流：`.github/workflows/release.yml`

- **Tag 推送 → 正式 Release**：推送任意 tag（建议 `v1.3.0` 形式）后自动运行单元测试 + `assembleRelease`，创建对应 GitHub Release 并附带 `CodecBench-<tag>.apk`，同时上传为 Actions artifact。
- **手动触发 → Pre-release**：在 Actions 页面选择 “Build and Release APK” → Run workflow，可填写 tag（留空自动生成 `pre-YYYYMMDD-HHMMSS`），构建并发布为 **Pre-release**。
- **签名**：
  - 未配置 secrets 时，CI 使用临时生成的 keystore 签名，APK 可直接安装测试（不适合上架或长期升级）。
  - 正式发布可在仓库 Secrets 配置：`KEYSTORE_BASE64`（keystore 文件 base64）、`KEYSTORE_PASSWORD`、`KEY_ALIAS`、`KEY_PASSWORD`，构建时会自动改用正式签名。
- 本地构建 release 包：`sh gradlew assembleRelease`，产物位于 `app/build/outputs/apk/release/app-release.apk`（未设置 `KEYSTORE_FILE` 时回退 debug 签名）。

## 验证情况

- 已通过：Gradle 编译打包（生成 `dist/CodecBench-debug.apk`，`minSdk=21` 已用 apkanalyzer 校验）、5 个单元测试（用例矩阵与竖屏宽高交换、统计分位数/标准差、自动结论 + Markdown/CSV/HTML/JSON 渲染与 JSON 回读、中文语言环境检测、英文结论与英文导出）、Android Lint（0 errors / 0 warnings，含 API 21 兼容性 NewApi 检查）。
- 已在模拟器（Android 15 / x86_64 / 单核）实测通过：H.264 软编生成片源成功（60 帧 / 2s / 1.8MB），H.264 软编平均 130.47ms/帧（28.4fps）、硬解 88.17ms/帧（45.8fps）、软解 76.09ms/帧（57.5fps）、H.264 软端端到端 522.35ms/帧（17.2fps），4 成功 / 8 跳过（设备无对应编解码器）/ 0 失败。
- 中英文切换已实测：模拟器系统语言 `zh-Hans-CN` 首次启动自动显示中文；点击右上角 `English` 立即切换为英文并在重启后保持；切回中文正常；清除语言偏好后按系统环境自动检测恢复中文。英文模式下结论、UI、导出报告（Markdown/HTML）均为英文（单元测试覆盖）。
- 修复记录：① `createInputSurface()` 调用顺序修正为 configure 之后、start 之前；② 解码送帧改为写入 `MediaCodec.getInputBuffer()` 返回的 codec 输入缓冲；③ 片源帧数按实际写入容器的帧数记录。
- 低版本降级：Android 9 及以下硬/软分类改用 codec 名称规则；Android 5.0/5.1 无 `OnFrameRenderedListener`，延迟回退为输出释放时间；Android 9 及以下热状态固定 NONE；Android 8.0 以下 CPU 采样读 `/proc/self/stat`。
- 未在本环境执行真机运行：当前容器为 Android 上的 Linux chroot，无法触达 `MediaCodec` 硬件编解码器，请安装 APK 到真机实测；另本机无 Android 5.0 模拟器，API 21 兼容性通过编译 + Lint 静态校验保证，建议在真实 5.0 设备上再回归一次。

## 使用流程

1. 打开 APP → 配置页检查设备与编解码器列表。
2. 勾选需要的测试模式、格式、分辨率、方向、帧率、实现方式（先选小范围可用「快速验证」：1080p@30、H.264/H.265、解码+编码、3 轮）。
3. 查看底部用例统计与预计耗时 → 点「开始测试」。
4. 运行页查看进度与日志（不要锁屏可后台运行，但注意散热）。
5. 完成后自动进入报告页 → 查看结论/图表/明细 → 导出全部分享或单个格式导出。
6. 历史页可回看历史报告，视频页管理已缓存测试片源。

## 注意事项

- 硬件编解码器行为因厂商/SoC 差异很大：编码器必须支持 `COLOR_FormatSurface` 才会参与测试；实际 `configure` 失败会记录原因并跳过。
- **兼容 Android 5.0 ~ 15（API 21 ~ 35）**，已针对低版本做降级兼容：
  - Android 9 及以下没有 `isHardwareAccelerated/isSoftwareOnly`，硬/软实现改按 codec 名称规则分类（`OMX.google.*`、`c2.android.*` 等为软件，其余为硬件）；
  - Android 5.0/5.1 没有 `OnFrameRenderedListener`，解码/端到端延迟回退为「输出释放时刻 - 提交时刻」；
  - Android 9 及以下无热状态 API，热状态固定为 NONE（仍记录电池温度）；
  - CPU 采样在 Android 8.0 以下改读 `/proc/self/stat`；通知渠道、前台服务类型、通知权限等均按系统版本分支处理。
- 测试期间设备会发热降频，建议用例间保留降温间隔（默认 2s），关注报告中的稳定性/温度告警；对比测试请在相同散热条件下进行。
- AV1/VP9 的硬件支持较少，软件编码（尤其 4K）较慢；不支持或超时会标记为跳过/失败，不影响其他用例。
- 解码默认使用 Surface 输出（更接近真实硬件管线）；如遇某 codec 的 Surface 路径异常，可在高级参数切换为 ByteBuffer 输出复测。
- 注意：Android 5.0 设备普遍较老且硬件编解码器行为差异大，实际可用格式/分辨率/帧率以配置页能力校验结果为准；旧设备上 AV1/VP9/4K 等大概率会被自动跳过。
