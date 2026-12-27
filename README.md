# CodecBench — Android Codec & Media Benchmark App

**English** | [简体中文](README.zh-CN.md)

Package ID (applicationId): `io.github.smanx.codecbench` (code namespace / source package stays `com.n1.codecbench`)　|　minSdk 21 (Android 5.0)　|　targetSdk 35　|　Kotlin + Jetpack Compose

Calls `MediaCodec` directly on a real device, automatically generates test videos at multiple resolutions, and benchmarks **H.264 / H.265 / VP9 / AV1** for **encode, decode, and end-to-end (encode + decode)** with **hardware and software implementations**. It reports **average per-frame latency, P50/P90/P99, throughput fps, first-frame latency, CPU usage**, etc., and automatically generates conclusions and shareable reports.

> Emulators usually do not provide real hardware codecs; install the APK on a real device for meaningful results (`./gradlew installDebug` or run from Android Studio).

## Features

0. **Chinese / English switching**: on first launch the app follows the system language — a Chinese-related environment (`zh*` language, Hans/Hant script, or region CN/TW/HK/MO) shows Chinese, otherwise English. You can also toggle manually in the top-right corner of the Setup screen (中文 / English); the choice is persisted and kept across restarts.
1. **Test selection (Setup screen)**
   - Test mode: Encode / Decode / End-to-End (multi-select)
   - Codecs: H.264, H.265, VP9, AV1
   - Resolutions: 480p (848×480), 720p (1280×720), 1080p (1920×1080), 1440p (2560×1440), 4K (3840×2160)
   - Orientation: Landscape / Portrait (swaps width and height automatically)
   - Frame rates: 24 / 30 / 60 / 120 fps
   - Implementation: Hardware / Software
   - Advanced: clip duration, repeats, warmup, cooldown between cases, I-frame interval, fixed bitrate (blank = auto), decoder output mode (Surface / ByteBuffer)
   - Live summary: total cases, supported/skipped counts (with reasons), clips to generate, estimated time
2. **Automatic test clip generation**: for each (codec, resolution, orientation, frame rate), renders a dynamic GLES test pattern into an encoder input Surface using the best available encoder (hardware first) and caches the result as MP4. Clips can be viewed, deleted, or cleared on the Videos page.
3. **Benchmark execution** (foreground service + WakeLock + keep screen on, keeps running in background)
   - Each case: warmup → unthrottled throughput phase + target-fps paced latency phase, repeated N times → aggregate statistics
   - Decode outputs to Surface by default (SurfaceTexture consumer + `OnFrameRenderedListener` real render timestamp; falls back to output release time if the callback is unavailable)
   - Records process CPU%, thermal status, and battery temperature; unsupported/failed combinations are skipped or recorded with a reason without aborting the run
   - Cancel is responsive inside benchmark loops; live scrolling logs
4. **Reports & export**
   - Automatic conclusions: fastest option, hardware vs software, codec comparison, real-time target check, resolution scaling, landscape vs portrait, stability/thermal warnings, recommendations
   - Export **Markdown / HTML / CSV / JSON**; share individually or “Export All & Share”
   - Reports are saved automatically and can be reviewed, opened, or deleted on the History page

## Metric Definitions

| Metric | Description |
|---|---|
| Average latency (avgMs) | Arithmetic mean of per-frame "submit → encoder output / decoder render" latency in the **paced phase** (core metric) |
| P50/P90/P99/Max/StdDev | Percentiles, maximum, and standard deviation (jitter) of per-frame latency |
| Throughput (throughputFps) | In the **unthrottled phase**: output frames / (last output time - first submit time), reflecting maximum processing capability |
| First-frame latency (firstFrameMs) | Codec initialization start → first output/render |
| Init (initMs) | Time to create codec, configure, start, and create Surface/renderer |
| Real-time pass | Throughput ≥ target frame rate |
| CPU% | Process CPU time / wall-clock time during the case (can exceed 100% on multi-core) |
| Dropped | Expected frames - actually output frames |

End-to-end latency covers the full chain from submitting a synthetic frame to the encoder until the decoder finishes rendering.

## Project Structure

```
app/src/main/java/com/n1/codecbench/
├── MainActivity.kt                 Navigation: Setup / Run / Report / History / Videos
├── domain/                         Models, matrix builder, statistics, conclusion generator
│   ├── Models.kt  Stats.kt  TestMatrixBuilder.kt  ConclusionGenerator.kt
├── codec/                          MediaCodec benchmark engines
│   ├── CodecCatalog.kt             Enumerate codecs, classify hardware/software, capability summary
│   ├── CapabilityValidator.kt      Validate test-case support (resolution/fps/encoder Surface input, etc.) + auto bitrate
│   ├── EglRenderer.kt              EncoderRenderer (render test pattern to input Surface) / DecodeSink (SurfaceTexture consumer)
│   ├── EncoderEngine.kt            Encode: throughput + paced latency (+ MediaMuxer output)
│   ├── DecoderEngine.kt            Decode: throughput + paced latency (Surface / ByteBuffer)
│   ├── EndToEndEngine.kt           End-to-end: encoder output fed directly to decoder
│   └── VideoGenerator.kt           Test clip generation and caching
├── engine/BenchmarkController.kt   Orchestration: generate clips → run cases → aggregate → save report
├── service/BenchmarkService.kt     Foreground service (keep-alive + WakeLock)
├── data/                           JSON file storage: clip index, reports, exports (md/html/csv/json)
├── ui/                             Compose screens and ViewModels
└── util/                           Device info, thermal status, CPU, sharing, i18n
```

## Build & Install

- **Install the prebuilt APK directly**: `dist/CodecBench-debug.apk` (built and verified locally; debug-signed — install with `adb install -r dist/CodecBench-debug.apk` or copy it to the phone).
- Requirements: JDK 17, Android SDK (platform 35, build-tools 35.0.0).

```bash
# Option 1: open this directory in Android Studio and run
# Option 2: command line (make sure sdk.dir in local.properties or ANDROID_HOME points to your Android SDK)
chmod +x gradlew             # in case the executable bit was lost after copying
sh gradlew assembleDebug     # produces app/build/outputs/apk/debug/app-debug.apk
sh gradlew installDebug      # install to a connected device
sh gradlew testDebugUnitTest # run pure-logic unit tests (matrix / stats / conclusions / report export)
```

> Notes:
> - This directory lives under Android's `/storage/emulated/0` (noexec mount), so `./gradlew` cannot be executed directly there; use `sh gradlew` or copy the project to a computer / an executable directory.
> - `settings.gradle.kts` and `gradle-wrapper.properties` prefer Aliyun / Tencent mirrors (the official sources were slow in the development environment); on other networks you can switch back to `google()`/`mavenCentral()` and `services.gradle.org`.
> - Local verification: `assembleDebug` succeeds, all 5 unit tests pass, `lintDebug` reports 0 errors / 0 warnings.

## CI / Release (GitHub Actions)

Workflow: `.github/workflows/release.yml`

- **Tag push → official Release**: pushing any tag (e.g. `v1.3.0`) runs unit tests + `assembleRelease`, creates a GitHub Release with `CodecBench-<tag>.apk`, and uploads it as an Actions artifact.
- **Manual trigger → Pre-release**: on the Actions page choose “Build and Release APK” → Run workflow; optionally provide a tag (leave blank to auto-generate `pre-YYYYMMDD-HHMMSS`), and the build is published as a **Pre-release**.
- **Signing**:
  - Without secrets, CI signs the APK with an ephemeral generated keystore; the APK is directly installable for testing (not suitable for store upload or long-term upgrades).
  - For production signing, configure repository Secrets: `KEYSTORE_BASE64` (base64 of the keystore file), `KEYSTORE_PASSWORD`, `KEY_ALIAS`, `KEY_PASSWORD`; the build automatically uses them.
- Build a release package locally: `sh gradlew assembleRelease`; output is `app/build/outputs/apk/release/app-release.apk` (falls back to the debug signing config when `KEYSTORE_FILE` is not set).

## Verification

- Passed: Gradle build (produces `dist/CodecBench-debug.apk`; `minSdk=21` verified with apkanalyzer), 5 unit tests (matrix & portrait size swap, statistics percentiles/stddev, conclusions + Markdown/CSV/HTML/JSON rendering and JSON round-trip, Chinese locale detection, English conclusions and exports), and Android Lint (0 errors / 0 warnings, including API 21 NewApi compatibility checks).
- Verified on an emulator (Android 15 / x86_64 / single core): H.264 software-encoded clip generation succeeded (60 frames / 2 s / 1.8 MB); H.264 software encode averaged 130.47 ms/frame (28.4 fps), hardware decode 88.17 ms/frame (45.8 fps), software decode 76.09 ms/frame (57.5 fps), H.264 software end-to-end 522.35 ms/frame (17.2 fps) — 4 succeeded / 8 skipped (no matching codec on device) / 0 failed.
- Chinese/English switching verified: with emulator locale `zh-Hans-CN`, first launch shows Chinese automatically; tapping “English” switches immediately and persists across restarts; switching back to Chinese works; clearing the language preference restores auto-detection. In English mode, conclusions, UI, and exported reports (Markdown/HTML) are all in English (covered by unit tests).
- Fixes: ① `createInputSurface()` call order corrected to after `configure` and before `start`; ② decoder input is now written into the codec input buffer returned by `MediaCodec.getInputBuffer()`; ③ clip frame count records the actual number of frames written to the container.
- Lower-version fallback: hardware/software classification uses codec name rules on Android 9 and below; `OnFrameRenderedListener` is unavailable on Android 5.0/5.1, so latency falls back to output release time; thermal status is fixed to NONE on Android 9 and below; CPU sampling reads `/proc/self/stat` below Android 8.0.
- Not run on a physical device in this environment: the development container is a Linux chroot on Android without access to `MediaCodec` hardware codecs, so install the APK on a real device for hardware results; there was also no Android 5.0 emulator — API 21 compatibility is guaranteed by compile + Lint static checks, and a regression run on a real Android 5.0 device is recommended.

## Usage

1. Open the app and check the device/codec list on the Setup screen.
2. Select the test modes, codecs, resolutions, orientations, frame rates, and implementations you need (use the “Quick check” preset for a small first run: 1080p@30, H.264/H.265, decode+encode, 3 repeats).
3. Check the case summary and estimated time at the bottom → tap “Start Test”.
4. Watch progress and logs on the Run screen (it keeps running in background, but keep an eye on heat).
5. When finished, the report opens automatically → review conclusions/chart/details → share all exports or single formats.
6. Use History to review past reports and Videos to manage cached test clips.

## Notes

- Hardware codec behavior varies greatly by vendor/SoC: an encoder must support `COLOR_FormatSurface` to take part; actual `configure` failures are recorded with a reason and skipped.
- **Supports Android 5.0 ~ 15 (API 21 ~ 35)**, with lower-version fallbacks:
  - Android 9 and below lacks `isHardwareAccelerated/isSoftwareOnly`; hardware/software classification uses codec name rules (`OMX.google.*`, `c2.android.*` etc. = software, others = hardware);
  - Android 5.0/5.1 lacks `OnFrameRenderedListener`; decode/end-to-end latency falls back to “output release time - submit time”;
  - Android 9 and below has no thermal status API; thermal status is fixed to NONE (battery temperature is still recorded);
  - CPU sampling reads `/proc/self/stat` below Android 8.0; notification channels, foreground service types, notification permission, etc. are all handled by SDK version branches.
- Devices heat up and throttle during tests; keep the cooldown between cases (default 2 s) and watch stability/thermal warnings in the report; run comparisons under the same thermal conditions.
- AV1/VP9 hardware support is uncommon and software encoding (especially 4K) is slow; unsupported cases or timeouts are marked as skipped/failed without affecting other cases.
- Decoding uses Surface output by default (closer to the real hardware pipeline); if a codec's Surface path misbehaves, switch to ByteBuffer output in Advanced and retest.
- Note: Android 5.0 devices are generally old with highly variable hardware codec behavior; actual supported formats/resolutions/frame rates depend on the capability validation shown on the Setup screen — AV1/VP9/4K etc. will likely be skipped automatically on old devices.
