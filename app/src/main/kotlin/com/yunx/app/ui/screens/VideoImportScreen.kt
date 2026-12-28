/*
 * 学通导航 - 影视接口订阅导入预览页（0.1.100）
 *
 * 从文件 / 订阅链接 / 剪贴板 / 粘贴解析出来的清单：
 *   - kind = warehouse（TVBox 多仓：{"urls":[...]} 或一行一个地址）：先列仓库，点条目或「展开全部」进入下一层
 *   - kind = sites（采集接口）：LazyColumn 列表，勾选 + 并发测活（可停止）+ 已存在标记，确认后导入
 *
 * 列表用 LazyColumn 虚拟化，几百条也能顺畅滚动；测活 4 路并发、逐条回填、可随时停止。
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
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import com.yunx.app.data.video.VideoParsers
import com.yunx.app.data.video.VideoSourceStore
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

@Composable
fun VideoImportScreen(
    initial: SubParseResult,
    existing: Set<String>,
    onDone: (List<SubEntry>) -> Unit,
    onCancel: () -> Unit
) {
    val scope = rememberCoroutineScope()
    var kind by remember { mutableStateOf(initial.kind) }
    var entries by remember { mutableStateOf(initial.entries) }
    var info by remember { mutableStateOf("识别 ${initial.total} 条，可用 ${initial.entries.size} 条，跳过 ${initial.skipped} 条" + if (initial.truncated) "（超过 " + VideoParsers.MAX_SUB_ENTRIES + " 条上限，只保留前 " + initial.entries.size + " 条）" else "") }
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
        val my = probeToken + 1
        probeToken = my
        probeDone = 0
        probeTotal = list.size
        probing = true
        list.forEach { if (!probeState.containsKey(it.api)) probeState[it.api] = "…" }
        scope.launch {
            val sem = Semaphore(4)
            coroutineScope {
                list.map { e ->
                    async {
                        if (probeToken != my) return@async
                        val r = sem.withPermit { VideoSourceStore.check(VideoSource("p", e.name, e.api)) }
                        if (probeToken == my) {
                            probeState[e.api] = if (r.first) "✓ " + r.second + "ms" else "✗ 不可用"
                            probeDone += 1
                        }
                    }
                }.awaitAll()
            }
            if (probeToken == my) probing = false
        }
    }

    fun stopProbe() {
        probeToken += 1
        probing = false
    }

    fun applyResult(res: SubParseResult, srcTitle: String, prefix: String) {
        kind = res.kind
        entries = res.entries
        title = srcTitle
        sel = res.entries.filter { !existing.contains(VideoSourceStore.keyOf(it.api)) }.map { it.api }.toSet()
        probeState.clear()
        info = prefix + "识别 " + res.total + " 条，可用 " + res.entries.size + " 条，跳过 " + res.skipped + " 条" + if (res.truncated) "（超过 " + VideoParsers.MAX_SUB_ENTRIES + " 条上限，只保留前 " + res.entries.size + " 条）" else ""
        if (res.kind == "sites" && res.entries.isNotEmpty()) startProbe(res.entries)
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
                entries = res.entries
                sel = emptySet()
                probeState.clear()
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
        if (initial.kind == "sites" && initial.entries.isNotEmpty()) startProbe(initial.entries)
    }

    BackHandler(enabled = true) {
        if (probing) stopProbe()
        onCancel()
    }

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
            info,
            style = MaterialTheme.typography.bodySmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
        )

        if (kind == "warehouse") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !expanding && entries.isNotEmpty(), onClick = { expandAll() }) {
                    Text(if (expanding) "展开中…" else "展开全部（最多 30 个仓）")
                }
                if (expandText.isNotBlank()) {
                    Text(expandText, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
                items(entries, key = { it.api }) { e ->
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
                    if (probeState.isNotEmpty()) "测活完成" else "",
                    style = MaterialTheme.typography.labelSmall,
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = entries.isNotEmpty(), onClick = { startProbe(entries) }) { Text("重新测活") }
            }
        }

        LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 16.dp)) {
            items(entries, key = { it.api }) { e ->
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
        }
    }
}
