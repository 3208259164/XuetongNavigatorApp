/*
 * 学通导航 - 书库页
 * 数据来自 assets/data/books.json（包内快照，可由站点 data/ 远程更新）。
 * 搜索匹配书名、作者、标签与简介，与网站书库页同一套口径。
 */

package com.yunx.app.ui.nav

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import org.json.JSONObject

/** 书目条目 */
data class BookItem(
    val id: String,
    val title: String,
    val author: String,
    val group: String,
    val tag: String,
    val fmt: String,
    val url: String,
    val count: Int,
    val desc: String
)

private fun loadBooks(ctx: Context): Pair<List<String>, List<BookItem>> {
    val raw = NavStore.assetText(ctx, "books.json")
    if (raw.isBlank()) return emptyList<String>() to emptyList()
    val o = JSONObject(raw)
    // 部分书目只存相对路径（例如 /chinese/marx-engels/01/index.htm），
    // 打开前用数据里的 mirror 拼成完整地址；镜像换了只改 books.json 一处。
    val mirror = o.optString("mirror").ifBlank { "https://marxists.org.cn.incn.me" }
    val groups = ArrayList<String>()
    o.optJSONArray("groups")?.let { a ->
        for (i in 0 until a.length()) {
            val g = a.optJSONObject(i) ?: continue
            val n = g.optString("name")
            if (n.isNotBlank()) groups.add(n)
        }
    }
    val books = ArrayList<BookItem>()
    o.optJSONArray("books")?.let { a ->
        for (i in 0 until a.length()) {
            val b = a.optJSONObject(i) ?: continue
            books.add(
                BookItem(
                    id = b.optString("id"),
                    title = b.optString("title"),
                    author = b.optString("author"),
                    group = b.optString("group"),
                    tag = b.optString("tag"),
                    fmt = b.optString("fmt"),
                    url = b.optString("url").let { u -> if (u.startsWith("/")) mirror + u else u },
                    count = b.optInt("count", 0),
                    desc = b.optString("desc")
                )
            )
        }
    }
    return groups to books
}

@Composable
fun NavLibrary(onBack: () -> Unit, initialQuery: String = "") {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    val (groups, books) = remember { loadBooks(ctx) }
    // 默认停在「全部」：理论文库与电影只在全部里出现，分组标签不带它们
    var group by remember { mutableStateOf("全部") }
    // 从导航页全局搜索点进来时，带着关键词直接过滤
    var q by remember { mutableStateOf(initialQuery) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            // 有关键词时跨分组搜索，与网站书库页一致
            val shown = remember(group, books, q) {
                val kw = q.trim()
                when {
                    kw.isNotEmpty() -> books.filter {
                        it.title.contains(kw, true) || it.author.contains(kw, true) ||
                            it.tag.contains(kw, true) || it.desc.contains(kw, true)
                    }
                    group == "全部" || group.isBlank() -> books
                    else -> books.filter { it.group == group }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "书库",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    if (q.isNotBlank()) "找到 ${shown.size} 部" else "共 ${books.size} 部",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                for (g in listOf("全部") + groups) {
                    FilterChip(
                        selected = group == g,
                        onClick = { group = g },
                        label = { Text(g, maxLines = 1) }
                    )
                }
            }

            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                placeholder = { Text("搜书名、作者或简介") },
                singleLine = true,
                trailingIcon = {
                    if (q.isNotEmpty()) {
                        TextButton(onClick = { q = "" }) { Text("清除") }
                    }
                }
            )

            HorizontalDivider(Modifier.padding(top = 2.dp))


            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 28.dp)
            ) {
                if (shown.isEmpty()) {
                    item {
                        Text(
                            "没有匹配的书目",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 24.dp)
                        )
                    }
                }
                items(shown, key = { it.id }) { b ->
                    BookRow(b) { url ->
                        if (b.fmt == "视频") {
                            // 视频交系统：装了哔哩哔哩直接进 App 播放，没装走浏览器
                            val ok = runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                            }.isSuccess
                            if (!ok) runCatching {
                                ctx.startActivity(
                                    Intent(ctx, WebViewActivity::class.java)
                                        .putExtra(WebViewActivity.EXTRA_URL, url)
                                        .putExtra(WebViewActivity.EXTRA_NAME, b.title)
                                )
                            }
                        } else if (b.fmt == "pdf") {
                            // PDF 交给系统打开：由浏览器或手机里的 PDF 应用自己下载与显示，
                            // 能中途取消，不占 App 的流量与存储。
                            // 想在应用内看，详情页有「下载到本地看」按钮。
                            val ok = runCatching {
                                ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(url)))
                            }.isSuccess
                            if (!ok) runCatching {
                                ctx.startActivity(
                                    Intent(ctx, WebViewActivity::class.java)
                                        .putExtra(WebViewActivity.EXTRA_URL, url)
                                        .putExtra(WebViewActivity.EXTRA_NAME, b.title)
                                        .putExtra(WebViewActivity.EXTRA_CAT, b.group)
                                        .putExtra(WebViewActivity.EXTRA_SUB, b.tag)
                                        .putExtra(WebViewActivity.EXTRA_DESC, b.desc)
                                )
                            }
                        } else {
                            runCatching {
                                ctx.startActivity(
                                    Intent(ctx, WebViewActivity::class.java)
                                        .putExtra(WebViewActivity.EXTRA_URL, url)
                                        .putExtra(WebViewActivity.EXTRA_NAME, b.title)
                                        .putExtra(WebViewActivity.EXTRA_CAT, b.group)
                                        .putExtra(WebViewActivity.EXTRA_SUB, b.tag)
                                        .putExtra(WebViewActivity.EXTRA_DESC, b.desc)
                                )
                            }
                        }
                    }
                    HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f),
                        modifier = Modifier.padding(start = 16.dp)
                    )
                }
                item {
                    Text(
                        text = "经典原著来自 marxism.forum；网盘文库 73 个资料夹约 340 本书目；电影 32 部为哔哩哔哩直链，点开即看。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun BookRow(b: BookItem, onOpen: (String) -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { if (b.url.isNotBlank()) onOpen(b.url) }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                text = b.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val meta = buildString {
                if (b.author.isNotBlank()) append(b.author)
                if (b.tag.isNotBlank()) { if (isNotEmpty()) append(" · "); append(b.tag) }
                if (b.fmt == "folder" && b.count > 0) {
                    if (isNotEmpty()) append(" · ")
                    append("含 ").append(b.count).append(" 本")
                }
            }
            if (meta.isNotBlank()) {
                Text(
                    meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            if (b.desc.isNotBlank()) {
                Text(
                    b.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            text = when (b.fmt) {
                "pdf" -> "PDF"
                "folder" -> "网盘"
                "视频" -> "视频"
                else -> "网页"
            },
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
}
