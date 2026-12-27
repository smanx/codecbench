package com.n1.codecbench.ui

import com.n1.codecbench.util.i18n
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.n1.codecbench.data.ReportRepository
import com.n1.codecbench.domain.ReportSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HistoryScreen(onOpen: (String) -> Unit, onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { ReportRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var summaries by remember { mutableStateOf<List<ReportSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(refresh) {
        loading = true
        summaries = withContext(Dispatchers.IO) { repo.listSummaries() }
        loading = false
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(i18n("History", "历史报告")) },
                navigationIcon = { TextButton(onClick = onBack) { Text(i18n("Back", "返回")) } }
            )
        }
    ) { padding ->
        when {
            loading -> Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                CircularProgressIndicator()
            }
            summaries.isEmpty() -> Box(Modifier.padding(padding).fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(i18n("No history yet", "暂无历史报告"), color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            else -> LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(summaries, key = { it.id }) { s ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(s.id, fontWeight = FontWeight.SemiBold)
                            Text(
                                SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(s.startedAt)),
                                fontSize = 12.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(s.deviceName, fontSize = 12.sp)
                            Text(
                                i18n(
                                    "Cases ${s.caseCount}: ${s.successCount} succeeded / ${s.skippedCount} skipped / ${s.failedCount} failed",
                                    "用例 ${s.caseCount}：成功 ${s.successCount} / 跳过 ${s.skippedCount} / 失败 ${s.failedCount}"
                                ),
                                fontSize = 12.sp
                            )
                            Text(s.configBrief, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            if (s.topConclusion.isNotBlank()) {
                                Text(
                                    s.topConclusion,
                                    fontSize = 12.sp,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.padding(top = 4.dp)
                                )
                            }
                            Row {
                                TextButton(onClick = { onOpen(s.id) }) { Text(i18n("Open", "打开")) }
                                TextButton(onClick = {
                                    scope.launch {
                                        withContext(Dispatchers.IO) { repo.delete(s.id) }
                                        refresh++
                                    }
                                }) { Text(i18n("Delete", "删除")) }
                            }
                        }
                    }
                }
            }
        }
    }
}
