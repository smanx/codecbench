package com.n1.codecbench.ui

import com.n1.codecbench.util.i18n
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.n1.codecbench.data.ClipRepository
import com.n1.codecbench.domain.ClipMeta
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun VideosScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { ClipRepository(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var clips by remember { mutableStateOf<List<ClipMeta>>(emptyList()) }
    var refresh by remember { mutableStateOf(0) }

    LaunchedEffect(refresh) {
        clips = withContext(Dispatchers.IO) { repo.all() }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(i18n("Test Videos", "测试视频")) },
                navigationIcon = { TextButton(onClick = onBack) { Text(i18n("Back", "返回")) } },
                actions = {
                    if (clips.isNotEmpty()) {
                        TextButton(onClick = {
                            scope.launch {
                                withContext(Dispatchers.IO) { repo.clear() }
                                refresh++
                            }
                        }) { Text(i18n("Clear All", "清空全部")) }
                    }
                }
            )
        }
    ) { padding ->
        if (clips.isEmpty()) {
            Box(Modifier.padding(padding).fillMaxSize().padding(24.dp), contentAlignment = Alignment.Center) {
                Text(
                    i18n(
                        "No test videos yet\n\nTest clips are generated automatically and cached for the selected resolution / frame rate / codec when decode tests run.",
                        "暂无测试视频\n\n开始解码测试时会按所选分辨率/帧率/格式自动生成测试片源并缓存复用。"
                    ),
                    textAlign = TextAlign.Center,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
            }
        } else {
            LazyColumn(
                Modifier.padding(padding).fillMaxSize(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(clips, key = { it.path }) { clip ->
                    Card(Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(12.dp)) {
                            Text(clip.displayName, fontWeight = FontWeight.SemiBold)
                            Text(
                                i18n(
                                    "Encoder: ${clip.encoderName} (${if (clip.encoderIsHardware) "Hardware" else "Software"})",
                                    "编码器: ${clip.encoderName}（${if (clip.encoderIsHardware) "硬件" else "软件"}）"
                                ),
                                fontSize = 12.sp
                            )
                            Text(
                                i18n(
                                    "Frames ${clip.frameCount} · Size ${String.format(Locale.US, "%.2f", clip.sizeBytes / 1024.0 / 1024.0)} MB",
                                    "帧数 ${clip.frameCount} · 大小 ${String.format(Locale.US, "%.2f", clip.sizeBytes / 1024.0 / 1024.0)} MB"
                                ),
                                fontSize = 12.sp
                            )
                            Text(
                                clip.path,
                                fontSize = 10.sp,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                            TextButton(onClick = {
                                scope.launch {
                                    withContext(Dispatchers.IO) { repo.delete(clip) }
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
