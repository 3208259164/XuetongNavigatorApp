/*
 * 学通导航 - 公版电子书检索页（0.1.79 上线，0.1.80 扩充）
 *
 * 书源：古腾堡（Gutendex）、中文维基文库（这两个是海外站，进页面先探测可达性，不通就标灰跳过）、
 * 书格（shuge.org，国内可直连）、中文马克思主义文库镜像（marxists.org.cn.incn.me，国内可直连）、
 *
 * 结果卡片显示标题/作者/来源，点「阅读纯文本」（古腾堡有 txt 时）走内置文本阅读页，
 * 其余点「打开原文 / 网页版」用内置浏览器（与 WebView 共用 cookie）。
 */

package com.yunx.app.ui.screens

import android.annotation.SuppressLint
import android.webkit.WebView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.yunx.app.data.book.BookApi
import com.yunx.app.data.book.BookHit
import com.yunx.app.data.plugin.ModuleRunner
import com.yunx.app.ui.preview.PreviewLauncher
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val BOOK_SRC_ALL = "all"

/** 内置书源：[overseas]=true 的进页面先探测，不通就标灰跳过 */
private data class BuiltinBookSource(val id: String, val label: String, val overseas: Boolean = false)

private val BUILTIN_SOURCES = listOf(
    BuiltinBookSource(BookApi.SRC_GUTENBERG, "古腾堡", true),
    BuiltinBookSource(BookApi.SRC_WIKISOURCE, "维基文库", true),
    BuiltinBookSource(BookApi.SRC_SHUGE, "书格"),
    BuiltinBookSource(BookApi.SRC_MARXISTS, "马列文库")
)

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun BooksScreen(onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val ctx = LocalContext.current
    val moduleRunner = remember { ModuleRunner(ctx) }
    var q by remember { mutableStateOf("") }
    var src by remember { mutableStateOf(BOOK_SRC_ALL) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<BookHit>>(emptyList()) }
    // 探测结果：不可达的源 id 集合（只对海外源探测）
    var down by remember { mutableStateOf<Set<String>>(emptySet()) }
    var probing by remember { mutableStateOf(true) }
    // 0.1.82：全屏浏览器（打开结果原文用，无 WebViewActivity 的底部盖板）
    var webUrl by remember { mutableStateOf<String?>(null) }
    // 0.1.88：模块插件的下载候选（标题 到 名称/地址列表）
    var modDl by remember { mutableStateOf<Pair<String, List<Pair<String, String>>>?>(null) }

    BackHandler(enabled = true) { onBack() }

    // 进页面探测两个海外源（8 秒超时，互不阻塞）
    LaunchedEffect(Unit) {
        val d = coroutineScope {
            val g = async { BookApi.probe("https://gutendex.com/books/?page=1") }
            val w = async { BookApi.probe("https://zh.wikisource.org/w/api.php?action=query&meta=siteinfo&format=json") }
            val s = mutableSetOf<String>()
            if (!g.await()) s.add(BookApi.SRC_GUTENBERG)
            if (!w.await()) s.add(BookApi.SRC_WIKISOURCE)
            s
        }
        down = d
        probing = false
        if (src in d) src = BOOK_SRC_ALL
    }

    val wu = webUrl
    if (wu != null) {
        FullWebScreen(url = wu, onClose = { webUrl = null })
        return
    }

    val runSearch: () -> Unit = {
        val kw = q.trim()
        val pick = src
        val downNow = down
        if (kw.isEmpty()) {
            err = "先输入书名或作者"
            note = ""
        } else if (!loading) {
            loading = true
            searched = true
            err = ""
            note = ""
            hits = emptyList()
            scope.launch {
                fun want(id: String): Boolean = (pick == BOOK_SRC_ALL || pick == id) && id !in downNow
                val skipped = ArrayList<String>()
                if (pick == BOOK_SRC_ALL) {
                    if (BookApi.SRC_GUTENBERG in downNow) skipped.add("古腾堡")
                    if (BookApi.SRC_WIKISOURCE in downNow) skipped.add("维基文库")
                }
                val results: List<Pair<String, List<BookHit>?>> = coroutineScope {
                    val tasks = ArrayList<Pair<Deferred<List<BookHit>?>, String>>()
                    fun add(name: String, id: String, block: suspend () -> List<BookHit>?) {
                        if (want(id)) tasks.add(async { block() } to name)
                    }
                    add("古腾堡", BookApi.SRC_GUTENBERG) { BookApi.searchGutendex(kw) }
                    add("维基文库", BookApi.SRC_WIKISOURCE) { BookApi.searchWikisource(kw) }
                    add("书格", BookApi.SRC_SHUGE) { BookApi.searchShuge(kw) }
                    add("马列文库", BookApi.SRC_MARXISTS) { BookApi.searchMarxists(kw) }
                    tasks.map { (d, name) -> name to d.await() }
                }
                val all = ArrayList<BookHit>()
                val fails = ArrayList<String>()
                results.forEach { (name, r) ->
                    if (r == null) fails.add(name) else all.addAll(r)
                }
                // 0.1.88：模块插件（写 window.NAVPLUGIN 的）作为数据源一起搜
                val modHits = if (pick == BOOK_SRC_ALL) {
                    runCatching { moduleRunner.search(kw) }.getOrDefault(emptyList())
                } else emptyList()
                all.addAll(modHits)
                hits = all
                err = if (fails.isNotEmpty()) fails.joinToString("、") + " 查询失败" else ""
                note = buildList {
                    if (skipped.isNotEmpty()) add("已跳过当前网络不可达的源：" + skipped.joinToString("、") + "（需要科学上网）")
                    if (pick in downNow) add("这个源当前网络不可达，需要科学上网")
                }.joinToString("；")
                loading = false
            }
        }
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "公版电子书",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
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
                placeholder = { Text("书名或作者，如 红楼梦 / 马列 / 论语") },
                shape = RoundedCornerShape(12.dp)
            )
            TextButton(enabled = !loading, onClick = { runSearch() }) { Text("搜索") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FilterChip(selected = src == BOOK_SRC_ALL, onClick = { src = BOOK_SRC_ALL }, label = { Text("全部") })
            BUILTIN_SOURCES.forEach { s ->
                val off = s.id in down
                FilterChip(
                    selected = src == s.id,
                    onClick = { src = s.id },
                    label = { Text(s.label + if (off) " · 不可达" else "") }
                )
            }
        }
        Text(
            if (probing) "正在检测海外源（古腾堡 / 维基文库）是否可达…"
            else "古腾堡与维基文库是海外站，当前网络不通时会自动跳过（标 不可达）；书格、马列文库为国内可直连源。点结果卡片的 打开原文 / 网页版 用内置浏览器，带站点登录态的页面里已装的 JS 插件也会生效。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        if (note.isNotBlank()) {
            Text(
                note,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        if (err.isNotBlank()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { runSearch() }) { Text("重试") }
            }
        }
        if (searched && !loading && err.isBlank() && hits.isEmpty()) {
            Text(
                "没有查到「${q.trim()}」。换个关键词试试，或切到另一个源单独搜。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )
        }
        if (hits.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(hits) { b ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                b.title,
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                b.sourceName,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(start = 8.dp)
                            )
                        }
                        if (b.meta.isNotBlank()) {
                            Text(
                                b.meta,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        if (b.snippet.isNotBlank()) {
                            Text(
                                b.snippet,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        Row {
                            if (b.readUrl.isNotBlank()) {
                                TextButton(onClick = {
                                    PreviewLauncher.openText(b.readUrl, b.fileName.ifBlank { "book.txt" }, emptyMap(), b.title)
                                }) { Text("阅读纯文本") }
                            }
                            if (b.openUrl.isNotBlank()) {
                                TextButton(onClick = { webUrl = b.openUrl }) {
                                    Text(if (b.readUrl.isNotBlank()) "网页版" else "打开原文")
                                }
                            }
                            if (b.source.startsWith(ModuleRunner.PREFIX)) {
                                TextButton(onClick = {
                                    scope.launch {
                                        val files = runCatching {
                                            moduleRunner.detail(ModuleRunner.moduleIdOf(b.source), b.openUrl)
                                        }.getOrDefault(emptyList())
                                        if (files.isEmpty()) {
                                            note = "这个模块没给下载地址，可点 网页版 自己下"
                                        } else {
                                            modDl = b.title to files
                                        }
                                    }
                                }) { Text("下载") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        // 0.1.88：模块插件运行器（1dp 高、不可见；只跑写了 window.NAVPLUGIN 的插件）
        Box(Modifier.fillMaxWidth().height(1.dp)) {
            AndroidView(
                factory = { c ->
                    WebView(c).also { w ->
                        w.settings.javaScriptEnabled = true
                        w.settings.domStorageEnabled = true
                        moduleRunner.attach(w)
                    }
                },
                modifier = Modifier.fillMaxSize()
            )
        }
    }

    val dl = modDl
    if (dl != null) {
        AlertDialog(
            onDismissRequest = { modDl = null },
            title = { Text(dl.first) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    dl.second.forEach { pair ->
                        TextButton(onClick = {
                            val name = pair.first
                            val url = pair.second
                            modDl = null
                            scope.launch {
                                note = "开始下载 " + name + " …"
                                val ok = runCatching { moduleRunner.download(url, name) }.getOrDefault(false)
                                note = if (ok) "已下载 " + name + "（在系统下载目录）" else "下载失败：" + name
                            }
                        }) { Text(pair.first, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { modDl = null }) { Text("取消") } }
        )
    }
}
