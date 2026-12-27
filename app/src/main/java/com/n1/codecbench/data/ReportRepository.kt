package com.n1.codecbench.data

import android.content.Context
import com.n1.codecbench.domain.ReportSummary
import com.n1.codecbench.domain.RunReport
import com.n1.codecbench.domain.toSummary
import kotlinx.serialization.json.Json
import java.io.File

class ReportRepository(context: Context) {

    private val dir = File(context.filesDir, "reports").apply { mkdirs() }
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true; prettyPrint = true }

    fun save(report: RunReport) {
        dir.mkdirs()
        File(dir, "${report.id}.json").writeText(json.encodeToString(RunReport.serializer(), report))
    }

    fun load(id: String): RunReport? = runCatching {
        val f = File(dir, "$id.json")
        if (!f.exists()) null else json.decodeFromString(RunReport.serializer(), f.readText())
    }.getOrNull()

    fun delete(id: String) {
        runCatching { File(dir, "$id.json").delete() }
    }

    fun listSummaries(): List<ReportSummary> {
        val files = dir.listFiles { f -> f.name.endsWith(".json") } ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching {
                json.decodeFromString(RunReport.serializer(), f.readText()).toSummary()
            }.getOrNull()
        }.sortedByDescending { it.startedAt }
    }
}
