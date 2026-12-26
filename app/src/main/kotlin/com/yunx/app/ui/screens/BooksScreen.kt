/*
 * 学通导航 - 公版电子书检索页（0.1.79 上线，0.1.80 扩充）
 *
 * 书源：古腾堡（Gutendex）、中文维基文库（这两个是海外站，进页面先探测可达性，不通就标灰跳过）、
 * 书格（shuge.org，国内可直连）、中文马克思主义文库镜像（marxists.org.cn.incn.me，国内可直连）、
 * 以及用户在「书源」里自建的自定义书源（可带「账号 → 自建站点登录」的 cookie）。
 *
 * 结果卡片显示标题/作者/来源，点「阅读纯文本」（古腾堡有 txt 时）走内置文本阅读页，
 * 其余点「打开原文 / 网页版」用内置浏览器（与 WebView 共用 cookie）。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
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
import com.yunx.app.data.book.BookApi
import com.yunx.app.data.book.BookHit
import com.yunx.app.data.book.CustomBookSourceStore
import com.yunx.app.data.book.SiteAuthStore
import com.yunx.app.ui.nav.WebViewActivity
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

@Composable
fun BooksScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var src by remember { mutableStateOf(BOOK_SRC_ALL) }
    var customs by remember { mutableStateOf(CustomBookSourceStore.load(ctx)) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var note by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<BookHit>>(emptyList()) }
    // 探测结果：不可达的源 id 集合（只对海外源探测）
    var down by remember { mutableStateOf<Set<String>>(emptySet()) }
    var probing by remember { mutableStateOf(true) }
    var showSources by remember { mutableStateOf(false) }

    BackHandler(enabled = true) { if (showSources) showSources = false else onBack() }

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

    if (showSources) {
        BookSourceScreen(onBack = {
            showSources = false
            customs = CustomBookSourceStore.load(ctx)
        })
        return
    }

    val runSearch: () -> Unit = {
        val kw = q.trim()
        val pick = src
        val downNow = down
        val customNow = customs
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
                    customNow.filter { want(it.id) }.forEach { s ->
                        tasks.add(
                            async { BookApi.searchCustom(s, kw, 1, SiteAuthStore.cookieFor(ctx, s.siteId)) } to s.name
                        )
                    }
                    tasks.map { (d, name) -> name to d.await() }
                }
                val all = ArrayList<BookHit>()
                val fails = ArrayList<String>()
                results.forEach { (name, r) ->
                    if (r == null) fails.add(name) else all.addAll(r)
                }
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
            TextButton(onClick = { showSources = true }) { Text(if (customs.isEmpty()) "书源" else "书源 ${customs.size}") }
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
            customs.forEach { c ->
                FilterChip(
                    selected = src == c.id,
                    onClick = { src = c.id },
                    label = { Text(c.name) }
                )
            }
        }
        Text(
            if (probing) "正在检测海外源（古腾堡 / 维基文库）是否可达…"
            else "古腾堡与维基文库是海外站，当前网络不通时会自动跳过（标「不可达」）；书格、马列文库为国内可直连源；自定义书源在「书源」里添加。点结果卡片的「打开原文 / 网页版」用内置浏览器，会带着你登录过的站点 cookie。",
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
                                TextButton(onClick = { openBookWeb(ctx, b.openUrl, b.sourceName) }) {
                                    Text(if (b.readUrl.isNotBlank()) "网页版" else "打开原文")
                                }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

private fun openBookWeb(ctx: Context, url: String, from: String) {
    if (url.isBlank()) return
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, url)
        putExtra(WebViewActivity.EXTRA_NAME, "公版电子书")
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, from)
        putExtra(WebViewActivity.EXTRA_DESC, "电子书检索")
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
