package com.n1.codecbench.domain

object TestMatrixBuilder {

    fun build(config: TestConfig): List<TestCase> {
        val cases = ArrayList<TestCase>()
        val resolved = RESOLUTIONS.filter { it.label in config.resolutions }
        for (mode in listOf(Mode.ENCODE, Mode.DECODE, Mode.END_TO_END)) {
            if (mode !in config.modes) continue
            for (codec in CodecKind.entries) {
                if (codec !in config.codecs) continue
                for (res in resolved) {
                    for (orientation in listOf(Orientation.LANDSCAPE, Orientation.PORTRAIT)) {
                        if (orientation !in config.orientations) continue
                        val (w, h) = resolveSize(res, orientation)
                        for (fps in config.fpsSet.sorted()) {
                            for (impl in listOf(Impl.HARDWARE, Impl.SOFTWARE)) {
                                if (impl !in config.impls) continue
                                cases += TestCase(
                                    codec = codec,
                                    impl = impl,
                                    mode = mode,
                                    resLabel = res.label,
                                    orientation = orientation,
                                    width = w,
                                    height = h,
                                    fps = fps
                                )
                            }
                        }
                    }
                }
            }
        }
        return cases
    }
}
