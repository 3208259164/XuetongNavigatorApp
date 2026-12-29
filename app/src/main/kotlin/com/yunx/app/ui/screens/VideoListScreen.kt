/*
 * 学通导航 - 视频清单（0.1.108）
 *
 * 一条视频 = 一条清单条目（video_links 表），不是影视接口源。
 *   - 导入：CSV / TSV / M3U / 每行一个地址，一个文件多大都行，流式分批写库（url 去重）；
 *   - 浏览：搜索（防抖）、分组筛选、LazyColumn 分页（每页 PAGE 条，滑到底加载下一页）、长按删除；
 *   - 播放三级：直链直接播 → 播放页用站点解析器（VideoLinkResolver）拿 CDN 直链交给 ExoPlayer →
 *     解析失败退到内置 WebView 打开播放页（页面自带播放器，内置嗅探也能抓媒体）。
 */
package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import com.yunx.app.data.video.VideoSourceStore
import com.yunx.app.data.video.VideoLinkImportRunner
import androidx.compose.runtime.DisposableEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.yunx.app.data.video.LinkImportProgress
import com.yunx.app.ui.preview.PreviewKind
import com.yunx.app.ui.preview.PreviewLauncher
import com.yunx.app.ui.preview.PreviewMedia
import com.yunx.app.data.video.VideoLink
import com.yunx.app.data.video.VideoLinkResolver
import com.yunx.app.data.video.VideoLinkStore
import com.yunx.app.ui.nav.WebViewActivity
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 清单每页条数：LazyColumn 只组合可见行，数据再多也不卡 */
private const val LINK_PAGE = 60

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun VideoListScreen(
    onBack: () -> Unit,
    onDownloadMedia: (url: String, fileName: String, headers: Map<String, String>) -> Unit = { _, _, _ -> }
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()

    var q by remember { mutableStateOf("") }
    var kw by remember { mutableStateOf("") }
    var grp by remember { mutableStateOf("") }
    var groups by remember { mutableStateOf(listOf<String>()) }
    val rows = remember { mutableStateListOf<VideoLink>() }
    var total by remember { mutableStateOf(0) }
    var loading by remember { mutableStateOf(false) }
    var moreLoading by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }

    var importing by remember { mutableStateOf(false) }
    // 0.1.111：导入跑在应用级作用域（VideoLinkImportRunner），页面只观察进度，离开页面不会取消导入
    val prog = VideoLinkImportRunner.progress
    var loadErr by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var msg by remember { mutableStateOf("") }
    var playingTitle by remember { mutableStateOf("") }
    var delTarget by remember { mutableStateOf<VideoLink?>(null) }
    // 0.1.110：搜索框随列表方向收起/展开；有焦点或关键词非空时锁住展开
    var searchShown by remember { mutableStateOf(true) }
    var searchFocused by remember { mutableStateOf(false) }
    val searchHidePx = with(LocalDensity.current) { 24.dp.toPx() }

    // 搜索防抖 300ms
    LaunchedEffect(q) {
        delay(300)
        kw = q.trim()
    }

    // 首次 / 分组变 / 关键词变 / 导入或删除后 / 回到前台：从第 0 页重载
    LaunchedEffect(grp, kw, reloadKey) {
        loading = true
        val pr = VideoLinkStore.pageErr(ctx, grp, kw, LINK_PAGE, 0)
        val cr = VideoLinkStore.countErr(ctx, grp, kw)
        val l = pr.first
        val c = cr.first
        val g = VideoLinkStore.groups(ctx)
        rows.clear()
        rows.addAll(l)
        total = c
        groups = g
        loadErr = pr.second ?: cr.second ?: ""
        if (grp.isNotBlank() && grp !in g && l.isEmpty()) grp = ""
        loading = false
    }

    // 0.1.111：从后台回来 / 从别的页面回来时重新查一次，避免界面停在旧数据或空列表
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) reloadKey++
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    // 非 suspend 的本地函数 + scope.launch：避免在 Composable 里声明局部 suspend 函数
    fun loadMore() {
        if (moreLoading || loading || rows.size >= total) return
        moreLoading = true
        scope.launch {
            val pr = VideoLinkStore.pageErr(ctx, grp, kw, LINK_PAGE, rows.size)
            val l = pr.first
            if (pr.second != null) loadErr = pr.second ?: ""
            val known = rows.map { it.id }.toSet()
            rows.addAll(l.filter { it.id !in known })
            if (l.isEmpty()) total = rows.size
            moreLoading = false
        }
    }

    val listState = rememberLazyListState()
    LaunchedEffect(listState) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .collect { last ->
                if (rows.isNotEmpty() && last >= rows.size - 8) loadMore()
            }
    }
    LaunchedEffect(listState) {
        var last = -1
        var acc = 0f
        snapshotFlow { listState.firstVisibleItemIndex to listState.firstVisibleItemScrollOffset }
            .collect { pair ->
                val cur = pair.first * 100000 + pair.second
                if (last < 0) {
                    last = cur
                    return@collect
                }
                val d = (cur - last).toFloat()
                last = cur
                if (d == 0f) return@collect
                if ((d > 0f && acc < 0f) || (d < 0f && acc > 0f)) acc = 0f
                acc += d
                if (searchFocused || q.isNotBlank()) {
                    searchShown = true
                    acc = 0f
                } else if (acc > searchHidePx) {
                    searchShown = false
                    acc = 0f
                } else if (acc < -searchHidePx) {
                    searchShown = true
                    acc = 0f
                }
            }
    }

    // 导入时每 300ms 刷一次进度（字节数由计数流更新，行数由写库循环更新）
    LaunchedEffect(importing) {
        while (importing) {
            tick++
            delay(300)
        }
    }

    // 0.1.111：导入在应用级作用域执行，本页只轮询观察 running / lastResult；
    // 导入途中退出页面也不取消，重新进入仍能看到进度或刚完成的结果
    LaunchedEffect(Unit) {
        if (VideoLinkImportRunner.running) importing = true
        while (true) {
            if (VideoLinkImportRunner.running) {
                importing = true
            } else if (importing) {
                importing = false
                val res = VideoLinkImportRunner.lastResult
                if (res != null) {
                    msg = if (res.error != null) {
                        res.error + "（已写入 " + res.added + " 条）"
                    } else {
                        "导入完成：读到 " + res.read + " 条，新增 " + res.added + " 条，重复跳过 " + res.skipped + " 条"
                    }
                }
                reloadKey++
            }
            delay(300)
        }
    }

    fun openWebPlay(url: String, title: String) {
        val i = Intent(ctx, WebViewActivity::class.java).apply {
            putExtra(WebViewActivity.EXTRA_URL, url)
            // 0.1.112：视频清单的网页播放默认全屏（不传 EXTRA_FULL 会落到推特式布局），菜单里仍可切推特式
            putExtra(WebViewActivity.EXTRA_FULL, true)
            putExtra(WebViewActivity.EXTRA_NAME, title.ifBlank { "视频播放" })
            putExtra(WebViewActivity.EXTRA_CAT, "视频清单")
            putExtra(WebViewActivity.EXTRA_SUB, "")
            putExtra(WebViewActivity.EXTRA_DESC, "视频清单条目：播放页（解析不出直链时用网页播放）")
            putExtra(WebViewActivity.EXTRA_STATUS, "ok")
        }
        runCatching { ctx.startActivity(i) }
    }

    fun play(link: VideoLink) {
        if (playingTitle.isNotBlank()) return
        // 0.1.110：清单里一条就是一条视频（没有第二集），失败时给的是下一条视频
        val curIdx = rows.indexOfFirst { it.id == link.id }
        val next = if (curIdx >= 0) rows.getOrNull(curIdx + 1) else null
        playingTitle = link.title
        msg = ""
        scope.launch {
            val r = runCatching { VideoLinkResolver.resolve(link.url) }.getOrNull()
            playingTitle = ""
            if (r != null && r.url.isNotBlank()) {
                // 断点续播 + 观看记忆：按地址记，复用影视聚合的存储（line/ep 固定 0）
                val histKey = "vl:" + link.url
                val resume = (VideoSourceStore.loadHistory(ctx, histKey)?.get("ms") ?: 0).toLong()
                VideoSourceStore.saveHistory(ctx, histKey, 0, 0, resume)
                val safeName = link.title.replace(Regex("[\\\\/:*?\"<>|\r\n]"), " ").trim().take(60).ifBlank { "video" }
                val nextCb: (() -> Unit)? = if (next != null) ({ play(next) }) else null
                PreviewLauncher.openMedia(
                    items = listOf(
                        PreviewMedia(
                            url = r.url,
                            kind = PreviewKind.VIDEO,
                            title = link.title,
                            headers = r.headers,
                            isHls = r.isHls
                        )
                    ),
                    title = link.title,
                    onDownload = { onDownloadMedia(r.url, safeName + if (r.isHls) ".m3u8" else ".mp4", r.headers) },
                    startPositionMs = resume,
                    onPosition = { _, ms -> if (ms >= 5000) VideoSourceStore.savePosition(ctx, histKey, ms) },
                    mediaUnit = "条视频",
                    onNextMedia = nextCb,
                    nextMediaLabel = "下一条视频"
                )
            } else {
                msg = "这条解析不出直链，已用网页打开播放页"
                openWebPlay(link.url, link.title)
            }
        }
    }

    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        if (importing) return@rememberLauncherForActivityResult
        importing = true
        msg = ""
        // 0.1.111：交给应用级执行器，退出页面也会继续导完
        VideoLinkImportRunner.start(ctx, uri, queryName(ctx, uri))
    }

    BackHandler(enabled = true) { onBack() }

    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("←") }
                Text(
                    "视频清单",
                    style = MaterialTheme.typography.titleMedium
                )
                // 0.1.111：总数常驻显示；搜索收起后把搜索入口收进这一行，不再多占一行
                Text(
                    "共 $total 条",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f).padding(start = 8.dp),
                    maxLines = 1
                )
                if (!searchShown) {
                    TextButton(onClick = { searchShown = true }) { Text("搜索") }
                }
                TextButton(onClick = {
                    runCatching { importPicker.launch(arrayOf("text/*", "application/csv", "*/*")) }
                }, enabled = !importing) { Text(if (importing) "导入中…" else "导入") }
            }
            HorizontalDivider()

            AnimatedVisibility(
                visible = searchShown,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    singleLine = true,
                    placeholder = { Text(if (total > 0) "搜索标题 / 地址，共 " + total + " 条" else "搜索标题 / 地址") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 4.dp)
                        .onFocusChanged { searchFocused = it.isFocused }
                )
            }
            if (groups.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    item {
                        AssistChip(onClick = { grp = "" }, label = { Text("全部") })
                    }
                    items(groups) { g ->
                        AssistChip(
                            onClick = { grp = if (grp == g) "" else g },
                            label = { Text(g, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                        )
                    }
                }
            }

            if (importing) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp)) {
                    Text(
                        "正在导入… 已读 " + fmtSize(prog.bytesRead) + "，已读 " + prog.readRows +
                            " 条，新增 " + prog.addedRows + " 条",
                        style = MaterialTheme.typography.bodySmall
                    )
                    CircularProgressIndicator(
                        modifier = Modifier.height(3.dp).fillMaxWidth(),
                        strokeWidth = 2.dp
                    )
                }
            }
            if (playingTitle.isNotBlank()) {
                Text(
                    "正在解析播放地址：" + playingTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }
            if (msg.isNotBlank()) {
                Text(
                    msg,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (loadErr.isNotBlank()) {
                Text(
                    "读取视频清单失败：" + loadErr,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
                )
            }

            if (!loading && rows.isEmpty() && !importing) {
                Column(Modifier.fillMaxSize().padding(24.dp)) {
                    Text(
                        if (total == 0) "还没有视频清单。点右上角「导入」，选 CSV（title / embed_url / thumb / duration / categories 列）或 M3U、或每行一个地址的文本。" else "没有匹配的条目",
                        style = MaterialTheme.typography.bodyMedium
                    )
                    Text(
                        "提示：CSV 里一行是一条视频，不是影视接口源；源（MacCMS 接口）请在「影视聚合」里添加。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(bottom = 28.dp)
                ) {
                    itemsIndexed(rows, key = { _, it -> it.id }) { idx, it ->
                        if (idx >= rows.size - 8) {
                            LaunchedEffect(rows.size) { loadMore() }
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .combinedClickable(onClick = { play(it) }, onLongClick = { delTarget = it })
                                .padding(horizontal = 12.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (it.thumb.isNotBlank()) {
                                AsyncImage(
                                    model = it.thumb,
                                    contentDescription = null,
                                    contentScale = ContentScale.Crop,
                                    modifier = Modifier.size(width = 72.dp, height = 44.dp)
                                )
                                androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                            }
                            Column(Modifier.weight(1f)) {
                                Text(
                                    it.title.ifBlank { it.url },
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                val sub = buildString {
                                    if (it.duration.isNotBlank()) append(fmtDur(it.duration)).append("  ")
                                    if (it.group.isNotBlank()) append(it.group).append("  ")
                                    append(if (it.url.contains("embed", true) || it.url.contains("player", true)) "播放页" else "直链")
                                }
                                Text(
                                    sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                    if (moreLoading) {
                        item {
                            Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                                Text("加载更多…", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                }
            }
        }
    }

    delTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { delTarget = null },
            title = { Text("删除这条视频？") },
            text = { Text(t.title.ifBlank { t.url }, maxLines = 3, overflow = TextOverflow.Ellipsis) },
            confirmButton = {
                TextButton(onClick = {
                    delTarget = null
                    scope.launch {
                        VideoLinkStore.delete(ctx, t.id)
                        reloadKey++
                    }
                }) { Text("删除") }
            },
            dismissButton = { TextButton(onClick = { delTarget = null }) { Text("取消") } }
        )
    }
}

/** 取文件显示名（SAF Uri 不一定有，退回路径尾段） */
private fun queryName(ctx: Context, uri: Uri): String {
    runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val n = c.getString(0)
                if (!n.isNullOrBlank()) return n
            }
        }
    }
    return uri.lastPathSegment ?: "清单文件"
}

private fun fmtSize(b: Long): String = when {
    b >= 1024 * 1024 -> String.format(java.util.Locale.US, "%.1f MB", b / 1048576.0)
    b >= 1024 -> String.format(java.util.Locale.US, "%.0f KB", b / 1024.0)
    else -> b.toString() + " B"
}

/** 时长：CSV 里是秒数（纯数字），显示成 m:ss；已是 mm:ss 就原样返回 */
private fun fmtDur(s: String): String {
    val t = s.trim()
    val sec = t.toLongOrNull() ?: return t
    if (sec <= 0) return t
    val m = sec / 60
    val r = sec % 60
    return if (m >= 60) String.format(java.util.Locale.US, "%d:%02d:%02d", m / 60, m % 60, r)
    else String.format(java.util.Locale.US, "%d:%02d", m, r)
}
