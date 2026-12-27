package com.n1.codecbench.data

import android.content.Context
import com.n1.codecbench.domain.ClipMeta
import com.n1.codecbench.domain.CodecKind
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import java.io.File

class ClipRepository(context: Context) {

    private val dir = File(context.filesDir, "testvideos").apply { mkdirs() }
    private val indexFile = File(dir, "index.json")
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }
    private var clips: MutableList<ClipMeta> = load()

    private fun load(): MutableList<ClipMeta> = runCatching {
        if (!indexFile.exists()) mutableListOf()
        else json.decodeFromString(ListSerializer(ClipMeta.serializer()), indexFile.readText()).toMutableList()
    }.getOrDefault(mutableListOf())

    private fun persist() {
        runCatching {
            indexFile.writeText(json.encodeToString(ListSerializer(ClipMeta.serializer()), clips.toList()))
        }
    }

    @Synchronized
    fun all(): List<ClipMeta> = clips.filter { File(it.path).exists() }

    @Synchronized
    fun find(codec: CodecKind, width: Int, height: Int, fps: Int, durationSec: Int, bitrateBps: Int): ClipMeta? =
        clips.firstOrNull {
            it.codec == codec && it.width == width && it.height == height &&
                it.fps == fps && it.durationSec == durationSec &&
                it.bitrateBps == bitrateBps && File(it.path).exists()
        }

    fun newFile(codec: CodecKind, width: Int, height: Int, fps: Int, bitrateBps: Int, durationSec: Int): File =
        File(dir, "${codec.short.lowercase()}_${width}x${height}_${fps}fps_${bitrateBps / 1000}kbps_${durationSec}s.mp4")

    @Synchronized
    fun add(meta: ClipMeta) {
        clips.removeAll { it.path == meta.path }
        clips.add(meta)
        persist()
    }

    @Synchronized
    fun delete(meta: ClipMeta) {
        clips.removeAll { it.path == meta.path }
        runCatching { File(meta.path).delete() }
        persist()
    }

    @Synchronized
    fun clear() {
        clips.forEach { runCatching { File(it.path).delete() } }
        clips.clear()
        persist()
    }
}
