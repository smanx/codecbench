package com.n1.codecbench.util

import com.n1.codecbench.util.i18n
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

object Sharing {

    fun shareFiles(context: Context, files: List<File>) {
        if (files.isEmpty()) return
        val uris = ArrayList<Uri>()
        files.forEach { f ->
            runCatching {
                FileProvider.getUriForFile(context, context.packageName + ".fileprovider", f)
            }.getOrNull()?.let { uris.add(it) }
        }
        if (uris.isEmpty()) return
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).apply {
                type = mimeOf(files[0].name)
                putExtra(Intent.EXTRA_STREAM, uris[0])
            }
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = "*/*"
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
            }
        }
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        runCatching { context.startActivity(Intent.createChooser(intent, i18n("Share report", "分享报告"))) }
    }

    private fun mimeOf(name: String): String = when {
        name.endsWith(".json") -> "application/json"
        name.endsWith(".md") -> "text/markdown"
        name.endsWith(".html") -> "text/html"
        name.endsWith(".csv") -> "text/csv"
        else -> "*/*"
    }
}
