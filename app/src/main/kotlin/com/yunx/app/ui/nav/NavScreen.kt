/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FilterList
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.TextButton
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale


/** 导航条目 */
data class NavItem(
    val id: String,
    val name: String,
    val url: String,
    val cat: String,
    val sub: String,
    val desc: String,
    val icon: String,
    val tags: List<String> = emptyList(),
    val status: String = "",
    /** 图标是否已内置在包里；false 时从站点按需拉取（Coil 会磁盘缓存） */
    val iconLocal: Boolean = false,
    /** 备用入口（例如镜像站点挂了时切到主站），来自 links.json 的 alt 字段 */
    val altName: String = "",
    val altUrl: String = "",
    /** 数据版本（links.json 的 updated），用来给网络图标地址加版本串，避免缓存旧图 */
    val dataVer: String = "",
    /** 权重，来自 links.json，用于推荐与分组排序 */
    val weight: Int = 0
)

/** 巡检基线：id -> 结果（ok / env / blocked / server_error / other / dead） */
private fun loadHealth(ctx: Context): Map<String, String> = runCatching {
    val raw = NavStore.assetText(ctx, "health-lite.json")
    if (raw.isBlank()) return@runCatching emptyMap()
    val r = JSONObject(raw).optJSONObject("r") ?: return@runCatching emptyMap()
    val m = HashMap<String, String>()
    val it = r.keys()
    while (it.hasNext()) { val k = it.next(); m[k] = r.optString(k) }
    m
}.getOrDefault(emptyMap())

/** 未连通/异常：只做标记，不隐藏、不删除。巡检从境外机器跑，未连通不等于国内打不开。 */
private fun isDown(s: String) = s == "env" || s == "dead" || s == "server_error" || s == "other"

private fun statusLabel(s: String) = when (s) {
    "env" -> "未连通"
    "dead" -> "已失效"
    "server_error" -> "服务器异常"
    "blocked" -> "被拦截"
    "other" -> "状态不明"
    else -> ""
}

private fun loadNavItems(ctx: Context): List<NavItem> {
    val health = loadHealth(ctx)
    val localIcons = runCatching { ctx.assets.list("icons")?.toHashSet() ?: HashSet<String>() }
        .getOrDefault(HashSet())
    val txt = NavStore.readText(ctx)
    val root = JSONObject(txt)
    val dataVer = root.optString("updated", "")
    val arr = root.getJSONArray("links")
    val out = ArrayList<NavItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
        val alt = o.optJSONArray("alt")?.optJSONObject(0)
        out.add(
            NavItem(
                id = o.optString("id"),
                name = o.optString("name"),
                url = o.optString("url"),
                cat = o.optString("cat"),
                sub = o.optString("sub"),
                desc = o.optString("desc"),
                // links.json 里没有 icon 字段，站点图标的规则是 ids 目录下的 <id>.png。
                // 这里统一补成 "icons/<id>.png"，与站点侧图标路径同源；App 内实际读 assets/icons/<id>.webp。
                icon = o.optString("icon").ifBlank { "icons/" + o.optString("id") + ".webp" },
                tags = runCatching {
                    val a = o.optJSONArray("tags") ?: org.json.JSONArray()
                    (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
                }.getOrDefault(emptyList()),
                status = health[o.optString("id")] ?: "",
                iconLocal = localIcons.contains(o.optString("id") + ".webp"),
                altName = alt?.optString("name").orEmpty(),
                altUrl = alt?.optString("url").orEmpty(),
                dataVer = dataVer,
                weight = o.optInt("weight", 0)
            )
        )
    }
    // 套用本机编辑覆盖层（详情页改过的名称/分类/标签/简介）
    val ovs = NavOverrides.all(ctx)
    return out.map { NavOverrides.apply(it, ovs) }
}

private fun colorOf(name: String): Color {
    val palette = intArrayOf(
        0xFF2F6BFF.toInt(), 0xFF16A34A.toInt(), 0xFFDC2626.toInt(), 0xFF9333EA.toInt(),
        0xFFEA580C.toInt(), 0xFF0891B2.toInt(), 0xFF4F46E5.toInt(), 0xFFBE123C.toInt()
    )
    var h = 0
    for (c in name) h = (h * 31 + c.code) % 100000
    return Color(palette[h % palette.size])
}

@OptIn(ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun NavScreen(scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior) {
    val ctx = LocalContext.current
    var q by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf("全部") }
    var all by remember { mutableStateOf<List<NavItem>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var dataStamp by remember { mutableStateOf("") }
    var tag by remember { mutableStateOf("") }
    var showFilter by remember { mutableStateOf(false) }
    var showLib by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }
    var showSec by remember { mutableStateOf(false) }
    var showBeg by remember { mutableStateOf(false) }
    var showQq by remember { mutableStateOf(false) }
    var showOv by remember { mutableStateOf(false) }
    // 列表视图：空为全部站点，fav 为收藏，hist 为最近浏览
    var viewMode by remember { mutableStateOf("") }
    // 清空历史等操作后自增，让列表重算
    var marksVer by remember { mutableStateOf(0) }
    // 进入书库页时带上的搜索词
    var libQuery by remember { mutableStateOf("") }
    // 全局搜索的数据：书库、指南、隐私工具，首次搜索时加载
    var gBooks by remember { mutableStateOf<List<GlobalHit>?>(null) }
    var gGuides by remember { mutableStateOf<List<GlobalHit>?>(null) }
    var gTools by remember { mutableStateOf<List<GlobalHit>?>(null) }

    val scope = rememberCoroutineScope()

    // 0.1.110：顶部搜索框随列表方向收起/展开。向下滚收起，向上滚或点搜索按钮展开；
    // 搜索框有焦点或关键词非空时锁住展开，输入过程中不会突然收起。
    val mainList = rememberLazyListState()
    var searchShown by rememberSaveable { mutableStateOf(true) }
    var searchFocused by remember { mutableStateOf(false) }
    val searchHidePx = with(LocalDensity.current) { 24.dp.toPx() }
    LaunchedEffect(mainList) {
        var last = -1
        var acc = 0f
        snapshotFlow { mainList.firstVisibleItemIndex to mainList.firstVisibleItemScrollOffset }
            .collect { pair ->
                val cur = pair.first * 100000 + pair.second
                if (last < 0) {
                    last = cur
                    return@collect
                }
                val d = (cur - last).toFloat()
                last = cur
                if (d == 0f) return@collect
                if ((d > 0f && acc < 0f) || (d < 0f && acc > 0f)) acc = 0f
                acc += d
                if (searchFocused || q.isNotBlank()) {
                    searchShown = true
                    acc = 0f
                } else if (acc > searchHidePx) {
                    searchShown = false
                    acc = 0f
                } else if (acc < -searchHidePx) {
                    searchShown = true
                    acc = 0f
                }
            }
    }

    // 收藏导出 / 导入：格式与网页版完全相同（Snug 式），导出文件可再导回网站，反之亦然
    var favExportItems by remember { mutableStateOf<List<NavItem>>(emptyList()) }
    var showFavExport by remember { mutableStateOf(false) }
    var favImport by remember { mutableStateOf<NavFavIO.Parsed?>(null) }
    var favImportName by remember { mutableStateOf("") }
    var favImportMatch by remember { mutableStateOf<NavFavIO.MatchResult?>(null) }
    var pendingExportFmt by remember { mutableStateOf("") }
    // 手动添加自定义链接（站外收藏）+ 导入时是否把站内没有的也存成自定义链接
    var showCustomAdd by remember { mutableStateOf(false) }
    var caName by remember { mutableStateOf("") }
    var caUrl by remember { mutableStateOf("") }
    var caCat by remember { mutableStateOf("") }
    var favImportAddUnmatched by remember { mutableStateOf(true) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { r ->
        val uri = r.data?.data
        val fmt = pendingExportFmt
        if (uri != null && fmt.isNotBlank()) {
            val items = favExportItems
            val text = NavFavIO.exportText(fmt, items, NavMarks.favIds(ctx))
            val ok = text != null && runCatching {
                ctx.contentResolver.openOutputStream(uri)?.use { os ->
                    os.write(text.toByteArray(Charsets.UTF_8))
                } ?: error("no stream")
            }.isSuccess
            Toast.makeText(
                ctx,
                if (ok) "已导出 " + items.size + " 条收藏" else "导出失败，换一个保存位置再试",
                Toast.LENGTH_SHORT
            ).show()
        }
        pendingExportFmt = ""
    }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val text: String = withContext(Dispatchers.IO) {
                    runCatching {
                        ctx.contentResolver.openInputStream(uri)?.use { ins ->
                            ins.bufferedReader(Charsets.UTF_8).readText()
                        }
                    }.getOrNull().orEmpty()
                }
                if (text.isBlank()) {
                    Toast.makeText(ctx, "导入失败：文件是空的", Toast.LENGTH_LONG).show()
                } else {
                    val parsed = NavFavIO.parseImportText(text)
                    if (parsed.error.isNotBlank()) {
                        Toast.makeText(ctx, "导入失败：" + parsed.error, Toast.LENGTH_LONG).show()
                    } else {
                        favImportName = uri.lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':').orEmpty()
                        favImportMatch = NavFavIO.matchImport(parsed, all, NavMarks.favIds(ctx).toSet())
                        favImport = parsed
                    }
                }
            }
        }
    }

    fun startFavExport(fmt: String) {
        val f = NavFavIO.format(fmt) ?: return
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val name = if (fmt == "ids") "学通收藏-" + day + ".json" else "Bookmarks-" + day + "." + f.ext
        pendingExportFmt = fmt
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = f.mime
            putExtra(Intent.EXTRA_TITLE, name)
        }
        runCatching { exportLauncher.launch(intent) }.onFailure {
            pendingExportFmt = ""
            Toast.makeText(ctx, "无法打开文件保存界面", Toast.LENGTH_SHORT).show()
        }
    }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) { NavStore.ensureFreshBundle(ctx) }
        withContext(Dispatchers.IO) {
            runCatching { loadNavItems(ctx) }
                .onSuccess { all = it; dataStamp = NavStore.localUpdated(ctx) }
                .onFailure { err = it.message ?: "读取失败" }
        }
        if (NavStore.refresh(ctx)) {
            withContext(Dispatchers.IO) { runCatching { loadNavItems(ctx) } }
                .onSuccess { all = it; dataStamp = NavStore.localUpdated(ctx) }
        }
    }

    LaunchedEffect(q.isNotBlank()) {
        if (!q.isNotBlank()) return@LaunchedEffect
        if (gBooks == null) gBooks = withContext(Dispatchers.IO) { loadGlobalBooks(ctx) }
        if (gGuides == null) gGuides = withContext(Dispatchers.IO) { loadGlobalGuides(ctx) }
        if (gTools == null) gTools = withContext(Dispatchers.IO) { loadGlobalTools(ctx) }
    }

    val cats = remember(all) {
        val list = ArrayList<String>()
        list.add("全部")
        for (it in all) if (it.cat.isNotBlank() && !list.contains(it.cat)) list.add(it.cat)
        list
    }

    val tagList = remember(all) {
        val cnt = HashMap<String, Int>()
        for (it in all) for (t in it.tags) cnt[t] = (cnt[t] ?: 0) + 1
        cnt.entries.sortedByDescending { it.value }.filter { it.value >= 20 }.map { it.key }.take(10)
    }

    val shown = remember(q, all, cat, tag, viewMode, marksVer) {
        var r: List<NavItem>
        when (viewMode) {
            "fav" -> {
                // 按收藏时间倒序：收藏时插入到列表头部；站外自定义链接也在收藏里
                val cm = NavMarks.customLinks(ctx).associateBy { it.id }
                r = NavMarks.favIds(ctx).mapNotNull { id -> all.find { it.id == id } ?: cm[id]?.toNavItem() }
            }
            "hist" -> {
                r = NavMarks.historyIds(ctx).mapNotNull { id -> all.find { it.id == id } }
            }
            else -> {
                r = all
                if (cat != "全部") r = r.filter { it.cat == cat }
                if (q.isNotBlank()) {
                    val terms = expandTerms(q)
                    r = r.filter { item ->
                        terms.any { t ->
                            item.name.contains(t, true) || item.desc.contains(t, true) ||
                                item.cat.contains(t, true) || item.sub.contains(t, true) ||
                                item.tags.any { tg -> tg.contains(t, true) }
                        }
                    }
                }
                if (tag.isNotBlank()) r = r.filter { it.tags.contains(tag) }
                r = r.sortedBy { if (isDown(it.status)) 1 else 0 }
            }
        }
        r
    }

    // 全局搜索：书库、指南、隐私工具里的命中
    val globalHits = remember(q, gBooks, gGuides, gTools) {
        val kw = q.trim()
        if (kw.isBlank()) emptyList()
        else {
            val terms = expandTerms(kw)
            fun hit(h: GlobalHit) = terms.any { t ->
                h.title.contains(t, true) || h.desc.contains(t, true) || h.sub.contains(t, true)
            }
            (gBooks.orEmpty() + gGuides.orEmpty() + gTools.orEmpty()).filter { hit(it) }
        }
    }

    if (showLib) {
        NavLibrary(onBack = { showLib = false }, initialQuery = libQuery)
        return
    }
    if (showGuide) {
        NavGuides { showGuide = false }
        return
    }

    if (showSec) {
        NavSecurity { showSec = false }
        return
    }

    if (showBeg) {
        NavBeginner { showBeg = false }
        return
    }

    if (showQq) {
        NavQq { showQq = false }
        return
    }

    if (showOv) {
        NavOverridesScreen { showOv = false }
        return
    }

    if (showFilter) {
        ModalBottomSheet(onDismissRequest = { showFilter = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 28.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("筛选", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    TextButton(onClick = { cat = "全部"; tag = ""; viewMode = "" }) { Text("重置") }
                    TextButton(onClick = { showFilter = false }) { Text("完成") }
                }

                Text(
                    "分类",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)
                )
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    for (c in cats) {
                        FilterChip(
                            selected = cat == c,
                            onClick = { cat = c },
                            label = { Text(c, maxLines = 1) }
                        )
                    }
                }

                if (tagList.isNotEmpty()) {
                    Text(
                        "标签",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FilterChip(
                            selected = tag.isEmpty(),
                            onClick = { tag = "" },
                            label = { Text("全部", maxLines = 1) }
                        )
                        for (t in tagList) {
                            FilterChip(
                                selected = tag == t,
                                onClick = { tag = if (tag == t) "" else t },
                                label = { Text(t, maxLines = 1) }
                            )
                        }
                    }
                }

                Text(
                    "其他入口",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 12.dp, bottom = 2.dp)
                )
                androidx.compose.foundation.layout.FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(0.dp)
                ) {
                    AssistChip(onClick = { showFilter = false; viewMode = "fav"; q = "" }, label = { Text("收藏") })
                    AssistChip(onClick = { showFilter = false; viewMode = "hist"; q = "" }, label = { Text("最近浏览") })
                    AssistChip(onClick = { showFilter = false; showLib = true }, label = { Text("书库") })
                    AssistChip(onClick = { showFilter = false; showSec = true }, label = { Text("隐私安全") })
                    AssistChip(onClick = { showFilter = false; openSelfCheck(ctx) }, label = { Text("网络自检") })
                    AssistChip(onClick = { showFilter = false; showBeg = true }, label = { Text("网络扫盲") })
                    AssistChip(onClick = { showFilter = false; showQq = true }, label = { Text("搜索隐藏 Q群/Q号") })
                    AssistChip(onClick = { showFilter = false; showOv = true }, label = { Text("我的修改") })
                }
            }
        }
    }

    // contentWindowInsets = 0：外层 MainScreen 已经处理过状态栏与底部栏，
    // 内层再算一次会多出一段空白（搜索框上方那段间距就是这么来的）。
    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { inner ->
        Column(
            Modifier
                .fillMaxSize()
                .padding(inner)
                .nestedScroll(scrollBehavior.nestedScrollConnection)
        ) {
            AnimatedVisibility(
                visible = searchShown,
                enter = expandVertically() + fadeIn(),
                exit = shrinkVertically() + fadeOut()
            ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = q,
                    onValueChange = { q = it },
                    modifier = Modifier.weight(1f).onFocusChanged { searchFocused = it.isFocused },
                    singleLine = true,
                    placeholder = { Text("搜站点、分类或简介") },
                    shape = RoundedCornerShape(12.dp)
                )
                Box(modifier = Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                    IconButton(onClick = { showFilter = true }) {
                        Icon(
                            imageVector = Icons.Outlined.FilterList,
                            contentDescription = "筛选",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    val active = (if (cat != "全部") 1 else 0) + (if (tag.isNotBlank()) 1 else 0)
                    if (active > 0) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(top = 2.dp, end = 2.dp)
                                .size(16.dp)
                                .background(MaterialTheme.colorScheme.primary, CircleShape),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$active",
                                color = MaterialTheme.colorScheme.onPrimary,
                                style = MaterialTheme.typography.labelSmall
                            )
                        }
                    }
                }
            }
            }

            if (!searchShown) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    TextButton(onClick = { searchShown = true }) { Text("搜索") }
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                val modeLabel = when (viewMode) { "fav" -> "收藏"; "hist" -> "最近浏览"; else -> "" }
                Text(
                    text = if (err != null) "目录加载失败：$err"
                    else (if (modeLabel.isNotEmpty()) "$modeLabel ${shown.size} 个"
                    else "共 ${shown.size} 个站点") +
                        (if (dataStamp.isNotBlank() && viewMode.isEmpty()) " · 数据 $dataStamp" else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                if (viewMode == "fav") {
                    TextButton(onClick = { showCustomAdd = true }) { Text("添加") }
                    TextButton(onClick = {
                        val cm = NavMarks.customLinks(ctx).associateBy { it.id }
                        val items = NavMarks.favIds(ctx).mapNotNull { id -> all.find { it.id == id } ?: cm[id]?.toNavItem() }
                        if (items.isEmpty()) {
                            Toast.makeText(ctx, "还没有收藏，先收藏几条再导出", Toast.LENGTH_SHORT).show()
                        } else {
                            favExportItems = items
                            showFavExport = true
                        }
                    }) { Text("导出") }
                    TextButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text("导入") }
                }
                if (viewMode.isNotEmpty()) {
                    TextButton(onClick = { viewMode = "" }) { Text("退出") }
                }
                if (viewMode == "hist") {
                    TextButton(onClick = { NavMarks.clearHistory(ctx); marksVer++ }) { Text("清空") }
                }
            }
            HorizontalDivider()

            LazyColumn(state = mainList, modifier = Modifier.fillMaxSize()) {
                if (q.isNotBlank() && viewMode.isEmpty() && globalHits.isNotEmpty()) {
                    val bySrc = globalHits.groupBy { it.source }
                    for (src in listOf("书库", "指南", "隐私工具")) {
                        val list = bySrc[src].orEmpty()
                        if (list.isEmpty()) continue
                        item(key = "gh-$src") {
                            Text(
                                "$src ${list.size}",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                            )
                        }
                        items(list.take(4)) { h ->
                            GlobalRow(h) {
                                when (src) {
                                    "书库" -> { libQuery = q; showLib = true }
                                    "指南" -> showGuide = true
                                    else -> showSec = true
                                }
                            }
                        }
                    }
                    item(key = "gh-nav") {
                        Text(
                            "导航站点 ${shown.size}",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp)
                        )
                    }
                }
                items(shown, key = { it.id }) { item ->
                    NavRow(item) { openSite(ctx, item) }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }

    if (showFavExport) {
        AlertDialog(
            onDismissRequest = { showFavExport = false },
            title = { Text("导出收藏（" + favExportItems.size + " 条）") },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    for (f in NavFavIO.FORMATS) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clickable {
                                    showFavExport = false
                                    startFavExport(f.key)
                                }
                                .padding(vertical = 8.dp)
                        ) {
                            Text(f.label, style = MaterialTheme.typography.bodyLarge)
                            Text(
                                f.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showFavExport = false }) { Text("取消") } }
        )
    }

    favImport?.let { parsed ->
        val m = favImportMatch
        val add = m?.add.orEmpty()
        val extra = m?.unmatched.orEmpty().filter { it.url.isNotBlank() }
        AlertDialog(
            onDismissRequest = { favImport = null; favImportMatch = null },
            title = { Text(if (favImportName.isBlank()) "导入预览" else "导入预览 · " + favImportName) },
            text = {
                Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                    Text("格式：" + parsed.kind)
                    Text(
                        "识别到 " + (parsed.ids.size + parsed.entries.size) + " 条：可加入收藏 " + add.size +
                            " 条，已在收藏中跳过 " + (m?.dup ?: 0) + " 条，站内没有收录 " +
                            (m?.unmatched?.size ?: 0) + " 条。",
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    val sample = m?.unmatched.orEmpty().take(6)
                    if (sample.isNotEmpty()) {
                        Text(
                            "站内没有收录的（最多列 6 条）：",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 8.dp)
                        )
                        for (u in sample) {
                            Text(
                                "· " + u.title.ifBlank { u.url } +
                                    if (u.url.isNotBlank() && u.url != u.title) "  " + u.url else "",
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    if (extra.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(top = 8.dp)
                        ) {
                            Text(
                                "站内没有的也加入为自定义链接（" + extra.size + " 条）",
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(
                                checked = favImportAddUnmatched,
                                onCheckedChange = { favImportAddUnmatched = it }
                            )
                        }
                    }
                }
            },
            confirmButton = {
                val nExtra = if (favImportAddUnmatched) extra.size else 0
                TextButton(enabled = add.isNotEmpty() || nExtra > 0, onClick = {
                    for (id in add) NavMarks.addFav(ctx, id)
                    if (nExtra > 0) for (e in extra) NavMarks.addCustom(ctx, e.title, e.url, "自定义")
                    marksVer++
                    favImport = null
                    favImportMatch = null
                    Toast.makeText(
                        ctx,
                        "导入完成：新增 " + add.size + " 条收藏" +
                            (if (nExtra > 0) "，自定义链接 " + nExtra + " 条" else ""),
                        Toast.LENGTH_LONG
                    ).show()
                }) { Text("确认导入 " + (add.size + nExtra) + " 条") }
            },
            dismissButton = {
                TextButton(onClick = { favImport = null; favImportMatch = null }) { Text("取消") }
            }
        )
    }

    if (showCustomAdd) {
        AlertDialog(
            onDismissRequest = { showCustomAdd = false },
            title = { Text("添加自定义链接") },
            text = {
                Column {
                    OutlinedTextField(
                        value = caName,
                        onValueChange = { caName = it },
                        label = { Text("名称") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = caUrl,
                        onValueChange = { caUrl = it },
                        label = { Text("网址") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                    OutlinedTextField(
                        value = caCat,
                        onValueChange = { caCat = it },
                        label = { Text("分类（可不填，默认 自定义）") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp)
                    )
                }
            },
            confirmButton = {
                TextButton(enabled = caUrl.isNotBlank(), onClick = {
                    var u = caUrl.trim()
                    if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) u = "https://" + u
                    NavMarks.addCustom(ctx, caName.trim(), u, caCat.trim().ifBlank { "自定义" })
                    caName = ""
                    caUrl = ""
                    caCat = ""
                    showCustomAdd = false
                    marksVer++
                    Toast.makeText(ctx, "已加入收藏", Toast.LENGTH_SHORT).show()
                }) { Text("添加") }
            },
            dismissButton = { TextButton(onClick = { showCustomAdd = false }) { Text("取消") } }
        )
    }
}

/** 网络环境自检：站点上的 check.html，检测必须联网，直接在浏览页里跑 */
private fun openSelfCheck(ctx: android.content.Context) {
    val i = android.content.Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, "https://3208259164.github.io/XuetongNavigator/check.html")
        putExtra(WebViewActivity.EXTRA_NAME, "网络自检")
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, "网络环境")
        putExtra(WebViewActivity.EXTRA_DESC, "检测出口 IP、代理特征、多域名出口、连通性、WebRTC 泄露与浏览器特征")
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}

/** 点条目直接进浏览页：网页铺满 + 底部盖板放站点信息，与 X 的外链形态一致 */
private fun openSite(ctx: android.content.Context, item: NavItem) {
    // 记一次浏览，供「最近浏览」使用
    NavMarks.addHistory(ctx, item.id)
    // 指向 PDF 的条目交给系统打开（浏览器自带阅读器），不在 App 里自动下载
    if (item.url.lowercase().contains(".pdf")) {
        runCatching {
            ctx.startActivity(
                android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse(item.url))
            )
        }
        return
    }
    val i = android.content.Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, item.url)
        putExtra(WebViewActivity.EXTRA_NAME, item.name)
        putExtra(WebViewActivity.EXTRA_CAT, item.cat)
        putExtra(WebViewActivity.EXTRA_SUB, item.sub)
        putExtra(WebViewActivity.EXTRA_DESC, item.desc)
        putExtra(WebViewActivity.EXTRA_ICON, item.icon)
        putExtra(WebViewActivity.EXTRA_ID, item.id)
        putExtra(WebViewActivity.EXTRA_TAGS, item.tags.joinToString("|"))
        putExtra(WebViewActivity.EXTRA_STATUS, item.status)
        putExtra(WebViewActivity.EXTRA_ALT_NAME, item.altName)
        putExtra(WebViewActivity.EXTRA_ALT_URL, item.altUrl)
        putExtra(WebViewActivity.EXTRA_DATA_VER, item.dataVer)
    }
    runCatching { ctx.startActivity(i) }
}

@Composable
private fun NavRow(item: NavItem, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                if (isDown(item.status)) {
                    Toast.makeText(ctx, "最近一次巡检未连通，可试备用入口", Toast.LENGTH_SHORT).show()
                }
                onClick()
            }
            .alpha(if (isDown(item.status)) 0.55f else 1f)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        // 底层色块（首字母），远程图标加载成功后覆盖上去
        Box(
            modifier = Modifier
                .size(42.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(colorOf(item.name)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (item.name.isNotEmpty()) item.name.substring(0, 1) else "?",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
            if (item.icon.isNotBlank()) {
                // 图标随包内置（assets/icons/<id>.webp），不依赖网络；
                // 少数缺失的条目保持首字母色块，这是设计内的降级。
                val req = remember(item.id, item.iconLocal) {
                    ImageRequest.Builder(ctx)
                        .data(
                            if (item.iconLocal) "file:///android_asset/icons/" + item.id + ".webp"
                            else "https://cdn.jsdelivr.net/gh/3208259164/XuetongNavigator@main/icons/" + item.id + ".webp" +
                                (if (item.dataVer.isNotBlank()) "?v=" + item.dataVer else "")
                        )
                        .build()
                }
                AsyncImage(
                    model = req,
                    contentDescription = null,
                    modifier = Modifier.matchParentSize(),
                    contentScale = ContentScale.Crop
                )
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                val lab = statusLabel(item.status)
                if (lab.isNotBlank()) {
                    Text(
                        text = lab,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.padding(start = 6.dp)
                    )
                }
            }
            val sub = buildString {
                if (item.cat.isNotBlank()) append(item.cat)
                if (item.sub.isNotBlank()) { if (isNotEmpty()) append(" · "); append(item.sub) }
                if (item.desc.isNotBlank()) { if (isNotEmpty()) append("  "); append(item.desc) }
            }
            if (sub.isNotBlank()) {
                Text(
                    text = sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

        }
    }
}


/** 全局搜索命中的一条：title 主标题，sub 副信息，desc 简介，source 来源 */
private data class GlobalHit(val title: String, val sub: String, val desc: String, val source: String)

private fun loadGlobalBooks(ctx: Context): List<GlobalHit> = runCatching {
    val arr = JSONObject(NavStore.assetText(ctx, "books.json")).optJSONArray("books")
        ?: return@runCatching emptyList<GlobalHit>()
    val out = ArrayList<GlobalHit>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val sub = listOf(o.optString("author"), o.optString("tag"))
            .filter { it.isNotBlank() }.joinToString(" · ")
        out.add(GlobalHit(o.optString("title"), sub, o.optString("desc"), "书库"))
    }
    out
}.getOrDefault(emptyList())

private fun loadGlobalGuides(ctx: Context): List<GlobalHit> = runCatching {
    val arr = JSONObject(NavStore.assetText(ctx, "guides.json")).optJSONArray("items")
        ?: return@runCatching emptyList<GlobalHit>()
    val out = ArrayList<GlobalHit>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val min = o.optInt("minutes", 0)
        out.add(
            GlobalHit(
                o.optString("title"),
                if (min > 0) "约 $min 分钟" else "",
                o.optString("summary"),
                "指南"
            )
        )
    }
    out
}.getOrDefault(emptyList())

private fun loadGlobalTools(ctx: Context): List<GlobalHit> = runCatching {
    val arr = JSONObject(NavStore.assetText(ctx, "security.json")).optJSONArray("items")
        ?: return@runCatching emptyList<GlobalHit>()
    val out = ArrayList<GlobalHit>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        out.add(GlobalHit(o.optString("name"), o.optString("cat_zh"), o.optString("desc"), "隐私工具"))
    }
    out
}.getOrDefault(emptyList())

/** 同义词分组，与网站首页搜索同一套。组内任意词可互相命中 */
private val SYN_GROUPS = listOf(
    listOf("网盘", "云盘", "磁盘", "夸克", "阿里云盘", "百度网盘", "迅雷"),
    listOf("电影", "影视", "影院", "追剧", "电视剧", "看片"),
    listOf("书籍", "电子书", "图书", "读书", "阅读", "书库"),
    listOf("工具", "软件", "工具箱", "在线工具", "应用"),
    listOf("AI", "人工智能", "大模型", "GPT", "智能"),
    listOf("音乐", "歌曲", "听歌", "无损", "音频"),
    listOf("动漫", "番剧", "二次元", "漫画", "追番"),
    listOf("图片", "壁纸", "图库", "素材", "图标"),
    listOf("教程", "学习", "课程", "文档", "公开课"),
    listOf("搜索", "磁力", "引擎", "索引", "聚合"),
    listOf("游戏", "单机", "手游", "小游戏"),
    listOf("开源", "github", "gitee", "代码", "社区"),
    listOf("学术", "论文", "期刊", "文献", "科研"),
    listOf("翻译", "词典", "外语", "语言")
)

/** 同义词扩展：单字不扩展，避免把全部结果都带出来 */
private fun expandTerms(q: String): List<String> {
    val out = ArrayList<String>()
    out.add(q)
    if (q.length < 2) return out
    for (g in SYN_GROUPS) {
        if (g.any { term -> term.equals(q, true) || q.contains(term, true) || term.contains(q, true) }) {
            for (t in g) if (out.none { it.equals(t, true) }) out.add(t)
        }
    }
    return out
}

@Composable
private fun GlobalRow(h: GlobalHit, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(
                h.title,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (h.sub.isNotBlank()) {
                Text(
                    h.sub,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (h.desc.isNotBlank()) {
                Text(
                    h.desc,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Spacer(Modifier.width(10.dp))
        Text(
            h.source,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary
        )
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
}
