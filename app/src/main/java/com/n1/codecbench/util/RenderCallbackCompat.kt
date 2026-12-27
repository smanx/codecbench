package com.n1.codecbench.util

import android.os.Handler
import android.media.MediaCodec
import androidx.annotation.RequiresApi

/**
 * MediaCodec.setOnFrameRenderedListener 仅在 API 23+ 可用，
 * 低版本（Android 5.0/5.1/6.0）不调用，由引擎自动回退为输出释放时间。
 */
object RenderCallbackCompat {

    @RequiresApi(23)
    fun register(codec: MediaCodec, handler: Handler, onRendered: (Long, Long) -> Unit) {
        codec.setOnFrameRenderedListener(
            MediaCodec.OnFrameRenderedListener { _, ptsUs, nanoTime -> onRendered(ptsUs, nanoTime) },
            handler
        )
    }
}
