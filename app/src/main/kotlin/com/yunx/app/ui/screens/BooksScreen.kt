/*
 * 学通导航 - 公版电子书检索页（0.1.79）
 *
 * 顶部搜索框 + 源筛选（全部 / 古腾堡 / 维基文库）；
 * 结果两条来源合并显示，每条给「阅读纯文本」（古腾堡有 txt 时，走内置文本阅读页）
 * 与「网页版 / 打开原文」（内置浏览器）。只做检索与跳转，不代存书。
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
import com.yunx.app.ui.nav.WebViewActivity
import com.yunx.app.ui.preview.PreviewLauncher
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch

private const val BOOK_SRC_ALL = "all"

@Composable
fun BooksScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var src by remember { mutableStateOf(BOOK_SRC_ALL) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    var hits by remember { mutableStateOf<List<BookHit>>(emptyList()) }

    BackHandler(enabled = true) { onBack() }

    val runSearch: () -> Unit = {
        val kw = q.trim()
        if (kw.isEmpty()) {
            err = "先输入书名或作者"
        } else if (!loading) {
            val pick = src
            loading = true
            searched = true
            err = ""
            hits = emptyList()
            scope.launch {
                val wantG = pick == BOOK_SRC_ALL || pick == BookApi.SRC_GUTENBERG
                val wantW = pick == BOOK_SRC_ALL || pick == BookApi.SRC_WIKISOURCE
                val pair = coroutineScope {
                    val a = if (wantG) async { BookApi.searchGutendex(kw) } else null
                    val b = if (wantW) async { BookApi.searchWikisource(kw) } else null
                    (a?.await()) to (b?.await())
                }
                val g = pair.first
                val w = pair.second
                val all = ArrayList<BookHit>()
                val fails = ArrayList<String>()
                if (wantG) {
                    if (g == null) fails.add("古腾堡（国外站，可能超时，稍后再试）") else all.addAll(g)
                }
                if (wantW) {
                    if (w == null) fails.add("维基文库") else all.addAll(w)
                }
                hits = all
                err = if (fails.isNotEmpty()) {
                    if (all.isEmpty()) fails.joinToString("、") + " 查询失败，稍后再试"
                    else fails.joinToString("、") + " 查询失败，下面只列了另一个源的结果"
                } else ""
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
                placeholder = { Text("书名或作者，如 红楼梦 / Austen") },
                shape = RoundedCornerShape(12.dp)
            )
            TextButton(enabled = !loading, onClick = { runSearch() }) { Text("搜索") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            val opts = listOf(
                BOOK_SRC_ALL to "全部",
                BookApi.SRC_GUTENBERG to "古腾堡",
                BookApi.SRC_WIKISOURCE to "维基文库"
            )
            opts.forEach { (k, label) ->
                FilterChip(
                    selected = src == k,
                    onClick = { src = k },
                    label = { Text(label) }
                )
            }
        }
        Text(
            "古腾堡计划经 Gutendex 接口检索，以英文公版书为主、也有数百本中文，能拿到 txt 时可在本页直接阅读（只取前 512KB）；中文维基文库搜中文公版古籍与文献，点开用内置浏览器。内容版权状态以各站标注为准，本页只做检索与跳转。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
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
