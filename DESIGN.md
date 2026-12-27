# CodecBench — Android 编解码基准测试 APP 最终设计（已实现）

> 背景：当前测试环境是 Android 上的 Linux 容器（proot），ffmpeg 无 mediacodec，无法触达硬件编解码器，因此做一个原生 Android APP 直接调用 `MediaCodec`。

- **打包 ID（applicationId）**：`io.github.smanx.codecbench`（代码 namespace/源码包名仍为 `com.n1.codecbench`）　**App 名**：CodecBench
- **技术栈**：Kotlin 2.0.21、Jetpack Compose (Material3)、Coroutines/Flow、Navigation Compose、kotlinx-serialization；minSdk **21（Android 5.0）**、targetSdk 35；数据以 JSON 文件保存在应用私有目录（历史报告、片源索引），无需 Room/额外注解处理器
- **实现位置**：`/storage/emulated/0/codes/codecbench`（详细说明见同目录 `README.md`）

## 1. 功能范围（已按确认项实现）

| 维度 | 取值 |
|---|---|
| 测试模式 | 编码、解码、端到端（编码+解码），可多选 |
| 编码格式 | H.264 (AVC)、H.265 (HEVC)、VP9、AV1 |
| 分辨率 | 480p(848×480)、720p、1080p、1440p、4K，均支持 **横屏 + 竖屏**（竖屏交换宽高） |
| 帧率 | 24 / 30 / 60 / 120 fps |
| 实现方式 | 硬件、软件（按 `isHardwareAccelerated`/`isSoftwareOnly` + 名称兜底分类） |
| 高级参数 | 单轮时长、重复轮数、预热时长、降温间隔、I 帧间隔、固定/自动码率、解码输出 Surface/ByteBuffer |
| 编排 | 多选维度笛卡尔积生成用例 → 能力校验（不支持自动跳过并注明原因）→ 实时用例数/预计耗时 |
| 测试视频 | 自动按 (格式, 分辨率, 方向, 帧率) 生成 MP4 并缓存复用，视频页可查看/删除/清空 |
| 报告 | 表格 + 延迟柱状图 + 自动结论（最快方案/硬软对比/格式对比/帧率达标/分辨率与横竖屏扩展/稳定性与温度告警/选型建议） |
| 导出 | **Markdown / HTML / CSV / JSON 全部支持**，单个或一键全部导出并分享；历史报告可回看/删除 |

## 2. 测试方法与指标

- 单调时钟 `System.nanoTime()`；每用例先预热，再重复 N 轮；每轮含两个阶段：
  1. **吞吐阶段**（不限速送帧）：吞吐 fps = 输出帧数 / (最后输出 - 首次提交)，同时记录首帧延迟、丢帧；
  2. **延迟阶段**（按目标帧率节拍送帧）：逐帧记录「提交→编码输出/解码渲染」延迟，汇总 avg/P50/P90/P99/max/std。
- 编码：GLES 动态测试图 → 编码器输入 Surface（`eglPresentationTimeANDROID` 设 PTS）；吞吐阶段同时 MediaMuxer 落盘验证输出。
- 解码：MediaExtractor 读取测试片源 → 指定 codecName 解码 → SurfaceTexture + EGL pbuffer 消费，`OnFrameRenderedListener` 取真实渲染时间（回调缺失自动回退释放时间）；可选 ByteBuffer 输出。
- 端到端：合成帧 → 编码器输出样本直接送入同实现解码器 → 解码渲染，延迟 = 渲染时刻 - 源帧提交时刻。
- 辅助指标：初始化耗时、进程 CPU%（`Process.getElapsedCpuTime`）、热状态（`PowerManager.currentThermalStatus`）、电池温度、丢帧数。
- 用例间降温等待；首帧/稳定性/温度异常写入报告告警。

## 3. 工程模块

见 `README.md` 的工程结构；核心：
- `codec/`：CodecCatalog、CapabilityValidator、EglRenderer(EncoderRenderer/DecodeSink)、EncoderEngine、DecoderEngine、EndToEndEngine、VideoGenerator
- `engine/BenchmarkController`：准备片源 → 逐用例执行（可取消）→ 汇总结论 → 保存报告；`service/BenchmarkService` 前台服务 + WakeLock 保活
- `data/`：ClipRepository、ReportRepository、ReportExporter(md/html/csv/json)
- `domain/`：Models、Statistics、TestMatrixBuilder、ConclusionGenerator
- `ui/`：ConfigScreen/ViewModel、RunScreen、ReportScreen/ViewModel、HistoryScreen、VideosScreen

## 4. 关键设计取舍

- 硬/软实现均走同一测量框架：编码统一 Surface 输入（校验 `COLOR_FormatSurface`，不支持则跳过）；解码默认 Surface 输出，ByteBuffer 作为高级备选。
- 能力校验优先 `c2.*` 非 secure 实现；实际 configure/运行失败按用例记录错误不中断整轮。
- 自动码率按 `width*height*fps*0.08` bit/s 并按编码器 bitrateRange 夹取。
- 输出 Surface 计时优先真实渲染时间（OnFrameRenderedListener），Surface 缓冲由 EGL 线程主动消费避免阻塞解码器。
- 报告以 JSON 原样保存所有逐帧延迟样本，Markdown/HTML/CSV 由同一份 `RunReport` 渲染。
