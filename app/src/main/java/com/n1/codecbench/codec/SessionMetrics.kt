package com.n1.codecbench.codec

/** 一次编解码会话（吞吐阶段或延迟阶段）的原始结果 */
data class SessionMetrics(
    val initMs: Double = 0.0,
    val firstFrameMs: Double = 0.0,
    /** 仅延迟(节拍)阶段采集：每帧 提交→输出/渲染 延迟，单位 ms */
    val latencySamplesMs: List<Double> = emptyList(),
    /** 仅吞吐(不限速)阶段有意义：稳态帧率 */
    val throughputFps: Double = 0.0,
    /** 成功输出/渲染的帧数 */
    val outputFrames: Int = 0,
    val error: String? = null,
    val cancelled: Boolean = false
)
