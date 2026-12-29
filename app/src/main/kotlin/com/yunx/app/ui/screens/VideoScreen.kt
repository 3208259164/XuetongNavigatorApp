/*
 * 学通导航 - 影视聚合页
 *
 * 进入即自动拉取当前启用源的最新片单（海报网格、分类筛选收进「筛选」面板、下滑翻页）；
 * 搜索为渐进式：各源并发查询，哪个先返回就先显示哪个的结果，可随时停止等待；
 * 详情页支持多线路切换、线路首集探测、选集播放、长按复制播放地址、⬇ 下载本集。
 * App 包内不写死任何影视源：源来自内置种子、订阅地址、批量粘贴或手动添加。
 */

package com.yunx.app.ui.screens

import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Surface
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil3.compose.AsyncImage
import com.yunx.app.data.video.Episode
import com.yunx.app.data.video.SubEntry
import com.yunx.app.data.video.VideoLinkParser
import com.yunx.app.data.video.SubFileReader
import com.yunx.app.data.video.SubParseResult
import com.yunx.app.data.video.VideoParsers
import com.yunx.app.data.video.VideoItem
import com.yunx.app.data.video.VideoSource
import com.yunx.app.data.video.VideoSourceStore
import com.yunx.app.data.video.VodClass
import com.yunx.app.ui.preview.PreviewKind
import com.yunx.app.ui.preview.PreviewLauncher
import com.yunx.app.ui.preview.PreviewMedia
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

/** 0.1.104：文件导入预览每次从流里读多少条 */
private const val FILE_PAGE = 200

private const val VIDEO_UA =
    "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

@Composable
fun VideoScreen(
    onBack: () -> Unit,
    onDownloadMedia: (url: String, fileName: String, headers: Map<String, String>) -> Unit = { _, _, _ -> }
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    // 0.1.104：源列表改从 Room 读（IO 线程），不再在主线程解析 SharedPreferences 里的大 JSON
    var sources by remember { mutableStateOf<List<VideoSource>>(emptyList()) }
    var sourcesReady by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) {
        sources = VideoSourceStore.load(ctx)
        sourcesReady = true
    }
    var showMgmt by remember { mutableStateOf(false) }
    var q by remember { mutableStateOf("") }
    var searched by remember { mutableStateOf(false) }
    var results by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var err by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf<VideoItem?>(null) }
    var selGroup by remember { mutableStateOf<ResultGroup?>(null) }

    // 渐进式搜索状态
    var searching by remember { mutableStateOf(false) }
    var searchGen by remember { mutableStateOf(0) }
    var searchDone by remember { mutableStateOf(0) }
    var searchTotal by remember { mutableStateOf(0) }
    var searchFailed by remember { mutableStateOf(0) }
    var searchPending by remember { mutableStateOf<List<String>>(emptyList()) }
    var searchPage by remember { mutableStateOf(1) }
    var hist by remember { mutableStateOf(VideoSourceStore.loadSearchHistory(ctx)) }

    // 最新/分类/筛选
    var curSrcId by remember { mutableStateOf<String?>(null) }
    var cats by remember { mutableStateOf<List<VodClass>>(emptyList()) }
    var catId by remember { mutableStateOf("") }
    var showFilter by remember { mutableStateOf(false) }
    var pickerOpen by remember { mutableStateOf(false) }
    var latest by remember { mutableStateOf<List<VideoItem>>(emptyList()) }
    var page by remember { mutableStateOf(1) }
    var pageCount by remember { mutableStateOf(1) }
    var latestLoading by remember { mutableStateOf(false) }
    var latestErr by remember { mutableStateOf("") }

    if (!sourcesReady) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }
    if (showMgmt) {
        BackHandler(enabled = true) { showMgmt = false }
        SourceMgmtScreen(
            sources = sources,
            onBack = { showMgmt = false },
            onChange = { list ->
                sources = list
                scope.launch { VideoSourceStore.save(ctx, list) }
            }
        )
        return
    }

    val sg = selGroup
    if (sg != null) {
        BackHandler(enabled = true) { selGroup = null }
        var gIdx by remember(sg.key) { mutableStateOf(0) }
        val gi = gIdx.coerceIn(0, sg.items.lastIndex)
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = { selGroup = null }) { Text("返回") }
                Text(
                    sg.title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            if (sg.items.size > 1) {
                Text(
                    "同名结果来自 ${sg.items.size} 个源，可切换来源（集数、线路可能不同）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp)
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sg.items.forEachIndexed { i, item2 ->
                        FilterChip(
                            selected = i == gi,
                            onClick = { gIdx = i },
                            label = {
                                Text(
                                    item2.sourceName + (if (item2.remarks.isNotBlank()) " · ${item2.remarks}" else "")
                                )
                            }
                        )
                    }
                }
            }
            VideoDetail(
                video = sg.items[gi],
                sources = sources,
                onBack = { selGroup = null },
                onDownloadMedia = onDownloadMedia,
                showHeader = false
            )
        }
        return
    }

    val cur = sel
    if (cur != null) {
        BackHandler(enabled = true) { sel = null }
        VideoDetail(video = cur, sources = sources, onBack = { sel = null }, onDownloadMedia = onDownloadMedia)
        return
    }

    val active = sources.filter { it.on }
    val curSrc = active.firstOrNull { it.id == curSrcId } ?: active.firstOrNull()

    // 0.1.73：搜索抽成一处 —— append=true 是「加载更多」（保留已有结果，把下一页追加进来）
    val runSearch: (String, Int, Boolean) -> Unit = { kw, pg, append ->
        if (active.isEmpty()) {
            err = if (sources.isEmpty()) "还没有源，点右上角源管理添加或导入订阅源" else "所有源都关掉了，去源管理打开几个"
        } else {
            val gen = searchGen + 1
            searchGen = gen
            searched = true
            searching = true
            err = ""
            if (!append) {
                results = emptyList()
                searchPage = pg
                hist = VideoSourceStore.addSearchHistory(ctx, kw)
            }
            searchDone = 0
            searchFailed = 0
            searchTotal = active.size
            searchPending = active.map { it.name }
            // 渐进式：每个源各自一个协程，谁先返回谁的结果先入列表；按历史耗时把快源排前面
            val ordered = VideoSourceStore.sortByHealth(active, VideoSourceStore.loadHealth(ctx))
            scope.launch {
                ordered.forEach { src ->
                    launch {
                        val t0 = System.currentTimeMillis()
                        val r = VideoSourceStore.search(src, kw, pg)
                        val dt = System.currentTimeMillis() - t0
                        if (searchGen != gen) return@launch
                        if (r != null) VideoSourceStore.recordHealth(ctx, src.id, dt, true)
                        searchPending = searchPending.filter { it != src.name }
                        if (r == null) {
                            searchFailed += 1
                        } else {
                            results = results + r
                        }
                        searchDone += 1
                        if (searchDone >= searchTotal) searching = false
                    }
                }
            }
        }
    }

    LaunchedEffect(curSrc?.id, active.size) {
        if (curSrcId != curSrc?.id) {
            curSrcId = curSrc?.id
            catId = ""
            cats = emptyList()
        }
    }

    LaunchedEffect(curSrc?.id, catId, sources) {
        latest = emptyList()
        page = 1
        pageCount = 1
        latestErr = ""
        val src = curSrc ?: return@LaunchedEffect
        latestLoading = true
        val res = VideoSourceStore.listPage(src, 1, catId)
        if (res == null) {
            latestErr = "加载最新失败：网络不通、源不可用或返回的不是接口数据"
        } else {
            latest = res.items
            page = res.page
            pageCount = res.pageCount
        }
        latestLoading = false
        if (cats.isEmpty()) {
            val cs = VideoSourceStore.classes(src)
            if (!cs.isNullOrEmpty()) cats = cs
        }
    }

    // 同名跨源聚合：同一部片按片名归成一组，组内保留各源条目
    val groups: List<ResultGroup> = remember(results) {
        val m = LinkedHashMap<String, MutableList<VideoItem>>()
        results.forEach { v ->
            val k = v.name.filter { it.isLetterOrDigit() }.lowercase().ifBlank { v.name }
            m.getOrPut(k) { mutableListOf() }.add(v)
        }
        m.map { (k, l) -> ResultGroup(k, l.first().name, l) }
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
            TextButton(onClick = { showMgmt = true }) {
                Text(if (sources.isEmpty()) "源管理" else "源管理 ${active.size}/${sources.size}")
            }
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
            TextButton(enabled = !searching, onClick = {
                val kw = q.trim()
                if (kw.isEmpty()) {
                    searchGen += 1
                    searched = false
                    results = emptyList()
                    err = ""
                    return@TextButton
                }
                runSearch(kw, 1, false)
            }) { Text("搜索") }
            if (searched) {
                TextButton(onClick = {
                    searchGen += 1
                    searching = false
                    searched = false
                    results = emptyList()
                    err = ""
                }) { Text("最新") }
            }
        }
        if (!searched && hist.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "最近搜索",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState())) {
                    hist.forEach { k ->
                        TextButton(onClick = { q = k; runSearch(k, 1, false) }) { Text(k) }
                    }
                }
                TextButton(onClick = { hist = VideoSourceStore.clearSearchHistory(ctx) }) { Text("清空") }
            }
        }
        if (searching) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(Modifier.size(16.dp))
                val pendingText = if (searchPending.isEmpty()) "" else
                    "，还在查：" + searchPending.take(3).joinToString("、") + (if (searchPending.size > 3) " 等 ${searchPending.size} 个" else "")
                Text(
                    " 已返回 $searchDone/$searchTotal 个源$pendingText",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    searchGen += 1
                    searching = false
                }) { Text("停止等待") }
            }
        } else if (searched) {
            Row(
                Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "$searchTotal 个源查询结束：$searchFailed 个未返回，共 ${results.size} 条结果（第 $searchPage 页）",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = {
                    val kw = q.trim()
                    if (kw.isNotEmpty()) {
                        searchPage += 1
                        runSearch(kw, searchPage, true)
                    }
                }) { Text("加载更多") }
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
        if (searched) {
            // ---------- 搜索：同名跨源聚合列表（渐进追加） ----------
            LazyColumn(Modifier.fillMaxSize()) {
                items(groups) { g ->
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable { selGroup = g }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(
                            g.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val first = g.items.first()
                        val srcNames = g.items.map { it.sourceName }.distinct()
                        val meta = buildList {
                            add(
                                if (srcNames.size > 1) "${srcNames.size} 个源：" + srcNames.take(3).joinToString("、") + (if (srcNames.size > 3) " 等" else "")
                                else srcNames.firstOrNull().orEmpty()
                            )
                            if (first.year.isNotBlank()) add(first.year)
                            if (first.typeName.isNotBlank()) add(first.typeName)
                            if (first.remarks.isNotBlank()) add(first.remarks)
                            if (first.episodes.isNotEmpty()) add("${first.episodes.size} 集")
                            if (first.lines.size > 1) add("${first.lines.size} 条线路")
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
        } else if (active.isEmpty()) {
            // ---------- 没有源 ----------
            Text(
                if (sources.isEmpty()) {
                    "还没有源。点右上角「源管理」：可以一键导入推荐订阅源、批量粘贴接口地址，或手动添加一条 MacCMS 接口（常见格式 http://域名/api.php/provide/vod/）。"
                } else {
                    "所有源都关掉了，去源管理打开几个。"
                },
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(16.dp)
            )
        } else {
            // ---------- 最新：筛选按钮 + 海报网格 ----------
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val catName = cats.firstOrNull { it.id == catId }?.name ?: "全部"
                TextButton(onClick = { showFilter = !showFilter }) {
                    Text("筛选：${curSrc?.name ?: "-"} · $catName " + if (showFilter) "▴" else "▾")
                }
                if (latestLoading) {
                    CircularProgressIndicator(Modifier.size(16.dp))
                }
            }
            if (showFilter) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .padding(vertical = 4.dp)
                ) {
                    Text("影视源", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    // 0.1.104：源可能有几万个，不能一次把所有源都组合成 FilterChip（会卡死主线程）；
                    // 改成按钮打开可搜索的懒加载选择器，只渲染屏幕上看得见的几行
                    TextButton(
                        onClick = { pickerOpen = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            (curSrc?.name ?: "未选择") + "（共 " + active.size + " 个源，点击搜索切换）",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text("▾")
                    }
                    if (cats.isNotEmpty()) {
                        Text(
                            "分类",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            FilterChip(
                                selected = catId.isEmpty(),
                                onClick = { catId = ""; showFilter = false },
                                label = { Text("全部") }
                            )
                            cats.forEach { c ->
                                FilterChip(
                                    selected = catId == c.id,
                                    onClick = { catId = c.id; showFilter = false },
                                    label = { Text(c.name) }
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = { showFilter = false }) { Text("收起") }
                    }
                    if (pickerOpen) {
                        SourcePickerDialog(
                            sources = active,
                            currentId = curSrc?.id,
                            onPick = { s ->
                                pickerOpen = false
                                curSrcId = s.id
                                catId = ""
                                cats = emptyList()
                                showFilter = false
                            },
                            onDismiss = { pickerOpen = false }
                        )
                    }
                }
            }
            if (latestErr.isNotBlank()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        latestErr,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(onClick = {
                        val s = curSrc ?: return@TextButton
                        scope.launch {
                            latestLoading = true
                            latestErr = ""
                            val res = VideoSourceStore.listPage(s, 1, catId)
                            if (res == null) {
                                latestErr = "加载最新失败：网络不通、源不可用或返回的不是接口数据"
                            } else {
                                latest = res.items
                                page = res.page
                                pageCount = res.pageCount
                            }
                            latestLoading = false
                        }
                    }) { Text("重试") }
                }
            }
            if (latestLoading && latest.isEmpty()) {
                Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                    CircularProgressIndicator()
                }
            }
            LazyVerticalGrid(
                columns = GridCells.Fixed(3),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                gridItems(latest) { v ->
                    Column(Modifier.clickable { sel = v }) {
                        if (v.pic.isNotBlank()) {
                            AsyncImage(
                                model = v.pic,
                                contentDescription = v.name,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(8.dp))
                            )
                        }
                        Text(
                            v.name,
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(top = 4.dp)
                        )
                        val sub = buildList {
                            if (v.score.isNotBlank()) add("★${v.score}")
                            if (v.remarks.isNotBlank()) add(v.remarks)
                        }.joinToString(" ")
                        if (sub.isNotBlank()) {
                            Text(
                                sub,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (page < pageCount && latest.isNotEmpty()) {
                    item(span = { GridItemSpan(3) }) {
                        LaunchedEffect(page, curSrc?.id, catId) {
                            val src = curSrc ?: return@LaunchedEffect
                            if (latestLoading) return@LaunchedEffect
                            latestLoading = true
                            val res = VideoSourceStore.listPage(src, page + 1, catId)
                            if (res != null) {
                                latest = latest + res.items
                                page = res.page
                                pageCount = res.pageCount
                            } else {
                                latestErr = "翻页失败，往下滑可重试"
                            }
                            latestLoading = false
                        }
                        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.Center) {
                            CircularProgressIndicator()
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun VideoDetail(
    video: VideoItem,
    sources: List<VideoSource>,
    onBack: () -> Unit,
    onDownloadMedia: (url: String, fileName: String, headers: Map<String, String>) -> Unit,
    showHeader: Boolean = true
) {
    val ctx = LocalContext.current
    val clipboard = LocalClipboardManager.current
    var cur by remember(video.sourceId, video.id) { mutableStateOf(video) }
    var lineIdx by remember(video.sourceId, video.id) { mutableStateOf(0) }
    var loading by remember(video.sourceId, video.id) { mutableStateOf(false) }
    var msg by remember(video.sourceId, video.id) { mutableStateOf("") }
    // 线路首集探测结果：线路下标 -> 是否可连（null/缺项表示还没探）
    var probe by remember(video.sourceId, video.id) { mutableStateOf<Map<Int, Boolean>>(emptyMap()) }
    var probing by remember(video.sourceId, video.id) { mutableStateOf(false) }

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

    val probeKey = cur.lines.joinToString("|") { it.episodes.firstOrNull()?.url.orEmpty() }
    LaunchedEffect(probeKey) {
        val lines2 = cur.lines
        if (lines2.isEmpty()) return@LaunchedEffect
        probing = true
        val res = coroutineScope {
            lines2.mapIndexed { i, l ->
                async {
                    val u = l.episodes.firstOrNull()?.url.orEmpty()
                    i to (u.isNotBlank() && VideoSourceStore.probe(u))
                }
            }.awaitAll()
        }
        val map = res.toMap()
        probe = map
        probing = false
        // 当前选中的线路首集连不上时，自动改选第一条连得上的
        if (map[lineIdx] == false) {
            val ok = res.firstOrNull { it.second }?.first
            if (ok != null) lineIdx = ok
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
        if (showHeader) {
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
        }
        val meta = buildList {
            add(cur.sourceName)
            if (cur.score.isNotBlank()) add("★${cur.score}")
            if (cur.year.isNotBlank()) add(cur.year)
            if (cur.typeName.isNotBlank()) add(cur.typeName)
            if (cur.remarks.isNotBlank()) add(cur.remarks)
        }.joinToString(" · ")
        Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.Top) {
            if (cur.pic.isNotBlank()) {
                AsyncImage(
                    model = cur.pic,
                    contentDescription = cur.name,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(72.dp, 104.dp).clip(RoundedCornerShape(8.dp))
                )
            }
            Column(Modifier.weight(1f).padding(start = if (cur.pic.isNotBlank()) 10.dp else 0.dp)) {
                Text(meta, style = MaterialTheme.typography.bodySmall)
                if (cur.actor.isNotBlank()) {
                    Text(
                        "演员：${cur.actor}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                if (cur.content.isNotBlank()) {
                    Text(
                        cur.content,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 4,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
            }
        }
        if (msg.isNotBlank()) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        val lines = cur.lines
        if (lines.isNotEmpty()) {
            val safeIdx = lineIdx.coerceIn(0, lines.lastIndex)
            if (lines.size > 1) {
                Text(
                    if (probing) "线路（正在检测每条线路的首集…）" else "线路（已标注首集连通性，✓ 可连 ✗ 连不上）",
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    lines.forEachIndexed { i, line ->
                        val mark = when (probe[i]) {
                            true -> " ✓"
                            false -> " ✗"
                            null -> ""
                        }
                        FilterChip(
                            selected = i == safeIdx,
                            onClick = { lineIdx = i },
                            label = { Text(line.name + mark) }
                        )
                    }
                }
            }
            val eps = lines[safeIdx].episodes
            // 学通导航 0.1.73：播放某一线路的某一集 —— 带秒进度续播；整条线路播不了时自动换下一条线路同一集（最多连换 2 次，避免来回打转）
            fun openLine(liSafe: Int, epIndex: Int, note: String, tryLeft: Int) {
                val lst = lines[liSafe].episodes
                if (lst.isEmpty()) return
                val start = lst.indexOfFirst { it.index == epIndex }.let { if (it < 0) 0 else it }
                lineIdx = liSafe
                if (note.isNotBlank()) Toast.makeText(ctx, note, Toast.LENGTH_LONG).show()
                val h = VideoSourceStore.loadHistory(ctx, cur.name)
                val resumeMs =
                    if (h != null && h["line"] == liSafe && h["ep"] == epIndex) (h["ms"] ?: 0).toLong() else 0L
                VideoSourceStore.saveHistory(ctx, cur.name, liSafe, epIndex, resumeMs)
                val nextLine =
                    if (tryLeft > 0) lines.indices.firstOrNull { it != liSafe && probe[it] != false } ?: -1 else -1
                PreviewLauncher.openMedia(
                    items = lst.map { ep ->
                        PreviewMedia(
                            url = ep.url,
                            kind = PreviewKind.VIDEO,
                            title = cur.name + " " + ep.name,
                            headers = headers,
                            isHls = ep.url.contains(".m3u8", ignoreCase = true)
                        )
                    },
                    startIndex = start,
                    title = cur.name,
                    startPositionMs = resumeMs,
                    onPosition = { _, ms -> if (ms >= 5000) VideoSourceStore.savePosition(ctx, cur.name, ms) },
                    onAllFailed = {
                        if (nextLine >= 0) {
                            openLine(nextLine, epIndex, "「" + lines[liSafe].name + "」播不了，已自动换到「" + lines[nextLine].name + "」", tryLeft - 1)
                        }
                    }
                )
            }
            val playAt: (Int, Episode) -> Unit = { li, e -> openLine(li.coerceIn(0, lines.lastIndex), e.index, "", 2) }
            val hist = remember(cur.name) { VideoSourceStore.loadHistory(ctx, cur.name) }
            if (hist != null) {
                val hLine = (hist["line"] ?: 0).coerceIn(0, lines.lastIndex)
                val hEp = lines[hLine].episodes.firstOrNull { it.index == (hist["ep"] ?: -1) }
                if (hEp != null) {
                    TextButton(onClick = {
                        lineIdx = hLine
                        playAt(hLine, hEp)
                    }) {
                        val hms = (hist?.get("ms") ?: 0) / 1000
                        val hmsTxt = if (hms >= 5) " 已看至 " + (hms / 60).toString().padStart(2, '0') + ":" + (hms % 60).toString().padStart(2, '0') else ""
                        Text("接着上次看：${lines[hLine].name} 第 ${hEp.index + 1} 集（${hEp.name}）$hmsTxt")
                    }
                }
            }
            if (!probing && probe.isNotEmpty() && probe.values.none { it }) {
                Text(
                    "探测结果显示这些线路的首集都连不上（源地址可能已失效），仍可点选集碰碰运气",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
                )
            }
            Text(
                "选集（共 ${eps.size} 集）：点集数播放，长按复制地址，点 ⬇ 下载；某集播不了会自动跳到下一集",
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                val rows = eps.chunked(2)
                items(rows) { row ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        row.forEach { e ->
                            Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    Modifier
                                        .weight(1f)
                                        .clip(RoundedCornerShape(8.dp))
                                        .combinedClickable(
                                            onClick = { playAt(safeIdx, e) },
                                            onLongClick = {
                                                clipboard.setText(AnnotatedString(e.url))
                                                Toast.makeText(ctx, "已复制 ${e.name} 的播放地址", Toast.LENGTH_SHORT).show()
                                            }
                                        )
                                        .padding(horizontal = 8.dp, vertical = 10.dp)
                                ) {
                                    Text(e.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                TextButton(
                                    onClick = {
                                        val safeName = (cur.name + " " + e.name)
                                            .replace(Regex("[\\\\/:*?\"<>|]"), "_")
                                            .trim()
                                            .take(80)
                                            .ifBlank { "video_" + System.currentTimeMillis() }
                                        onDownloadMedia(e.url, "$safeName.mp4", headers)
                                        Toast.makeText(ctx, "已加入下载：$safeName", Toast.LENGTH_SHORT).show()
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp)
                                ) { Text("⬇") }
                            }
                        }
                        repeat(2 - row.size) { Column(Modifier.weight(1f)) {} }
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
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var api by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var subUrl by remember { mutableStateOf(VideoSourceStore.loadSubUrl(ctx)) }
    var bulk by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    val seedCount = remember { VideoSourceStore.seedFromAssets(ctx).size }
    // 0.1.100 订阅导入：文件 / 订阅链接 / 剪贴板 / 粘贴 → 独立预览页（多仓展开、LazyColumn 虚拟列表、可停止测活）
    var preview by remember { mutableStateOf<SubParseResult?>(null) }
    var srcQuery by remember { mutableStateOf("") }
    val enabledCount = remember(sources) { sources.count { it.on } }
    val filteredSources = remember(sources, srcQuery) {
        val kw = srcQuery.trim().lowercase()
        if (kw.isEmpty()) sources else sources.filter { it.name.lowercase().contains(kw) || it.api.lowercase().contains(kw) }
    }
    // 0.1.104 大文件分批读取：SubStreamSession 持有打开的文件流，滑到底部再拉下一批
    val sessionState = remember { mutableStateOf<VideoParsers.SubStreamSession?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            runCatching { sessionState.value?.close() }
            sessionState.value = null
        }
    }
    fun closePreview() {
        runCatching { sessionState.value?.close() }
        sessionState.value = null
        preview = null
    }
    suspend fun loadNextPage(max: Int): SubParseResult {
        val sess = sessionState.value ?: return SubParseResult(emptyList(), 0, 0, "sites", null, true)
        return withContext(Dispatchers.IO) {
            val b = sess.nextBatch(max)
            SubParseResult(b.entries, b.skipped, b.total, b.kind, b.error, b.done)
        }
    }
    val pager: (suspend (Int) -> SubParseResult)? = if (sessionState.value != null) {
        ({ max: Int -> loadNextPage(max) })
    } else null

    fun openPreviewText(text: String, singleUrl: String?) {
        runCatching { sessionState.value?.close() }
        sessionState.value = null
        val parsed = VideoSourceStore.parseSubscription(text)
        if (parsed.entries.isNotEmpty()) {
            preview = parsed
            return
        }
        if (singleUrl != null) {
            preview = SubParseResult(listOf(SubEntry(VideoSourceStore.hostOf(singleUrl), singleUrl, true)), 0, 1, "sites")
            return
        }
        msg = "没解析出可用接口：支持 CSV（名称,接口地址）、JSON 数组、sources / urls / TVBox sites、每行一个地址或名称加地址"
    }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        busy = "file"
        msg = "正在读取文件…"
        scope.launch {
            // 0.1.104：选文件后先读一批做预览（SubStreamSession 可分批续读），不再整份解析，也不再有 2 万条截断
            val meta = withContext(Dispatchers.IO) {
                runCatching {
                    ctx.contentResolver.query(
                        uri,
                        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME, android.provider.OpenableColumns.SIZE),
                        null, null, null
                    )?.use { c ->
                        if (c.moveToFirst()) {
                            val ni = c.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME)
                            val si = c.getColumnIndex(android.provider.OpenableColumns.SIZE)
                            val nm = if (ni >= 0) c.getString(ni) ?: "" else ""
                            val sz = if (si >= 0 && !c.isNull(si)) c.getLong(si) else -1L
                            nm to sz
                        } else "" to -1L
                    } ?: ("" to -1L)
                }.getOrDefault("" to -1L)
            }
            var counter: SubFileReader.CountingInputStream? = null
            val ticker = launch {
                while (true) {
                    delay(200)
                    val cur = counter ?: continue
                    msg = "正在读取 " + meta.first.ifBlank { "文件" } + "  " + fmtBytes(cur.count) +
                        (if (meta.second > 0) " / " + fmtBytes(meta.second) else "") + "，边读边解析…"
                }
            }
            var first: SubParseResult? = null
            var opened: VideoParsers.SubStreamSession? = null
            var fail: String? = null
            withContext(Dispatchers.IO) {
                try {
                    val inp = ctx.contentResolver.openInputStream(uri)
                    if (inp == null) {
                        fail = "打不开这个文件（系统没给出数据流）"
                    } else {
                        val rd = SubFileReader.openReader(inp) { counter = it }
                        val sess = VideoParsers.SubStreamSession(rd)
                        opened = sess
                        val b = sess.nextBatch(FILE_PAGE)
                        first = SubParseResult(b.entries, b.skipped, b.total, b.kind, b.error, b.done)
                    }
                } catch (e: Exception) {
                    fail = if (counter?.exceeded == true) "文件超过 " + (SubFileReader.MAX_BYTES / 1024 / 1024) + "MB 安全上限，请确认选的是订阅文件"
                    else "文件读取失败：" + (e.message ?: e.javaClass.simpleName)
                }
            }
            ticker.cancel()
            busy = ""
            msg = ""
            val res = first
            if (res == null) {
                runCatching { opened?.close() }
                msg = fail ?: "文件读取失败"
                return@launch
            }
            if (res.done && res.entries.isEmpty()) {
                runCatching { opened?.close() }
                msg = res.error ?: ("文件里没解析出可用接口：识别 " + res.total + " 条，跳过 " + res.skipped + " 条。支持 CSV（名称,接口地址）、JSON 数组、sources / urls / TVBox sites、每行一个地址")
                return@launch
            }
            // 0.1.108：每行一条视频（播放页 / 嵌入页 / 直链）的文件是「视频清单」，不是接口源，不能当源导入
            val playLike = res.entries.count { VideoLinkParser.isPlayPageUrl(it.api) }
            if (res.entries.isNotEmpty() && playLike * 2 >= res.entries.size) {
                runCatching { opened?.close() }
                msg = "这个文件是视频清单（一行一条视频的播放页或直链），不是影视接口源。请到 工具 → 视频清单 导入；这里只加 MacCMS 接口源（地址一般以 /api.php/provide/vod/ 结尾）。"
                return@launch
            }
            runCatching { sessionState.value?.close() }
            sessionState.value = opened
            preview = res
        }
    }

    val clipboard = LocalClipboardManager.current

    val pv = preview
    if (pv != null) {
        VideoImportScreen(
            initial = pv,
            existing = remember(sources) { sources.map { VideoSourceStore.keyOf(it.api) }.toSet() },
            pager = pager,
            onDone = { chosen ->
                val (merged, added) = VideoSourceStore.mergeInto(sources, chosen)
                closePreview()
                onChange(merged)
                bulk = ""
                msg = "已选 " + chosen.size + " 条，新增 " + added + " 个源，跳过 " + (chosen.size - added) + " 个已存在"
            },
            onCancel = { closePreview() }
        )
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "源管理（" + enabledCount + "/" + sources.size + " 启用）",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
        }
        // 0.1.104：源多了以后靠搜索定位（两万个源也不会一次性组合进列表，LazyColumn 只渲染可见行）
        OutlinedTextField(
            value = srcQuery,
            onValueChange = { srcQuery = it },
            singleLine = true,
            placeholder = { Text("搜索源（名称 / 接口地址），共 " + sources.size + " 个") },
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp)
        )
        LazyColumn(Modifier.fillMaxSize()) {
            item {
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
                    Text(
                        "添加 MacCMS 接口源。接口地址一般以 /api.php/provide/vod/ 结尾；本 App 不内置任何源，接口由你自行添加或从订阅地址导入，内容合法性由来源站点负责。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(bottom = 8.dp)
                    )

                    // --- 推荐源订阅 ---
                    Text("推荐源订阅", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "填订阅地址（或直接粘贴内容）：支持 CSV（名称,接口地址）、JSON 数组、{sources:[...]}、{urls:[...]}、TVBox 的 {sites:[...]}（爬虫源自动跳过）与每行一个接口地址。先解析预览并测活，勾选后再导入；也可以直接填一个 MacCMS 接口地址。选择文件按流式边读边解析，不限 5MB（安全上限 1GB），几十 MB 的大清单也能直接读；一次最多保留前 20000 条。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    OutlinedTextField(
                        value = subUrl,
                        onValueChange = { subUrl = it },
                        singleLine = true,
                        placeholder = { Text("订阅地址，或单个 MacCMS 接口地址") },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = busy.isBlank(), onClick = {
                            val input = subUrl.trim()
                            busy = "sub"
                            msg = ""
                            VideoSourceStore.saveSubUrl(ctx, input)
                            scope.launch {
                                val isUrl = input.startsWith("http://") || input.startsWith("https://")
                                val raw = if (isUrl) VideoSourceStore.fetchSubscriptionText(input) else null
                                busy = ""
                                if (isUrl && raw == null) {
                                    msg = "订阅拉取失败：地址不可达，或内容为空"
                                    return@launch
                                }
                                val text = raw ?: input
                                val parsed = VideoSourceStore.parseSubscription(text)
                                if (parsed.entries.isNotEmpty()) {
                                    preview = parsed
                                } else if (isUrl) {
                                    val looksSub = raw != null && (raw.contains("\"sites\"") || raw.contains("\"sources\"") || raw.contains("\"urls\""))
                                    if (looksSub) {
                                        msg = "清单里没有可用的 json/xml 采集接口（跳过 " + parsed.skipped + " 条爬虫或非 http 源）"
                                    } else {
                                        preview = SubParseResult(listOf(SubEntry(VideoSourceStore.hostOf(input), input, true)), 0, 1, "sites")
                                    }
                                } else {
                                    msg = "没解析出可用接口：支持 CSV（名称,接口地址）、JSON 数组、sources / urls / TVBox sites、每行一个地址"
                                }
                            }
                        }) { Text(if (busy == "sub") "拉取中…" else "拉取并预览") }
                        TextButton(enabled = busy.isBlank(), onClick = { filePicker.launch(arrayOf("*/*")) }) {
                            Text(if (busy == "file") "读取中…" else "选择文件")
                        }
                        TextButton(enabled = busy.isBlank(), onClick = {
                            val txt = clipboard.getText()?.text?.trim().orEmpty()
                            if (txt.isEmpty()) {
                                msg = "剪贴板是空的"
                            } else {
                                subUrl = txt
                                openPreviewText(txt, null)
                            }
                        }) { Text("读取剪贴板") }
                        TextButton(enabled = busy.isBlank(), onClick = {
                            subUrl = VideoSourceStore.DEFAULT_SUB_URL
                            VideoSourceStore.saveSubUrl(ctx, subUrl)
                            msg = "已恢复默认订阅地址"
                        }) { Text("恢复默认地址") }
                    }
                    TextButton(enabled = busy.isBlank(), onClick = {
                        val (merged, added) = VideoSourceStore.restoreSeed(ctx, sources)
                        onChange(merged)
                        msg = if (added > 0) "已恢复内置源：新增 $added 个" else "内置源都已在列表里（共 ${merged.size} 个源）"
                    }) { Text("恢复内置源（包内 $seedCount 个）") }

                    HorizontalDivider(Modifier.padding(vertical = 8.dp))

                    // --- 批量粘贴 ---
                    Text("批量粘贴导入", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    Text(
                        "每行一个源，支持 名称,地址、名称 地址 或只写地址；也支持 CSV 表头与 JSON 清单（数组 / sources / urls / TVBox sites）；解析后同样先预览、测活、勾选再导入。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    OutlinedTextField(
                        value = bulk,
                        onValueChange = { bulk = it },
                        placeholder = { Text("示例：\n某资源,http://example.com/api.php/provide/vod/") },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                        minLines = 3,
                        maxLines = 6
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = busy.isBlank(), onClick = {
                            if (bulk.isBlank()) {
                                msg = "先把清单内容粘进上面的输入框"
                                return@TextButton
                            }
                            openPreviewText(bulk, null)
                        }) { Text("解析并预览") }
                        if (bulk.isNotBlank()) {
                            TextButton(onClick = { bulk = "" }) { Text("清空") }
                        }
                    }

                    HorizontalDivider(Modifier.padding(vertical = 8.dp))

                    // --- 手动添加 ---
                    Text("手动添加一条", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    OutlinedTextField(
                        value = name,
                        onValueChange = { name = it },
                        singleLine = true,
                        placeholder = { Text("名称（可留空，自动取域名）") },
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                    OutlinedTextField(
                        value = api,
                        onValueChange = { api = it },
                        singleLine = true,
                        placeholder = { Text("接口地址，如 http://example.com/api.php/provide/vod/") },
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(onClick = {
                            val a = api.trim()
                            if (!a.startsWith("http://") && !a.startsWith("https://")) {
                                msg = "接口地址要以 http:// 或 https:// 开头"
                                return@TextButton
                            }
                            if (sources.any { VideoSourceStore.keyOf(it.api) == VideoSourceStore.keyOf(a) }) {
                                msg = "这个接口已经添加过了"
                                return@TextButton
                            }
                            val id = "v" + System.currentTimeMillis().toString(36)
                            val nm = name.trim().ifBlank { VideoSourceStore.hostOf(a) }
                            onChange(sources + VideoSource(id, nm, a, true))
                            name = ""
                            api = ""
                            msg = "已添加，共 ${sources.size + 1} 个源"
                        }) { Text("添加") }
                    }

                    if (msg.isNotBlank()) {
                        Text(
                            msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(vertical = 4.dp)
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = busy.isBlank() && sources.isNotEmpty(), onClick = {
                            busy = "chk"
                            msg = ""
                            scope.launch {
                                val sem = Semaphore(VideoSourceStore.MAX_CONCURRENCY)
                                val res = coroutineScope {
                                    sources.map { s ->
                                        async { s to sem.withPermit { VideoSourceStore.check(s) } }
                                    }.awaitAll()
                                }
                                status = res.associate { (s, r) -> s.id to "${if (r.first) "✓ " else "✗ "}${r.third}" }
                                val ok = res.count { it.second.first }
                                busy = ""
                                msg = "检测完成：$ok/${sources.size} 个源可用"
                            }
                        }) { Text(if (busy == "chk") "检测中…" else "检测全部可用性") }
                        Text(
                            "检测会真的请求每个源一次，源多时要等十几秒",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(start = 8.dp)
                        )
                    }
                    HorizontalDivider(Modifier.padding(vertical = 4.dp))
                }
            }
            if (sources.isEmpty()) {
                item {
                    Text(
                        "还没有源。点上面的 拉取并预览 载入订阅清单，或者把接口地址批量粘进来。",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            if (sources.isNotEmpty() && filteredSources.isEmpty()) {
                item {
                    Text(
                        "没有匹配「" + srcQuery.trim() + "」的源",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }
            items(filteredSources, key = { it.id }) { s ->
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Switch(
                        checked = s.on,
                        onCheckedChange = { v ->
                            onChange(sources.map { if (it.id == s.id) it.copy(on = v) else it })
                        }
                    )
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(
                            s.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.Medium,
                            color = if (s.on) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            s.api,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                        val st = status[s.id]
                        if (!st.isNullOrBlank()) {
                            Text(
                                st,
                                style = MaterialTheme.typography.labelSmall,
                                color = if (st.startsWith("✓")) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                            )
                        }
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

/** 搜索结果的同名聚合组 */
private data class ResultGroup(val key: String, val title: String, val items: List<VideoItem>)

/** 字节数显示（读文件进度用） */
private fun fmtBytes(n: Long): String = when {
    n >= 1024L * 1024 * 1024 -> String.format(java.util.Locale.US, "%.2f GB", n / 1073741824.0)
    n >= 1024L * 1024 -> String.format(java.util.Locale.US, "%.1f MB", n / 1048576.0)
    n >= 1024L -> String.format(java.util.Locale.US, "%.0f KB", n / 1024.0)
    else -> n.toString() + " B"
}

/** 影视源选择器（0.1.104）：可搜索 + LazyColumn 懒加载，几万个源也不会卡 */
@Composable
private fun SourcePickerDialog(
    sources: List<VideoSource>,
    currentId: String?,
    onPick: (VideoSource) -> Unit,
    onDismiss: () -> Unit
) {
    var q by remember { mutableStateOf("") }
    val filtered = remember(q, sources) {
        val kw = q.trim().lowercase()
        if (kw.isEmpty()) sources
        else sources.filter { it.name.lowercase().contains(kw) || it.api.lowercase().contains(kw) }
    }
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            tonalElevation = 6.dp,
            modifier = Modifier.padding(horizontal = 20.dp).fillMaxWidth().heightIn(max = 560.dp)
        ) {
            Column(Modifier.padding(12.dp)) {
                Text("选择影视源", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                Text(
                    "共 " + sources.size + " 个源，当前匹配 " + filtered.size + " 个",
                    style = MaterialTheme.typography.labelSmall
                )
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    singleLine = true,
                    placeholder = { Text("搜索源名称或接口地址") },
                    modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp)
                )
                LazyColumn(Modifier.fillMaxWidth().weight(1f)) {
                    itemsIndexed(filtered) { _, s ->
                        Row(
                            Modifier.fillMaxWidth().clickable { onPick(s) }.padding(vertical = 10.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(if (s.id == currentId) "◉" else "○", modifier = Modifier.padding(end = 8.dp))
                            Column(Modifier.weight(1f)) {
                                Text(s.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    s.api,
                                    style = MaterialTheme.typography.labelSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        HorizontalDivider()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("关闭") }
                }
            }
        }
    }
}
