/*
 * 学通导航 - 玩机博客页
 *
 * 顶部切换软件资讯站（果核剥壳 / 异星软件空间 / 绿软小站 / 自加 RSS），
 * 列表显示标题、日期与摘要，点条目用内置浏览器打开原文；右上角「订阅」可添加或删除自定义 RSS。
 * 页面底部注明：只做列表与跳转原文，不代下安装包。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yunx.app.data.blog.BlogApi
import com.yunx.app.data.blog.BlogItem
import com.yunx.app.ui.nav.WebViewActivity

@Composable
fun BlogScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var sources by remember { mutableStateOf(BlogApi.loadSources(ctx)) }
    var idx by remember { mutableStateOf(0) }
    var tick by remember { mutableStateOf(0) }
    var cache by remember { mutableStateOf<Map<String, List<BlogItem>>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }
    // 0.1.75：本地缓存提示 + 已读
    var cachedTs by remember { mutableStateOf(0L) }
    var fromCache by remember { mutableStateOf(false) }
    var forceRefresh by remember { mutableStateOf(false) }
    var read by remember { mutableStateOf(BlogApi.loadRead(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var newName by remember { mutableStateOf("") }
    var newUrl by remember { mutableStateOf("") }
    var addMsg by remember { mutableStateOf("") }

    BackHandler(enabled = true) {
        if (showAdd) showAdd = false else onBack()
    }

    if (showAdd) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showAdd = false }) { Text("返回") }
                Text(
                    "订阅管理",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "添加任意网站或博客的 RSS / Atom 订阅地址，列表只显示标题、日期和摘要，点开用内置浏览器看原文。",
                style = MaterialTheme.typography.bodySmall
            )
            OutlinedTextField(
                value = newName,
                onValueChange = { newName = it },
                singleLine = true,
                placeholder = { Text("名称（可留空）") },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            )
            OutlinedTextField(
                value = newUrl,
                onValueChange = { newUrl = it },
                singleLine = true,
                placeholder = { Text("RSS 地址，如 https://example.com/feed") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val u = newUrl.trim()
                    if (!u.startsWith("http://") && !u.startsWith("https://")) {
                        addMsg = "地址要以 http:// 或 https:// 开头"
                        return@TextButton
                    }
                    if (BlogApi.addCustom(ctx, newName, u)) {
                        sources = BlogApi.loadSources(ctx)
                        addMsg = "已添加，共 ${sources.size} 个源"
                        newName = ""
                        newUrl = ""
                    } else {
                        addMsg = "这个地址已经订阅过了"
                    }
                }) { Text("添加") }
                if (addMsg.isNotBlank()) {
                    Text(addMsg, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 8.dp))
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            Text("已订阅的自定义源", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            val custom = sources.filter { !it.builtin }
            if (custom.isEmpty()) {
                Text("还没有自定义源。", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp))
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(custom, key = { it.id }) { s ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(s.name, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                s.url,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        TextButton(onClick = {
                            BlogApi.removeCustom(ctx, s.id)
                            sources = BlogApi.loadSources(ctx)
                            if (idx >= sources.size) idx = (sources.size - 1).coerceAtLeast(0)
                        }) { Text("删除") }
                    }
                    HorizontalDivider()
                }
            }
        }
        return
    }

    val cur = sources.getOrNull(idx.coerceIn(0, (sources.size - 1).coerceAtLeast(0)))
    val list = cur?.let { cache[it.id] }

    LaunchedEffect(cur?.id, tick) {
        val c = cur ?: return@LaunchedEffect
        // 先把本地缓存秒显示出来（没有内存态时读磁盘），再去联网比对更新
        if (cache[c.id] == null) {
            val ci = BlogApi.cachedItems(ctx, c.id)
            if (ci != null) {
                cache = cache + (c.id to ci)
                cachedTs = BlogApi.cachedTs(ctx, c.id)
                fromCache = true
            }
        }
        loading = true
        err = ""
        val res = BlogApi.fetch(ctx, c, force = forceRefresh)
        forceRefresh = false
        if (res == null) {
            err = "「${c.name}」加载失败：站点连不上、改版了，或这个 RSS 地址不是有效订阅源"
            fromCache = cache[c.id] != null
            cachedTs = BlogApi.cachedTs(ctx, c.id)
        } else {
            cache = cache + (c.id to res.items)
            fromCache = res.fromCache
            cachedTs = res.ts
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "玩机博客",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { forceRefresh = true; tick++ }) { Text("刷新") }
            TextButton(onClick = { showAdd = true; addMsg = "" }) { Text("订阅") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            sources.forEachIndexed { i, s ->
                FilterChip(
                    selected = i == idx,
                    onClick = { idx = i },
                    label = { Text(s.name) }
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                "内容来自第三方软件博客，本页只列标题与摘要，点开用内置浏览器看原文，应用不代下任何安装包。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = {
                val links = list?.map { it.link } ?: emptyList()
                if (links.isNotEmpty()) read = BlogApi.markRead(ctx, links)
            }) { Text("全部已读") }
        }
        if (fromCache && list != null && cachedTs > 0) {
            Text(
                if (loading) "正在检查更新，先显示本地缓存（" + fmtCacheTime(cachedTs) + "）"
                else "显示的是本地缓存（" + fmtCacheTime(cachedTs) + "），点右上角刷新可重新拉取",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        if (loading && list == null) {
            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        if (err.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { tick++ }) { Text("重试") }
            }
        }
        if (list != null) {
            LazyColumn(Modifier.fillMaxSize()) {
                items(list) { it ->
                    val isRead = it.link in read
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clickable {
                                read = BlogApi.markRead(ctx, listOf(it.link))
                                openBlogWeb(ctx, it.link)
                            }
                            .padding(horizontal = 16.dp, vertical = 10.dp)
                    ) {
                        Text(
                            it.title,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = if (isRead) FontWeight.Normal else FontWeight.Medium,
                            color = if (isRead) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                        val meta = buildList {
                            if (it.date.isNotBlank()) add(it.date)
                            add(cur?.name.orEmpty())
                            if (isRead) add("已读")
                        }.joinToString(" · ")
                        Text(
                            meta,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                        if (it.desc.isNotBlank()) {
                            Text(
                                it.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.padding(top = 2.dp)
                            )
                        }
                        HorizontalDivider(Modifier.padding(top = 8.dp))
                    }
                }
            }
        }
    }
}

private fun fmtCacheTime(ts: Long): String {
    val c = java.util.Calendar.getInstance()
    c.timeInMillis = ts
    return String.format(
        "%02d-%02d %02d:%02d",
        c.get(java.util.Calendar.MONTH) + 1,
        c.get(java.util.Calendar.DAY_OF_MONTH),
        c.get(java.util.Calendar.HOUR_OF_DAY),
        c.get(java.util.Calendar.MINUTE)
    )
}

private fun openBlogWeb(ctx: Context, url: String) {
    if (url.isBlank()) return
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, url)
        putExtra(WebViewActivity.EXTRA_NAME, "玩机博客")
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, "")
        putExtra(WebViewActivity.EXTRA_DESC, "软件资讯")
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
