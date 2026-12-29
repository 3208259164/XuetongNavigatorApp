/*
 * 学通导航 - 影视接口订阅导入预览页（0.1.100；0.1.104 分批加载 + 测活节流）
 *
 * 从文件 / 订阅链接 / 剪贴板 / 粘贴解析出来的清单：
 *   - kind = warehouse（TVBox 多仓：{"urls":[...]} 或一行一个地址）：先列仓库，点条目或「展开全部」进入下一层
 *   - kind = sites（采集接口）：LazyColumn 列表，勾选 + 并发测活（可停止）+ 已存在标记，确认后导入
 *
 * 0.1.104 起大文件走分批流式读取：pager 每次只从文件流里读一批（IMPORT_PAGE 条），滑到底部自动加载下一批，
 * 不再有 2 万条硬截断，也不会把整份清单一次塞进状态里；测活固定 4 个 worker、一次最多测 PROBE_MAX 条，
 * 小清单（≤ AUTO_PROBE_MAX）进入预览才自动测活。
 */
package com.yunx.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yunx.app.data.video.SubEntry
import com.yunx.app.data.video.SubParseResult
import com.yunx.app.data.video.VideoSource
import com.yunx.app.data.video.VideoSourceStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger

/** 预览页每批从文件流里读多少条（0.1.104） */
private const val IMPORT_PAGE = 200

/** 一次测活最多测多少条：大清单点一次测几万条要跑几个小时，改成按批测 */
private const val PROBE_MAX = 200

/** 小清单（不超过这么多条）进入预览时自动测活；大清单不自动测，避免一打开就卡 */
private const val AUTO_PROBE_MAX = 100

@Composable
fun VideoImportScreen(
    initial: SubParseResult,
    existing: Set<String>,
    onDone: (List<SubEntry>) -> Unit,
    onCancel: () -> Unit,
    pager: (suspend (Int) -> SubParseResult)? = null
) {
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var kind by remember { mutableStateOf(initial.kind) }
    val entries = remember { mutableStateListOf<SubEntry>().apply { addAll(initial.entries) } }
    var total by remember { mutableStateOf(initial.total) }
    var skippedCount by remember { mutableStateOf(initial.skipped) }
    var allDone by remember { mutableStateOf(initial.done) }
    var canPage by remember { mutableStateOf(pager != null && !initial.done) }
    var loadingMore by remember { mutableStateOf(false) }
    var parseErr by remember { mutableStateOf(initial.error) }
    var prefix by remember { mutableStateOf("") }
    var probeHint by remember { mutableStateOf("") }
    var info by remember { mutableStateOf("") }
    var title by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf(initial.entries.filter { !existing.contains(VideoSourceStore.keyOf(it.api)) }.map { it.api }.toSet()) }
    val probeState = remember { mutableStateMapOf<String, String>() }
    var probing by remember { mutableStateOf(false) }
    var probeToken by remember { mutableStateOf(0) }
    var probeDone by remember { mutableStateOf(0) }
    var probeTotal by remember { mutableStateOf(0) }
    var expanding by remember { mutableStateOf(false) }
    var expandText by remember { mutableStateOf("") }

    fun startProbe(list: List<SubEntry>) {
        if (list.isEmpty()) return
        val batch = if (list.size > PROBE_MAX) list.subList(0, PROBE_MAX) else list
        probeHint = if (list.size > PROBE_MAX) "一次最多测活 " + PROBE_MAX + " 条，本次取前 " + PROBE_MAX + " 条（共 " + list.size + " 条）" else ""
        val my = probeToken + 1
        probeToken = my
        probeDone = 0
        probeTotal = batch.size
        probing = true
        batch.forEach { if (!probeState.containsKey(it.api)) probeState[it.api] = "…" }
        scope.launch {
            // 固定 4 个 worker 从队列里取：不一次起 N 个协程（2 万条各起一个协程会占用大量内存并卡顿）
            val idx = AtomicInteger(0)
            val workers = minOf(4, batch.size)
            coroutineScope {
                repeat(workers) {
                    launch {
                        while (true) {
                            if (probeToken != my) break
                            val i = idx.getAndIncrement()
                            if (i >= batch.size) break
                            val e = batch[i]
                            val r = VideoSourceStore.check(VideoSource("p", e.name, e.api))
                            if (probeToken != my) break
                            probeState[e.api] = if (r.first) "✓ " + r.second + "ms" else "✗ 不可用"
                            probeDone += 1
                        }
                    }
                }
            }
            if (probeToken == my) probing = false
        }
    }

    fun stopProbe() {
        probeToken += 1
        probing = false
    }

    /** 从文件流里再读一批（最多 IMPORT_PAGE 条），追加到列表末尾；连续空批（全是无效行）最多连读 20 批 */
    fun loadMore() {
        val p = pager ?: return
        if (loadingMore || !canPage || allDone) return
        loadingMore = true
        scope.launch {
            var added = 0
            var guard = 0
            while (guard < 20) {
                guard++
                val res = runCatching { p(IMPORT_PAGE) }.getOrNull()
                if (res == null) {
                    parseErr = "读取下一批失败（文件流已失效，重新选文件即可）"
                    allDone = true
                    break
                }
                if (res.entries.isNotEmpty()) {
                    entries.addAll(res.entries)
                    added += res.entries.size
                }
                total = res.total
                skippedCount = res.skipped
                kind = res.kind
                if (res.error != null) parseErr = res.error
                if (res.done) allDone = true
                if (added > 0 || allDone) break
            }
            loadingMore = false
        }
    }

    fun applyResult(res: SubParseResult, srcTitle: String, prefixText: String) {
        kind = res.kind
        entries.clear()
        entries.addAll(res.entries)
        total = res.total
        skippedCount = res.skipped
        prefix = prefixText
        parseErr = res.error
        title = srcTitle
        sel = res.entries.filter { !existing.contains(VideoSourceStore.keyOf(it.api)) }.map { it.api }.toSet()
        probeState.clear()
        probeHint = ""
        canPage = false
        allDone = true
        if (res.kind == "sites" && res.entries.isNotEmpty() && res.entries.size <= AUTO_PROBE_MAX) startProbe(res.entries)
    }

    /** 展开一个仓库：拉取它的 JSON / CSV 再解析成采集接口 */
    fun expandOne(e: SubEntry) {
        if (expanding) return
        expanding = true
        val nm = e.name.ifBlank { VideoSourceStore.hostOf(e.api) }
        expandText = "正在展开 " + nm + "…"
        scope.launch {
            val raw = VideoSourceStore.fetchSubscriptionText(e.api)
            expanding = false
            expandText = ""
            if (raw.isNullOrBlank()) {
                info = "仓库打不开：" + e.api
                return@launch
            }
            val res = VideoSourceStore.parseSubscription(raw)
            if (res.entries.isEmpty()) {
                val looksApi = raw.trimStart().startsWith("{") && (raw.contains("\"list\"") || raw.contains("\"code\""))
                if (looksApi) {
                    val one = SubParseResult(listOf(SubEntry(nm, e.api, true)), 0, 1, "sites")
                    applyResult(one, nm, "视为单个采集接口：")
                } else {
                    info = "这个仓库里没有可用的 json/xml 采集接口（跳过 " + res.skipped + " 条爬虫或非 http 源）"
                }
                return@launch
            }
            if (res.kind == "warehouse") {
                kind = "warehouse"
                entries.clear()
                entries.addAll(res.entries)
                total = res.total
                skippedCount = res.skipped
                sel = emptySet()
                probeState.clear()
                canPage = false
                allDone = true
                info = "下一层仍是仓库清单（" + res.entries.size + " 个），继续点开展开"
            } else {
                applyResult(res, nm, "仓库 " + nm + " 展开：")
            }
        }
    }

    /** 展开全部仓库（最多 30 个，3 路并发），把各仓的采集接口合并成一个清单 */
    fun expandAll() {
        if (expanding) return
        val list = entries.take(30)
        expanding = true
        var done = 0
        expandText = "正在展开 0/" + list.size + " 个仓库…"
        scope.launch {
            val sem = Semaphore(3)
            val collected = mutableListOf<SubEntry>()
            coroutineScope {
                list.map { e ->
                    async {
                        val raw = sem.withPermit { VideoSourceStore.fetchSubscriptionText(e.api) }
                        done += 1
                        expandText = "正在展开 " + done + "/" + list.size + " 个仓库…"
                        if (raw.isNullOrBlank()) return@async
                        val r = VideoSourceStore.parseSubscription(raw)
                        if (r.kind == "sites") collected.addAll(r.entries)
                    }
                }.awaitAll()
            }
            expanding = false
            expandText = ""
            if (collected.isEmpty()) {
                info = "这 " + list.size + " 个仓库里没有可用的 json/xml 采集接口"
                return@launch
            }
            applyResult(SubParseResult(collected, 0, collected.size, "sites"), "全部仓库", "已展开 " + list.size + " 个仓库：")
        }
    }

    LaunchedEffect(Unit) {
        // 0.1.104：只对小清单自动测活；大清单改为手动「测活所选」，不再一进来就起几万个请求
        if (initial.kind == "sites" && initial.entries.isNotEmpty() && initial.entries.size <= AUTO_PROBE_MAX) startProbe(initial.entries)
    }

    // 首页批里全是无效行时先自动往后读，直到读到有效条目或到文件末尾
    LaunchedEffect(canPage, allDone, entries.size, loadingMore) {
        if (canPage && !allDone && !loadingMore && entries.isEmpty()) loadMore()
    }

    val nearEnd by remember {
        derivedStateOf {
            val last = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
            entries.isNotEmpty() && last >= entries.size - 6
        }
    }
    LaunchedEffect(nearEnd, canPage, allDone, loadingMore, entries.size) {
        if (nearEnd && canPage && !allDone && !loadingMore) loadMore()
    }

    BackHandler(enabled = true) {
        if (probing) stopProbe()
        onCancel()
    }

    val countText = prefix + "识别 " + total + " 条，已加载 " + entries.size + " 条，跳过 " + skippedCount + " 条" +
        (if (canPage && !allDone) "（下滑到底自动从文件里读下一批）" else "") +
        (parseErr?.let { "　" + it } ?: "") +
        (if (probeHint.isNotBlank()) "　" + probeHint else "")

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                if (probing) stopProbe()
                onCancel()
            }) { Text("返回") }
            Text(
                if (kind == "warehouse") "导入预览 · 仓库清单" else "导入预览" + (if (title.isNotBlank()) " · " + title else ""),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (kind == "sites") {
                TextButton(
                    enabled = sel.isNotEmpty(),
                    onClick = { onDone(entries.filter { sel.contains(it.api) && !existing.contains(VideoSourceStore.keyOf(it.api)) }) }
                ) { Text("导入所选(" + sel.size + ")") }
            }
        }
        Text(
            countText,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
        )
        if (info.isNotBlank()) {
            Text(
                info,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }

        if (kind == "warehouse") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !expanding && entries.isNotEmpty(), onClick = { expandAll() }) {
                    Text(if (expanding) "展开中…" else "展开全部（最多 30 个仓）")
                }
                if (expandText.isNotBlank()) {
                    Text(expandText, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
                itemsIndexed(entries) { _, e ->
                    Row(
                        Modifier.fillMaxWidth().clickable(enabled = !expanding) { expandOne(e) }.padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                e.name.ifBlank { VideoSourceStore.hostOf(e.api) },
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                e.api,
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Text("展开", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    }
                    HorizontalDivider()
                }
                if (canPage && !allDone) {
                    item {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            TextButton(enabled = !loadingMore, onClick = { loadMore() }) {
                                Text(if (loadingMore) "读取中…" else "继续加载（已加载 " + entries.size + " 条）")
                            }
                            Text(
                                "从文件流里往后续读，不会整份读进内存",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.outline
                            )
                        }
                    }
                }
                if (canPage && allDone && entries.isNotEmpty()) {
                    item {
                        Text(
                            "已读到文件末尾，共 " + entries.size + " 条",
                            style = MaterialTheme.typography.labelSmall,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                        )
                    }
                }
            }
            return@Column
        }

        // sites：快捷选择 + 测活进度
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = {
                sel = entries.filter { !existing.contains(VideoSourceStore.keyOf(it.api)) }.map { it.api }.toSet()
            }) { Text("全选") }
            TextButton(onClick = { sel = emptySet() }) { Text("全不选") }
            TextButton(enabled = !probing && probeState.isNotEmpty(), onClick = {
                sel = entries.filter { (probeState[it.api] ?: "").startsWith("✓") }.map { it.api }.toSet()
            }) { Text("仅选可用") }
            if (probing) {
                Text("测活 " + probeDone + "/" + probeTotal, style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                TextButton(onClick = { stopProbe() }) { Text("停止") }
            } else {
                Text(
                    if (probeState.isNotEmpty()) "已测 " + probeDone + "/" + probeTotal else "",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = entries.isNotEmpty(), onClick = {
                    val chosen = entries.filter { sel.contains(it.api) }
                    startProbe(if (chosen.isNotEmpty()) chosen else entries)
                }) { Text("测活所选") }
            }
        }

        LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = 16.dp)) {
            itemsIndexed(entries) { _, e ->
                val k = VideoSourceStore.keyOf(e.api)
                val exists = existing.contains(k)
                val on = sel.contains(e.api)
                val st = probeState[e.api] ?: "…"
                Row(
                    Modifier.fillMaxWidth()
                        .clickable(enabled = !exists) { sel = if (on) sel - e.api else sel + e.api }
                        .padding(horizontal = 16.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(if (exists) "✓" else if (on) "☑" else "☐")
                    Column(Modifier.weight(1f).padding(start = 8.dp)) {
                        Text(
                            e.name.ifBlank { VideoSourceStore.hostOf(e.api) },
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            e.api,
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    Text(
                        if (exists) "已在源列表" else st,
                        style = MaterialTheme.typography.labelSmall,
                        color = if (exists) MaterialTheme.colorScheme.outline
                        else if (st.startsWith("✗")) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                HorizontalDivider()
            }
            if (canPage && !allDone) {
                item {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        TextButton(enabled = !loadingMore, onClick = { loadMore() }) {
                            Text(if (loadingMore) "读取中…" else "继续加载（已加载 " + entries.size + " 条）")
                        }
                        Text(
                            "从文件流里往后续读，不会整份读进内存",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.outline
                        )
                    }
                }
            }
            if (canPage && allDone && entries.isNotEmpty()) {
                item {
                    Text(
                        "已读到文件末尾，共 " + entries.size + " 条",
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                    )
                }
            }
        }
    }
}
