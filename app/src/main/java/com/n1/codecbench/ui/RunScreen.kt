package com.n1.codecbench.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.n1.codecbench.domain.formatDurationMs
import com.n1.codecbench.util.i18n
import com.n1.codecbench.engine.BenchmarkController
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun RunScreen(
    onDone: (String) -> Unit,
    onBack: () -> Unit
) {
    val state by BenchmarkController.state.collectAsState()
    val view = LocalView.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }

    DisposableEffect(Unit) {
        view.keepScreenOn = true
        onDispose { view.keepScreenOn = false }
    }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis()
            delay(1000)
        }
    }
    LaunchedEffect(state.status) {
        if (state.status == BenchmarkController.Status.DONE) {
            state.reportId?.let { onDone(it) }
        }
    }

    Scaffold(
        topBar = { TopAppBar(title = { Text(i18n("Running Test", "测试运行")) }) }
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize().padding(12.dp)) {
            when (state.status) {
                BenchmarkController.Status.RUNNING, BenchmarkController.Status.IDLE -> {
                    val fraction = if (state.total > 0) state.done.toFloat() / state.total else 0f
                    LinearProgressIndicator(
                        progress = { fraction },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(i18n("Phase: ${state.phase}", "阶段：${state.phase}"), fontWeight = FontWeight.Medium)
                    Text(i18n("Progress: ${state.done}/${state.total}", "进度：${state.done}/${state.total}"), fontSize = 13.sp)
                    if (state.currentCase.isNotBlank()) {
                        Text(i18n("Current: ${state.currentCase}", "当前：${state.currentCase}"), fontSize = 13.sp)
                    }
                    val elapsedSec = ((now - state.startedAt).coerceAtLeast(0)) / 1000
                    val remainSec = if (state.done > 0 && state.total > state.done) {
                        elapsedSec * (state.total - state.done) / state.done
                    } else 0L
                    Text(
                        i18n(
                            "Elapsed ${formatDurationMs(elapsedSec * 1000)} · Remaining ${if (state.done > 0) formatDurationMs(remainSec * 1000) else "--:--"}",
                            "已用 ${formatDurationMs(elapsedSec * 1000)} · 预计剩余 ${if (state.done > 0) formatDurationMs(remainSec * 1000) else "--:--"}"
                        ),
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    val listState = rememberLazyListState()
                    LaunchedEffect(state.logs.size) {
                        if (state.logs.isNotEmpty()) {
                            listState.animateScrollToItem(state.logs.size - 1)
                        }
                    }
                    LazyColumn(
                        state = listState,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth()
                            .background(
                                MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                                RoundedCornerShape(8.dp)
                            )
                            .padding(8.dp)
                    ) {
                        items(state.logs) { line ->
                            Text(line, fontSize = 11.sp, fontFamily = FontFamily.Monospace, lineHeight = 15.sp)
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        onClick = { BenchmarkController.cancel() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text(i18n("Cancel Test", "取消测试")) }
                }

                BenchmarkController.Status.DONE -> {
                    Text(i18n("Test completed, opening report…", "测试完成，正在打开报告…"))
                }

                BenchmarkController.Status.CANCELLED -> {
                    Text(i18n("Test cancelled", "测试已取消"), fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        BenchmarkController.reset()
                        onBack()
                    }) { Text(i18n("Back to Setup", "返回配置")) }
                }

                BenchmarkController.Status.ERROR -> {
                    Text(i18n("Test failed", "测试失败"), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Medium)
                    Text(state.error.orEmpty(), fontSize = 13.sp)
                    Spacer(Modifier.height(8.dp))
                    Button(onClick = {
                        BenchmarkController.reset()
                        onBack()
                    }) { Text(i18n("Back to Setup", "返回配置")) }
                }
            }
        }
    }
}
