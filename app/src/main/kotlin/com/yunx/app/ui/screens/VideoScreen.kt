/*
 * 学通导航 - 影视聚合页（源管理 / 多源搜索 / 选集播放）
 *
 * 播放走 App 已有的 Media3 预览页（PreviewLauncher.openMedia），支持 m3u8 与 mp4。
 * 不内置任何影视源，全部由用户在「源管理」中自行添加。
 */

package com.yunx.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yunx.app.data.video.VideoItem
import com.yunx.app.data.video.VideoSource
import com.yunx.app.data.video.VideoSourceStore
import com.yunx.app.ui.preview.PreviewKind
import com.yunx.app.ui.preview.PreviewLauncher
import com.yunx.app.ui.preview.PreviewMedia
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val VIDEO_UA =
    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

@Composable
fun VideoScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var sources by remember { mutableStateOf(VideoSourceStore.load(ctx)) }
    var showMgmt by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var err by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf<VideoItem?>(null) }

    if (showMgmt) {
        BackHandler(enabled = true) { showMgmt = false }
        SourceMgmtScreen(
            sources = sources,
            onBack = { showMgmt = false },
            onChange = { list ->
                sources = list
                VideoSourceStore.save(ctx, list)
            }
        )
        return
    }

    val cur = sel
    if (cur != null) {
        BackHandler(enabled = true) { sel = null }
        VideoDetail(video = cur, sources = sources, onBack = { sel = null })
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "影视聚合",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showMgmt = true }) { Text(if (sources.isEmpty()) "源管理" else "源管理 ${sources.size}") }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.weight(1f),
                singleLine = true,
                placeholder = { Text("搜片名，多个源同时搜") },
                shape = RoundedCornerShape(12.dp)
            )
            TextButton(enabled = !loading, onClick = {
                val kw = q.trim()
                if (kw.isEmpty()) {
                    err = "先输入片名"
                    return@TextButton
                }
                if (sources.isEmpty()) {
                    err = "还没有添加影视源，点右上角源管理添加接口地址"
                    return@TextButton
                }
                loading = true
                err = ""
                scope.launch {
                    val pairs = sources.map { src ->
                        async { src to VideoSourceStore.search(src, kw) }
                    }.awaitAll()
                    val failed = pairs.count { it.second == null }
                    val merged = pairs.flatMap { it.second ?: emptyList() }
                    results = merged
                    err = when {
                        merged.isEmpty() && failed > 0 -> "没有搜到结果（${failed} 个源请求失败）"
                        merged.isEmpty() -> "没有搜到结果，换个关键词或换几个源试试"
                        failed > 0 -> "另有 ${failed} 个源请求失败，仅显示可用的源"
                        else -> ""
                    }
                    loading = false
                }
            }) { Text("搜索") }
        }
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        if (err.isNotBlank()) {
            Text(
                err,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        if (!loading && results.isEmpty() && err.isBlank()) {
            Text(
                if (sources.isEmpty()) {
                    "还没有添加影视源。点右上角「源管理」，填入 MacCMS 接口地址（常见格式 https://域名/api.php/provide/vod/）即可开始搜索。本 App 不内置任何源。"
                } else {
                    "输入片名后点搜索，会同时在 ${sources.size} 个源里查找。"
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(results) { v ->
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clickable { sel = v }
                        .padding(horizontal = 16.dp, vertical = 10.dp)
                ) {
                    Text(
                        v.name,
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.Medium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                    val meta = buildList {
                        add(v.sourceName)
                        if (v.year.isNotBlank()) add(v.year)
                        if (v.typeName.isNotBlank()) add(v.typeName)
                        if (v.remarks.isNotBlank()) add(v.remarks)
                        if (v.episodes.isNotEmpty()) add("${v.episodes.size} 集")
                    }.joinToString(" · ")
                    Text(
                        meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    HorizontalDivider(Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}

@Composable
private fun VideoDetail(video: VideoItem, sources: List<VideoSource>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var cur by remember(video.sourceId, video.id) { mutableStateOf(video) }
    var loading by remember(video.sourceId, video.id) { mutableStateOf(false) }
    var msg by remember(video.sourceId, video.id) { mutableStateOf("") }

    LaunchedEffect(video.sourceId, video.id) {
        if (cur.episodes.isNotEmpty()) return@LaunchedEffect
        val src = sources.firstOrNull { it.id == video.sourceId } ?: return@LaunchedEffect
        loading = true
        val d = VideoSourceStore.detail(src, video.id)
        loading = false
        if (d != null && d.episodes.isNotEmpty()) {
            cur = d
        } else {
            msg = "这个条目没有可播放线路（源返回的播放地址为空）"
        }
    }

    val src = sources.firstOrNull { it.id == cur.sourceId }
    val referer = src?.let { s ->
        runCatching {
            val u = java.net.URI(s.api)
            (u.scheme ?: "https") + "://" + (u.host ?: "") + "/"
        }.getOrNull().orEmpty()
    }.orEmpty()
    val headers = buildMap {
        put("User-Agent", VIDEO_UA)
        if (referer.isNotBlank()) put("Referer", referer)
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                cur.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }
        val meta = buildList {
            add(cur.sourceName)
            if (cur.year.isNotBlank()) add(cur.year)
            if (cur.typeName.isNotBlank()) add(cur.typeName)
            if (cur.remarks.isNotBlank()) add(cur.remarks)
        }.joinToString(" · ")
        Text(meta, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp))
        if (msg.isNotBlank()) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        val eps = cur.episodes
        if (eps.isNotEmpty()) {
            Text(
                "选集（共 ${eps.size} 集，点一下开始播放）",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                val rows = eps.chunked(3)
                items(rows) { row ->
                    Row(Modifier.fillMaxWidth()) {
                        row.forEach { e ->
                            TextButton(
                                onClick = {
                                    val start = eps.indexOf(e)
                                    PreviewLauncher.openMedia(
                                        items = eps.map { it ->
                                            PreviewMedia(
                                                url = it.url,
                                                kind = PreviewKind.VIDEO,
                                                title = cur.name + " " + it.name,
                                                headers = headers,
                                                isHls = it.url.contains(".m3u8", ignoreCase = true)
                                            )
                                        },
                                        startIndex = if (start >= 0) start else 0,
                                        title = cur.name
                                    )
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        repeat(3 - row.size) { Column(Modifier.weight(1f)) {} }
                    }
                }
            }
        }
    }
}

@Composable
private fun SourceMgmtScreen(
    sources: List<VideoSource>,
    onBack: () -> Unit,
    onChange: (List<VideoSource>) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var api by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "源管理（${sources.size} 个）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            Text(
                "添加 MacCMS 接口源。接口地址一般以 /api.php/provide/vod/ 结尾；本 App 不内置任何源，接口由你自行添加，内容合法性由来源站点负责。",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 8.dp)
            )
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                singleLine = true,
                placeholder = { Text("名称（可留空，自动取域名）") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = api,
                onValueChange = { api = it },
                singleLine = true,
                placeholder = { Text("接口地址，如 https://example.com/api.php/provide/vod/") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val a = api.trim()
                    if (!a.startsWith("http://") && !a.startsWith("https://")) {
                        msg = "接口地址要以 http:// 或 https:// 开头"
                        return@TextButton
                    }
                    if (sources.any { it.api.trim().trimEnd('/') == a.trimEnd('/') }) {
                        msg = "这个接口已经添加过了"
                        return@TextButton
                    }
                    val id = "v" + System.currentTimeMillis().toString(36)
                    val nm = name.trim().ifBlank { VideoSourceStore.hostOf(a) }
                    onChange(sources + VideoSource(id, nm, a))
                    name = ""
                    api = ""
                    msg = "已添加，共 ${sources.size + 1} 个源"
                }) { Text("添加") }
                if (msg.isNotBlank()) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 4.dp))
        }
        if (sources.isEmpty()) {
            Text(
                "还没有源。常见做法是去公开的 MacCMS 资源站列表里复制接口地址，粘到上面点添加。",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(sources, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.name, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium)
                        Text(
                            s.api,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    TextButton(onClick = {
                        onChange(sources.filter { it.id != s.id })
                    }) { Text("删除") }
                }
                HorizontalDivider()
            }
        }
    }
}
