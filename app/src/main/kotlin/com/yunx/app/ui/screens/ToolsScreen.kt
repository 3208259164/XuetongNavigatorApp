/*
 * 学通导航 - 工具页（GitHub 工具商店 / OpenAPK / 影视聚合）
 *
 * GitHub 工具商店：目录与搜索来自 Komi Store 公开接口（api.github-store.org），
 * APK 下载链接取 GitHub Releases，下载安装走 App 的下载器（完成后自动拉起安装器）。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.yunx.app.data.network.GitHubApi
import com.yunx.app.data.plugin.PluginStore
import com.yunx.app.data.network.GitHubAsset
import com.yunx.app.data.network.GitHubTokenStore
import com.yunx.app.data.network.KomiStoreApi
import com.yunx.app.ui.nav.WebViewActivity
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun ToolsScreen(
    scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior,
    onInstallApk: (url: String, fileName: String) -> Unit = { _, _ -> },
    onDownloadMedia: (url: String, fileName: String, headers: Map<String, String>) -> Unit = { _, _, _ -> }
) {
    val ctx = LocalContext.current
    var showStore by remember { mutableStateOf(false) }
    var showOpenApk by remember { mutableStateOf(false) }
    var showVideo by remember { mutableStateOf(false) }
    var showHot by remember { mutableStateOf(false) }
    var showBlog by remember { mutableStateOf(false) }
    var showRec by remember { mutableStateOf(false) }
    var showBook by remember { mutableStateOf(false) }
    var showPlugins by remember { mutableStateOf(false) }
    var showVideoList by remember { mutableStateOf(false) }
    if (showStore) {
        BackHandler(enabled = true) { showStore = false }
        GitHubStoreScreen(onBack = { showStore = false }, onInstallApk = onInstallApk)
        return
    }
    if (showOpenApk) {
        OpenApkScreen(onBack = { showOpenApk = false })
        return
    }
    if (showVideo) {
        BackHandler(enabled = true) { showVideo = false }
        VideoScreen(onBack = { showVideo = false }, onDownloadMedia = onDownloadMedia)
        return
    }
    if (showHot) {
        HotListScreen(onBack = { showHot = false })
        return
    }
    if (showBlog) {
        BlogScreen(onBack = { showBlog = false })
        return
    }
    if (showRec) {
        BackHandler(enabled = true) { showRec = false }
        RecAppsScreen(onBack = { showRec = false }, onInstallApk = onInstallApk)
        return
    }
    if (showBook) {
        BackHandler(enabled = true) { showBook = false }
        BooksScreen(onBack = { showBook = false })
        return
    }
    if (showVideoList) {
        BackHandler(enabled = true) { showVideoList = false }
        VideoListScreen(onBack = { showVideoList = false }, onDownloadMedia = onDownloadMedia)
        return
    }
    if (showPlugins) {
        BackHandler(enabled = true) { showPlugins = false }
        PluginsScreen(onBack = { showPlugins = false })
        return
    }
    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(12.dp)
            ) {
                item { ToolGroupTitle("应用商店") }
                item {
                    ToolCard(
                        title = "GitHub 工具商店",
                        desc = "聚合 GitHub 上带安装包的开源安卓应用：榜单、搜索、看简介、一键下载并自动拉起安装器。",
                        badge = "已内置"
                    ) { showStore = true }
                }
                item {
                    ToolCard(
                        title = "OpenAPK",
                        desc = "openapk.net 的开源安卓应用：内置最新上架列表（来自官方 RSS，带图标与简介），点条目用内置浏览器打开详情页下载 APK。",
                        badge = "已内置"
                    ) { showOpenApk = true }
                }
                item {
                    ToolCard(
                        title = "推荐软件",
                        desc = "精选 5 款开源/独立应用：Olib 电子书、Neo Store、F-Droid、Conversations、小企鹅输入法；版本实时解析，点一下直接下载并自动拉起安装器。",
                        badge = "已内置"
                    ) { showRec = true }
                }
                item { ToolGroupTitle("影视") }
                item {
                    ToolCard(
                        title = "影视聚合",
                        desc = "进页即自动加载最新片单（海报网格、分类筛选、下滑翻页），多源并发搜索、多线路切换、选集内置播放；包内已内置 8 个源，支持订阅更新、批量粘贴与手动添加。",
                        badge = "已内置"
                    ) { showVideo = true }
                }
                item {
                    ToolCard(
                        title = "视频清单",
                        desc = "导入 CSV / M3U 视频清单：一行一条视频（标题、播放页或直链、封面、时长、分组），存在单独的清单表里，不当成影视源。支持搜索、分组筛选、分页浏览、长按删除；点条目播放时自动解析播放页拿直链，解析失败改用内置网页播放。",
                        badge = "新"
                    ) { showVideoList = true }
                }
                item { ToolGroupTitle("热榜") }
                item {
                    ToolCard(
                        title = "聚合热榜",
                        desc = "一个页面看全网热搜：微博、知乎、哔哩哔哩、百度、今日头条、抖音、贴吧，榜首大卡 TOP3 卡片，点条目用内置浏览器打开。",
                        badge = "已内置"
                    ) { showHot = true }
                }
                item { ToolGroupTitle("博客") }
                item {
                    ToolCard(
                        title = "玩机博客",
                        desc = "软件资讯站聚合：果核剥壳、异星软件空间、绿软小站，标题摘要日期一页看；可自加 RSS 订阅，点条目用内置浏览器看原文，不代下安装包。",
                        badge = "已内置"
                    ) { showBlog = true }
                }
                item { ToolGroupTitle("扩展") }
                item {
                    val pluginCount = PluginStore.load(ctx).size
                    ToolCard(
                        title = "JS 插件",
                        desc = "油猴（UserScript）格式：从 ScriptCat / GreasyFork 商店装、导入本地脚本或粘贴脚本；按 @match 注入 App 内打开的网页，提供 GM_getValue、GM_xmlhttpRequest（自动带站点 Cookie）、GM_download 等接口。",
                        badge = if (pluginCount > 0) "已装 " + pluginCount + " 个" else "已内置"
                    ) { showPlugins = true }
                }
                item { ToolGroupTitle("电子书") }
                item {
                    ToolCard(
                        title = "公版电子书",
                        desc = "搜古腾堡计划（Gutendex 接口，英文公版书为主，也有数百本中文）与中文维基文库（公版古籍与文献）；古腾堡有 txt 的可在内置阅读页直接看，其余用内置浏览器打开原页。只做检索与跳转，不代存书。",
                        badge = "已内置"
                    ) { showBook = true }
                }
            }
        }
    }
}

@Composable
private fun ToolGroupTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 6.dp, start = 2.dp)
    )
}

@Composable
private fun ToolCard(title: String, desc: String, badge: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .clickable { onClick() }
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(badge, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            desc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

// ------------------------------------------------------------------ GitHub 工具商店

@Composable
private fun GitHubStoreScreen(onBack: () -> Unit, onInstallApk: (String, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var q by remember { mutableStateOf("") }
    var cat by remember { mutableStateOf("trending") }
    var topic by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var list by remember { mutableStateOf<List<KomiStoreApi.StoreApp>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var tick by remember { mutableStateOf(0) }
    var sel by remember { mutableStateOf<KomiStoreApi.StoreApp?>(null) }
    var page by remember { mutableStateOf(1) }
    var hasMore by remember { mutableStateOf(false) }
    var loadingMore by remember { mutableStateOf(false) }

    val load: suspend () -> Unit = {
        loading = true
        err = ""
        page = 1
        hasMore = false
        if (searching) {
            val res = KomiStoreApi.searchPage(q.trim(), 1)
            if (res == null) {
                err = "加载失败：网络不通或接口受限，稍后再试"
                list = emptyList()
            } else {
                list = res.items
                page = res.page
                hasMore = res.hasMore
                if (res.items.isEmpty()) err = "没有搜到匹配的应用"
            }
        } else {
            val res = if (topic.isNotBlank()) KomiStoreApi.topic(topic) else KomiStoreApi.category(cat)
            if (res == null) {
                err = "加载失败：网络不通或接口受限，稍后再试"
                list = emptyList()
            } else {
                list = res
                if (res.isEmpty()) err = "暂无数据"
            }
        }
        loading = false
    }
    LaunchedEffect(cat, topic, searching, tick) { load() }

    val curSel = sel
    if (curSel != null) {
        BackHandler(enabled = true) { sel = null }
        GitHubStoreDetail(curSel, onBack = { sel = null }, onInstallApk = onInstallApk)
        return
    }

    BackHandler(enabled = true) { onBack() }
    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TextButton(onClick = onBack) { Text("←") }
                Text("GitHub 工具商店", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    modifier = Modifier.weight(1f),
                    singleLine = true,
                    placeholder = { Text("搜应用名或关键词") },
                    shape = RoundedCornerShape(12.dp)
                )
                TextButton(onClick = {
                    if (q.isBlank()) {
                        searching = false
                    } else {
                        searching = true
                    }
                    tick++
                }) { Text("搜索") }
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(selected = !searching && topic.isEmpty() && cat == "trending", onClick = { searching = false; topic = ""; cat = "trending"; tick++ }, label = { Text("热门") })
                FilterChip(selected = !searching && topic.isEmpty() && cat == "new-releases", onClick = { searching = false; topic = ""; cat = "new-releases"; tick++ }, label = { Text("新发布") })
                FilterChip(selected = !searching && topic.isEmpty() && cat == "most-popular", onClick = { searching = false; topic = ""; cat = "most-popular"; tick++ }, label = { Text("最多下载") })
            }
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(8.dp)
            ) {
                val buckets = listOf("privacy" to "隐私", "media" to "影音", "productivity" to "效率", "networking" to "网络", "dev-tools" to "开发")
                buckets.forEach { (id, label) ->
                    FilterChip(
                        selected = !searching && topic == id,
                        onClick = {
                            searching = false
                            topic = if (topic == id) "" else id
                            tick++
                        },
                        label = { Text(label) }
                    )
                }
            }
            HorizontalDivider(Modifier.padding(top = 4.dp))
            if (loading) {
                Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
            } else if (err.isNotBlank() && list.isEmpty()) {
                Text(
                    err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(16.dp)
                )
            } else {
                LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 24.dp)) {
                    items(list, key = { it.fullName }) { app ->
                        StoreRow(app) { sel = app }
                    }
                    if (searching && hasMore) {
                        item {
                            Row(
                                Modifier.fillMaxWidth().padding(12.dp),
                                horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center
                            ) {
                                TextButton(enabled = !loadingMore, onClick = {
                                    loadingMore = true
                                    scope.launch {
                                        val res = KomiStoreApi.searchPage(q.trim(), page + 1)
                                        if (res != null) {
                                            list = list + res.items
                                            page = res.page
                                            hasMore = res.hasMore
                                        } else {
                                            err = "加载更多失败，稍后再试"
                                        }
                                        loadingMore = false
                                    }
                                }) { Text(if (loadingMore) "加载中…" else "加载更多") }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StoreRow(app: KomiStoreApi.StoreApp, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.size(44.dp).clip(RoundedCornerShape(11.dp)).background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center
        ) {
            if (app.avatar.isNotBlank()) {
                AsyncImage(
                    model = app.avatar,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize()
                )
            } else {
                Text(app.name.take(1).uppercase(), fontWeight = FontWeight.Bold)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(app.fullName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            if (app.desc.isNotBlank()) {
                Text(
                    app.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            val meta = buildString {
                append("★ ").append(fmtCount(app.stars.toLong()))
                append(" · 下载 ").append(fmtCount(app.downloads))
                if (app.tag.isNotBlank()) append(" · ").append(app.tag)
            }
            Text(meta, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}

@Composable
private fun GitHubStoreDetail(
    app: KomiStoreApi.StoreApp,
    onBack: () -> Unit,
    onInstallApk: (String, String) -> Unit
) {
    val ctx = LocalContext.current
    val api = remember { GitHubApi(tokenProvider = { GitHubTokenStore.getToken(ctx) }) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }
    var assets by remember { mutableStateOf<List<GitHubAsset>>(emptyList()) }
    var tag by remember { mutableStateOf("") }
    var readme by remember { mutableStateOf("") }

    LaunchedEffect(app.fullName) {
        loading = true
        err = ""
        val rel = api.getReleases(app.owner, app.name)
        if (rel == null) {
            err = "读取 Release 失败：可能是 GitHub 限额或网络问题（配置 GitHub Token 可提高限额）"
        } else {
            val pick = rel.firstOrNull { !it.draft && !it.prerelease && it.assets.any { a -> a.name.endsWith(".apk", true) } }
                ?: rel.firstOrNull { !it.draft && it.assets.any { a -> a.name.endsWith(".apk", true) } }
            if (pick != null) {
                tag = pick.tagName
                assets = pick.assets.filter { a -> a.name.endsWith(".apk", true) }
            } else {
                err = "这个仓库的最新 Release 里没有 APK 文件"
            }
        }
        readme = api.getReadme(app.owner, app.name, app.branch.ifBlank { "main" }).orEmpty().take(4000)
        loading = false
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
                    app.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 28.dp)) {
                item {
                    Column(Modifier.fillMaxWidth().padding(16.dp)) {
                        Text(app.fullName, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (app.desc.isNotBlank()) {
                            Text(app.desc, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 6.dp))
                        }
                        val meta = buildString {
                            append("★ ").append(fmtCount(app.stars.toLong()))
                            append(" · 下载 ").append(fmtCount(app.downloads))
                            if (app.tag.isNotBlank()) append(" · 版本 ").append(app.tag)
                            if (app.license.isNotBlank()) append(" · ").append(app.license)
                            if (app.updated.isNotBlank()) append(" · 更新 ").append(app.updated)
                        }
                        Text(
                            meta,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                    }
                }
                item {
                    Text(
                        "下载安装",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 4.dp)
                    )
                }
                if (loading) {
                    item {
                        Box(Modifier.fillMaxWidth().padding(20.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                } else if (assets.isEmpty()) {
                    item {
                        Text(
                            err.ifBlank { "没有可下载的 APK" },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
                        )
                    }
                } else {
                    items(assets, key = { it.name }) { a ->
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(a.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(
                                    fmtSize(a.size) + (if (tag.isNotBlank()) " · " + tag else ""),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(onClick = {
                                onInstallApk(a.downloadUrl, a.name)
                                Toast.makeText(ctx, "已加入下载，完成后自动打开安装器", Toast.LENGTH_SHORT).show()
                            }) { Text("下载") }
                        }
                        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                    }
                }
                if (readme.isNotBlank()) {
                    item {
                        Column(Modifier.fillMaxWidth().padding(16.dp)) {
                            Text("README", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(
                                readme,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun fmtCount(n: Long): String = when {
    n >= 10000 -> String.format(Locale.US, "%.1f万", n / 10000.0)
    n >= 1000 -> String.format(Locale.US, "%.1fk", n / 1000.0)
    else -> n.toString()
}

private fun fmtSize(b: Long): String = when {
    b >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", b / 1048576.0)
    b >= 1024 -> String.format(Locale.US, "%.0f KB", b / 1024.0)
    else -> b.toString() + " B"
}

private fun openToolWeb(ctx: Context, url: String, name: String, desc: String) {
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, url)
        putExtra(WebViewActivity.EXTRA_NAME, name)
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, "")
        putExtra(WebViewActivity.EXTRA_DESC, desc)
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
