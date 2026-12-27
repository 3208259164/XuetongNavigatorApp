/*
 * 学通导航 - JS 插件页（0.1.84 起；0.1.88 商店接平台源）
 *
 * 两个页签：
 *  - 已安装：开关 / 删除 / 导入（选 .js 文件或粘贴脚本）/ 日志；
 *  - 商店：不是手写清单，接成熟平台（GreasyFork 公开 JSON API、ScriptCat 脚本猫、Userscript.Zone），
 *    可按关键词搜、按网站域名查（GreasyFork by-site）、按安装量 / 评分 / 最近更新排序；
 *    自建清单源（tools/plugins.json）作为补充继续保留。
 * 安装前一律弹告知：该脚本可以读写它匹配的网页内容、通过 App 发请求与下载文件。
 * App 不内置任何插件与站点规则。
 */

package com.yunx.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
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
import com.yunx.app.data.plugin.CatalogItem
import com.yunx.app.data.plugin.PlatformService
import com.yunx.app.data.plugin.Platforms
import com.yunx.app.data.plugin.PluginLogs
import com.yunx.app.data.plugin.PluginStore
import com.yunx.app.data.plugin.UserscriptMetaParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val SORT_OPTIONS = listOf(
    "total_installs" to "安装量",
    "rating" to "评分",
    "updated" to "最近更新"
)

/** 商店热门分类词（点一下直接搜） */
private val QUICK_KEYS = listOf("翻译", "去广告", "视频下载", "网盘", "阅读", "学术", "购物", "工具")

@Composable
fun PluginsScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf(0) }
    var installed by remember { mutableStateOf(PluginStore.load(ctx)) }
    var sources by remember { mutableStateOf(PluginStore.sources(ctx)) }
    var gfBase by remember { mutableStateOf(PluginStore.greasyforkBase(ctx)) }
    var catalog by remember { mutableStateOf<List<CatalogItem>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }
    var query by remember { mutableStateOf("") }
    var siteInput by remember { mutableStateOf("") }
    var sort by remember { mutableStateOf("total_installs") }
    var webUrl by remember { mutableStateOf<String?>(null) }
    var pendingCode by remember { mutableStateOf<String?>(null) }
    var pendingSource by remember { mutableStateOf("本地导入") }
    var showPaste by remember { mutableStateOf(false) }
    var pasteText by remember { mutableStateOf("") }
    var showSources by remember { mutableStateOf(false) }
    var srcName by remember { mutableStateOf("") }
    var srcUrl by remember { mutableStateOf("") }
    var showLogs by remember { mutableStateOf(false) }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) {
            scope.launch {
                val text = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                    }.getOrNull()
                }.orEmpty()
                if (text.isBlank()) {
                    msg = "读不到文件内容"
                } else {
                    pendingCode = text
                    pendingSource = "本地导入"
                }
            }
        }
    }

    // 关键词搜索：平台源三路并发（GreasyFork / ScriptCat / Userscript.Zone，谁先回来先显示）+ 自建清单源
    val runSearch: (String) -> Unit = { kw ->
        if (!loading) {
            loading = true
            msg = ""
            searched = true
            val sortNow = sort
            val srcNow = sources
            scope.launch {
                catalog = emptyList()
                val out = java.util.Collections.synchronizedList(ArrayList<CatalogItem>())
                coroutineScope {
                    val jobs = ArrayList<Job>()
                    listOf(Platforms.GF, Platforms.SC, Platforms.UZ).forEach { pid ->
                        jobs.add(launch {
                            val items = runCatching {
                                PlatformService.searchPlatform(ctx, pid, kw, sortNow)
                            }.getOrDefault(emptyList())
                            if (items.isNotEmpty()) {
                                out.addAll(items)
                                catalog = out.toList()
                            }
                        })
                    }
                    jobs.add(launch {
                        val manifests = runCatching {
                            withContext(Dispatchers.IO) {
                                val m = ArrayList<CatalogItem>()
                                srcNow.forEach { s -> m.addAll(PluginStore.fetchCatalog(s)) }
                                m
                            }
                        }.getOrDefault(emptyList())
                        val k = kw.trim().lowercase()
                        val hit = manifests.filter {
                            k.isBlank() || it.name.lowercase().contains(k) || it.description.lowercase().contains(k)
                        }
                        if (hit.isNotEmpty()) {
                            out.addAll(hit)
                            catalog = out.toList()
                        }
                    })
                    jobs.forEach { it.join() }
                }
                loading = false
                msg = if (out.isEmpty()) "没有结果：换个关键词或检查网络" else "共 " + out.size + " 个结果"
            }
        }
    }

    // 按站点查：GreasyFork by-site + 另两平台按域名关键词
    val runBySite: () -> Unit = {
        val h = siteInput.trim()
        if (h.isBlank()) {
            msg = "先填要查的网站域名，例如 zhihu.com"
        } else if (!loading) {
            loading = true
            msg = ""
            searched = true
            val sortNow = sort
            scope.launch {
                val out = runCatching { PlatformService.searchBySite(ctx, h, sortNow) }.getOrDefault(emptyList())
                catalog = out
                loading = false
                msg = if (out.isEmpty()) "没查到 " + h + " 的插件" else h + " 共 " + out.size + " 个插件"
            }
        }
    }

    LaunchedEffect(tab) {
        if (tab == 1 && !searched) runSearch(query)
    }

    BackHandler(enabled = true) {
        when {
            showPaste -> showPaste = false
            showSources -> showSources = false
            showLogs -> showLogs = false
            else -> onBack()
        }
    }

    val wu = webUrl
    if (wu != null) {
        FullWebScreen(url = wu, onClose = { webUrl = null })
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "JS 插件",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { filePicker.launch("*/*") }) { Text("导入") }
        }
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FilterChip(selected = tab == 0, onClick = { tab = 0 }, label = { Text("已安装 " + installed.size) })
            FilterChip(selected = tab == 1, onClick = { tab = 1 }, label = { Text("商店") })
            if (tab == 1) {
                TextButton(onClick = { showSources = true }) { Text("源") }
            } else {
                TextButton(onClick = { showPaste = true }) { Text("粘贴脚本") }
                TextButton(onClick = { showLogs = true }) { Text("日志") }
            }
        }
        if (tab == 0) {
            Text(
                "和油猴脚本同一格式：头部 @name 与 @match，按站点匹配后注入 App 内打开的网页（导航里的站点、内置浏览器页面都生效）；插件可用 GM_getValue、GM_xmlhttpRequest（自动带站点登录 Cookie）、GM_download。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
            )
        }
        if (msg.isNotBlank()) {
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        if (loading && catalog.isEmpty()) {
            Text(
                "正在加载榜单（三平台并发，先到的先显示）…",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        if (tab == 0) {
            if (installed.isEmpty()) {
                Text(
                    "还没有安装插件。点右上角 导入 选一个 .js 文件或粘贴脚本，或到 商店 里装。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(installed, key = { it.id }) { p ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    p.name + (if (p.version.isNotBlank()) "  " + p.version else ""),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (p.description.isNotBlank()) {
                                    Text(
                                        p.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                val pat = (p.matches + p.includes).take(3).joinToString("、")
                                Text(
                                    (if (pat.isNotBlank()) "匹配：" + pat else "匹配：未写 @match，不会生效") + " · 来源：" + p.source,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(checked = p.enabled, onCheckedChange = { on ->
                                PluginStore.setEnabled(ctx, p.id, on)
                                installed = PluginStore.load(ctx)
                            })
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                            TextButton(onClick = {
                                PluginStore.remove(ctx, p.id)
                                installed = PluginStore.load(ctx)
                                msg = "已删除 " + p.name
                            }) { Text("删除") }
                        }
                    }
                    HorizontalDivider()
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    singleLine = true,
                    placeholder = { Text("搜插件，如 阅读 / 去广告") },
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = !loading, onClick = { runSearch(query) }) { Text(if (loading) "搜索中" else "搜索") }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = siteInput,
                    onValueChange = { siteInput = it },
                    singleLine = true,
                    placeholder = { Text("按网站查：填域名，如 zhihu.com") },
                    modifier = Modifier.weight(1f)
                )
                TextButton(enabled = !loading, onClick = { runBySite() }) { Text("按站点") }
            }
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                QUICK_KEYS.forEach { k ->
                    FilterChip(
                        selected = query.trim() == k,
                        onClick = {
                            query = k
                            runSearch(k)
                        },
                        label = { Text(k) }
                    )
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                SORT_OPTIONS.forEach { (v, label) ->
                    FilterChip(
                        selected = sort == v,
                        onClick = {
                            sort = v
                            runSearch(query)
                        },
                        label = { Text(label) }
                    )
                }
            }
            Text(
                "平台源：GreasyFork（公开 JSON 接口，可按站点/安装量/评分）、ScriptCat 脚本猫、Userscript.Zone；另加自建清单源。GreasyFork 地址：" + gfBase,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
            if (catalog.isEmpty() && !loading && !searched) {
                Text(
                    "点 搜索 或 按站点 开始。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
                )
            }
            LazyColumn(Modifier.fillMaxSize()) {
                items(catalog, key = { it.sourceId + "|" + it.id + "|" + it.name }) { item ->
                    val have = installed.firstOrNull { x -> x.name == item.name }
                    val sameVer = have != null && item.version.isNotBlank() && have.version == item.version
                    val metaLine = listOf(
                        item.sourceName,
                        if (item.installs > 0) "安装 " + Platforms.fmtInstalls(item.installs) else "",
                        if (item.rating.isNotBlank()) "评分 " + item.rating else "",
                        item.updatedAt
                    ).filter { it.isNotBlank() }.joinToString(" · ")
                    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.name + (if (item.version.isNotBlank()) "  " + item.version else ""),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.SemiBold
                                )
                                if (item.description.isNotBlank()) {
                                    Text(
                                        item.description,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (item.matches.isNotEmpty()) {
                                    Text(
                                        "匹配：" + item.matches.take(3).joinToString("、"),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Text(
                                    metaLine,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (item.codeUrl.isNotBlank() || item.sourceId == Platforms.SC) {
                                TextButton(
                                    enabled = !loading,
                                    onClick = {
                                        scope.launch {
                                            msg = "正在下载 " + item.name + " …"
                                            val code = PlatformService.downloadCode(ctx, item)
                                            if (code == null) {
                                                msg = "下载失败：" + item.name + "（网络不通或该平台没给直链）"
                                            } else {
                                                pendingCode = code
                                                pendingSource = item.sourceName
                                            }
                                        }
                                    }
                                ) { Text(if (sameVer) "重装" else if (have != null) "更新" else "安装") }
                            } else if (item.pageUrl.isNotBlank()) {
                                TextButton(onClick = { webUrl = item.pageUrl }) { Text("打开") }
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    val pc = pendingCode
    if (pc != null) {
        val meta = remember(pc) { UserscriptMetaParser.parse(pc) }
        AlertDialog(
            onDismissRequest = { pendingCode = null },
            title = { Text("安装插件") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        meta?.name ?: "没有 @name 元数据块，无法安装",
                        style = MaterialTheme.typography.bodyLarge,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (meta != null && meta.description.isNotBlank()) {
                        Text(meta.description, style = MaterialTheme.typography.bodySmall)
                    }
                    if (meta != null) {
                        Text("版本：" + meta.version.ifBlank { "未标注" }, style = MaterialTheme.typography.labelSmall)
                        Text(
                            "匹配：" + (meta.matches + meta.includes).take(4).joinToString("、").ifBlank { "没有 @match，不会生效" },
                            style = MaterialTheme.typography.labelSmall
                        )
                    }
                    Text(
                        "安装后该脚本可以读写它匹配的网页内容，并通过 App 发网络请求、下载文件。确定安装？",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = meta != null, onClick = {
                    val code = pc
                    pendingCode = null
                    scope.launch {
                        val p = runCatching {
                            withContext(Dispatchers.IO) { PluginStore.install(ctx, code, pendingSource) }
                        }.getOrNull()
                        if (p == null) {
                            msg = "安装失败：脚本缺 @name 元数据块"
                        } else {
                            val dep = runCatching {
                                withContext(Dispatchers.IO) { PluginStore.ensureRequires(ctx, p.id, code) }
                            }.getOrDefault(0)
                            installed = PluginStore.load(ctx)
                            msg = "已安装 " + p.name + (if (dep > 0) "（含 " + dep + " 个 @require 依赖）" else "")
                        }
                    }
                }) { Text("安装") }
            },
            dismissButton = { TextButton(onClick = { pendingCode = null }) { Text("取消") } }
        )
    }

    if (showPaste) {
        AlertDialog(
            onDismissRequest = { showPaste = false },
            title = { Text("粘贴脚本") },
            text = {
                Column {
                    Text(
                        "把 .js 脚本全文贴进来（头部要有 ==UserScript== 元数据块）。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = pasteText,
                        onValueChange = { pasteText = it },
                        modifier = Modifier.fillMaxWidth().height(180.dp).padding(top = 6.dp),
                        placeholder = { Text("// ==UserScript==") }
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = pasteText.isNotBlank(), onClick = {
                    pendingCode = pasteText
                    pendingSource = "本地导入"
                    showPaste = false
                    pasteText = ""
                }) { Text("下一步") }
            },
            dismissButton = { TextButton(onClick = { showPaste = false }) { Text("取消") } }
        )
    }

    if (showSources) {
        AlertDialog(
            onDismissRequest = { showSources = false },
            title = { Text("商店源") },
            text = {
                Column(Modifier.height(300.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("平台源（只读）", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    Platforms.LIST.forEach { p ->
                        Column {
                            Text(p.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(p.desc, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Text("GreasyFork 地址（可换成镜像）", style = MaterialTheme.typography.labelSmall)
                    OutlinedTextField(
                        value = gfBase, onValueChange = { gfBase = it }, singleLine = true,
                        placeholder = { Text(Platforms.DEFAULT_GF_BASE) }, modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = {
                        PluginStore.setGreasyforkBase(ctx, gfBase)
                        gfBase = PluginStore.greasyforkBase(ctx)
                        msg = "GreasyFork 地址已保存"
                    }) { Text("保存 GreasyFork 地址") }
                    HorizontalDivider()
                    Text("自建清单源", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    sources.forEach { s ->
                        Column {
                            Text(s.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                            Text(
                                s.url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            TextButton(onClick = {
                                PluginStore.removeSource(ctx, s.id)
                                sources = PluginStore.sources(ctx)
                            }) { Text("删除这个源") }
                        }
                        HorizontalDivider()
                    }
                    OutlinedTextField(
                        value = srcName, onValueChange = { srcName = it }, singleLine = true,
                        placeholder = { Text("源名称（可空）") }, modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = srcUrl, onValueChange = { srcUrl = it }, singleLine = true,
                        placeholder = { Text("清单地址，如 https://.../plugins.json") }, modifier = Modifier.fillMaxWidth()
                    )
                    TextButton(onClick = {
                        val added = PluginStore.addSource(ctx, srcName, srcUrl)
                        if (added == null) {
                            msg = "加源失败：地址不合法或已存在"
                        } else {
                            sources = PluginStore.sources(ctx)
                            srcName = ""
                            srcUrl = ""
                            msg = "已添加源 " + added.name
                        }
                    }) { Text("添加源") }
                }
            },
            confirmButton = { TextButton(onClick = { showSources = false }) { Text("关闭") } }
        )
    }

    if (showLogs) {
        val lines = PluginLogs.recent()
        AlertDialog(
            onDismissRequest = { showLogs = false },
            title = { Text("插件日志") },
            text = {
                Column(Modifier.height(240.dp).verticalScroll(rememberScrollState())) {
                    if (lines.isEmpty()) {
                        Text(
                            "还没有日志。插件里 GM_log 和下载结果会记在这里。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    lines.forEach { ln ->
                        Text(ln, style = MaterialTheme.typography.labelSmall)
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    PluginLogs.clear()
                    showLogs = false
                }) { Text("清空并关闭") }
            },
            dismissButton = { TextButton(onClick = { showLogs = false }) { Text("关闭") } }
        )
    }
}
