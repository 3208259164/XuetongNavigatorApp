/*
 * 学通导航 - 自建站点登录页（0.1.80 起；0.1.82 自动抓取 + 多域；0.1.84 照云析云盘账号页那套重做）
 *
 * 用户只填一个站点地址（名称自动取域名）→ 点去登录进全屏登录页：
 *   顶部只有← 返回 / 手动输入 Cookie 图标 / 保存，进入即弹一次登录教程，
 *   页面里用户自己登录；轮询 Cookie 检测到新的登录态（且稳定两次）就自动保存并返回；
 *   检测不到可点右上角保存，或点粘贴图标手动输入 Cookie。
 * App 不预置任何站点、不保存账号密码、不做登录表单、不内置任何站点规则。
 */

package com.yunx.app.ui.screens

import android.annotation.SuppressLint
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.outlined.ContentPaste
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.viewinterop.AndroidView
import com.yunx.app.data.book.CustomSite
import com.yunx.app.data.book.SiteAuthStore
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 读 cookie（不保存）：站点所有已知域 + 这次最后停留地址都试一遍，合并成一个 cookie 串，同时返回有 cookie 的域名 */
private fun collectCookies(site: CustomSite, lastUrl: String): Pair<String, List<String>> {
    val urls = LinkedHashSet<String>()
    urls.add(site.homeUrl)
    if (site.loginUrl.isNotBlank()) urls.add(site.loginUrl)
    if (lastUrl.isNotBlank()) urls.add(lastUrl)
    site.allHosts().forEach { h -> urls.add("https://$h/") }
    val cm = CookieManager.getInstance()
    val parts = ArrayList<String>()
    val hosts = ArrayList<String>()
    urls.forEach { u ->
        val ck = runCatching { cm.getCookie(u) }.getOrNull().orEmpty()
        if (ck.isNotBlank()) {
            parts.add(ck)
            SiteAuthStore.hostOf(u).takeIf { it.isNotBlank() }?.let { hosts.add(it) }
        }
    }
    return SiteAuthStore.mergeCookies(parts) to hosts
}

/** 读 cookie 并保存（顺便把读到 cookie 的域名补记进站点，域名轮换后下次也能读到）；返回合并后的 cookie 串 */
private fun harvestCookies(ctx: Context, site: CustomSite, lastUrl: String): String {
    val (merged, hosts) = collectCookies(site, lastUrl)
    if (merged.isBlank()) return ""
    SiteAuthStore.saveCookies(ctx, site.id, merged)
    SiteAuthStore.addHosts(ctx, site.id, hosts)
    runCatching { CookieManager.getInstance().flush() }
    return merged
}

/** cookie 串归一化（排序去重），用于判断和进页面时的基线比有没有变化 */
private fun normCookie(s: String): String =
    s.split(';').map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString("; ")

/** 读系统剪贴板（Android 10+ 只在前台可读，读不到返回空串） */
private fun readClipboard(ctx: Context): String = runCatching {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty().trim()
}.getOrDefault("")

@Composable
fun SiteLoginScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var sites by remember { mutableStateOf(SiteAuthStore.load(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var home by remember { mutableStateOf("") }
    var addMsg by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var webSite by remember { mutableStateOf<CustomSite?>(null) }

    val ws = webSite
    if (ws != null) {
        SiteLoginWebScreen(site = ws, onDone = { note ->
            webSite = null
            sites = SiteAuthStore.load(ctx)
            msg = note
        })
        return
    }

    BackHandler(enabled = true) { if (showAdd) showAdd = false else onBack() }

    if (showAdd) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showAdd = false; addMsg = "" }) { Text("返回") }
                Text(
                    "添加站点",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "只贴一个网址就行，名称自动用域名。添加后点去登录，在全屏页面里用你自己的账号登录，登录成功会自动保存登录态。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = home, onValueChange = { home = it }, singleLine = true,
                placeholder = { Text("站点地址，如 https://example.com/") },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val u = SiteAuthStore.normUrl(home)
                    if (u.isBlank() || SiteAuthStore.hostOf(u).isBlank()) {
                        addMsg = "地址不合法，请填像 https://example.com/ 这样的网址"
                        return@TextButton
                    }
                    val added = SiteAuthStore.add(ctx, "", u, "")
                    if (added == null) {
                        addMsg = "这个域名已经添加过了"
                    } else {
                        sites = SiteAuthStore.load(ctx)
                        home = ""
                        addMsg = ""
                        showAdd = false
                        msg = "已添加 ${added.name}，点 去登录 登录它"
                    }
                }) { Text("保存") }
                if (addMsg.isNotBlank()) {
                    Text(addMsg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "站点登录",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showAdd = true; addMsg = ""; msg = "" }) { Text("添加") }
        }
        Text(
            "点 去登录 打开该站并自己登录，登录成功会自动检测并保存登录态；读不到时点右上角保存，或点粘贴图标手动输入 Cookie。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        if (msg.isNotBlank()) {
            Text(
                msg,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp)
            )
        }
        if (sites.isEmpty()) {
            Text(
                "还没有添加站点。点右上角 添加，贴一个网址即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(sites, key = { it.id }) { s ->
                SiteRow(
                    site = s,
                    onLogin = { webSite = s; msg = "" },
                    onPaste = {
                        val ck = readClipboard(ctx)
                        if (ck.isBlank()) {
                            msg = "剪贴板是空的：先在浏览器里复制整段 cookie 再回来粘贴"
                        } else if (!ck.contains("=")) {
                            msg = "剪贴板内容不像 cookie（应含 名称=值）"
                        } else {
                            val ok = SiteAuthStore.saveCookies(ctx, s.id, ck)
                            sites = SiteAuthStore.load(ctx)
                            msg = if (ok) "已保存粘贴的 cookie（${ck.length} 字符）" else "保存失败：cookie 为空"
                        }
                    },
                    onRead = {
                        val merged = harvestCookies(ctx, s, "")
                        sites = SiteAuthStore.load(ctx)
                        msg = if (merged.isBlank()) {
                            "没读到登录 cookie：先点 去登录 在页面里完成登录，再回来读"
                        } else {
                            "已保存 ${s.name} 的登录态（cookie ${merged.length} 字符）"
                        }
                    },
                    onClear = {
                        SiteAuthStore.clearCookies(ctx, s.id)
                        sites = SiteAuthStore.load(ctx)
                        msg = "已清除 ${s.name} 的登录态"
                    },
                    onDelete = {
                        SiteAuthStore.remove(ctx, s.id)
                        sites = SiteAuthStore.load(ctx)
                        msg = "已删除 ${s.name}"
                    }
                )
                HorizontalDivider()
            }
        }
    }
}

/**
 * 全屏登录页（照云析夸克登录页那套）：
 * 顶部← 返回 / 手动输入 Cookie 图标 / 保存，主体全屏 WebView，进入即弹登录教程；
 * 轮询 Cookie 自动检测登录成功并保存。
 */
@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SiteLoginWebScreen(site: CustomSite, onDone: (String) -> Unit) {
    val ctx = LocalContext.current
    var showTut by remember { mutableStateOf(!SiteAuthStore.tutSeen(ctx)) }
    var saving by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf("") }
    var showCookieDialog by remember { mutableStateOf(false) }
    var cookieInput by remember { mutableStateOf("") }
    var lastUrl by remember { mutableStateOf(site.startUrl) }
    var webRef by remember { mutableStateOf<WebView?>(null) }
    var finished by remember { mutableStateOf(false) }

    val finish: (String) -> Unit = { m ->
        if (!finished) {
            finished = true
            onDone(m)
        }
    }

    // 右上角保存：手动抓一次 cookie 保存（自动检测没触发时的兜底）
    val saveNow: () -> Unit = {
        if (!saving) {
            saving = true
            val merged = harvestCookies(ctx, site, webRef?.url ?: lastUrl)
            saving = false
            if (merged.isBlank()) {
                note = "没读到 cookie：确认已在页面里登录成功；也可以点右上角粘贴图标手动输入 Cookie"
            } else {
                finish("已保存 " + site.name + " 的登录态（cookie " + merged.length + " 字符）")
            }
        }
    }

    // 离开时抓一次（用户可能已登录但自动检测没触发）
    val backWithSave: () -> Unit = {
        val merged = harvestCookies(ctx, site, webRef?.url ?: lastUrl)
        finish(
            if (merged.isBlank()) "已返回：没读到登录 cookie（确认已在页面里登录成功）"
            else "已保存 " + site.name + " 的登录态（cookie " + merged.length + " 字符）"
        )
    }

    // 自动登录检测：进页面先记 cookie 基线，之后轮询；出现与基线不同的登录态且稳定两次 → 自动保存
    LaunchedEffect(Unit) {
        delay(1500)
        val base = normCookie(collectCookies(site, webRef?.url ?: site.startUrl).first)
        var lastSeen = ""
        var stable = 0
        while (!finished) {
            delay(1500)
            if (finished || saving || showCookieDialog) continue
            val cur = normCookie(collectCookies(site, webRef?.url ?: lastUrl).first)
            if (cur.isBlank() || cur == base) {
                stable = 0
                lastSeen = ""
                continue
            }
            if (cur == lastSeen) stable++ else {
                lastSeen = cur
                stable = 1
            }
            if (stable >= 2) {
                val merged = harvestCookies(ctx, site, webRef?.url ?: lastUrl)
                if (merged.isNotBlank()) {
                    finish("检测到登录成功，已自动保存" + site.name + "的登录态（cookie " + merged.length + " 字符）")
                    break
                } else {
                    stable = 0
                }
            }
        }
    }

    BackHandler(enabled = true) {
        val w = webRef
        if (w != null && w.canGoBack()) w.goBack() else backWithSave()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        site.name,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                },
                navigationIcon = {
                    IconButton(onClick = { backWithSave() }) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { if (!saving) showCookieDialog = true }) {
                        Icon(Icons.Outlined.ContentPaste, contentDescription = "手动输入 Cookie")
                    }
                    TextButton(onClick = { saveNow() }) { Text("保存") }
                }
            )
        }
    ) { inner ->
        Box(Modifier.fillMaxSize().padding(inner)) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    WebView(c).apply {
                        setBackgroundColor(android.graphics.Color.WHITE)
                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = true
                            databaseEnabled = true
                            loadWithOverviewMode = true
                            useWideViewPort = true
                            builtInZoomControls = true
                            displayZoomControls = false
                            mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                            mediaPlaybackRequiresUserGesture = false
                            userAgentString = userAgentString.replace("; wv", "")
                        }
                        runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) }
                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                                val u = request?.url ?: return false
                                val scheme = u.scheme ?: return false
                                if (scheme != "http" && scheme != "https") {
                                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                                    return true
                                }
                                return false
                            }

                            override fun onPageStarted(view: WebView?, u: String?, f: Bitmap?) {
                                if (!u.isNullOrBlank()) lastUrl = u
                            }

                            override fun doUpdateVisitedHistory(view: WebView?, u: String?, isReload: Boolean) {
                                if (!u.isNullOrBlank()) lastUrl = u
                            }
                        }
                        webChromeClient = WebChromeClient()
                        webRef = this
                        loadUrl(site.startUrl)
                    }
                }
            )
            if (note.isNotBlank()) {
                Text(
                    note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp)
                )
            }
        }
    }

    // 登录教程弹窗（进入页面即展示一次）
    if (showTut) {
        AlertDialog(
            onDismissRequest = {
                showTut = false
                SiteAuthStore.markTutSeen(ctx)
            },
            title = { Text("登录教程") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("1. 在站点登录里贴该站网址添加（只填网址，名称自动用域名）", style = MaterialTheme.typography.bodySmall)
                    Text("2. 点 去登录，在全屏页面里用你自己的账号登录", style = MaterialTheme.typography.bodySmall)
                    Text("3. 登录完成后会自动检测并保存登录态，页面自己关掉", style = MaterialTheme.typography.bodySmall)
                    Text("4. 没检测到可点右上角 保存；也可以点右上角粘贴图标手动输入 Cookie", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "登录态只存在本机；App 不保存账号密码，不做登录表单。",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    showTut = false
                    SiteAuthStore.markTutSeen(ctx)
                }) { Text("知道了") }
            }
        )
    }

    // 手动输入 Cookie 弹窗（照夸克登录页）
    if (showCookieDialog) {
        AlertDialog(
            onDismissRequest = { showCookieDialog = false },
            title = { Text("手动输入 Cookie") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        "从网页登录态复制完整的 Cookie（形如 名称=值; 名称=值），粘到这里保存。",
                        style = MaterialTheme.typography.bodySmall
                    )
                    OutlinedTextField(
                        value = cookieInput, onValueChange = { cookieInput = it },
                        placeholder = { Text("粘贴 Cookie...") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = cookieInput.trim().contains("="),
                    onClick = {
                        val ck = cookieInput.trim()
                        if (SiteAuthStore.saveCookies(ctx, site.id, cookieText(cookieInput))) {
                            showCookieDialog = false
                            finish("已保存粘贴的 Cookie（" + ck.length + " 字符）")
                        } else {
                            note = "保存失败：Cookie 为空"
                        }
                    }
                ) { Text("保存") }
            },
            dismissButton = { TextButton(onClick = { showCookieDialog = false }) { Text("取消") } }
        )
    }
}

/** 用户从浏览器复制的 Cookie 可能带Cookie:前缀，去掉 */
private fun cookieText(raw: String): String {
    val t = raw.trim()
    if (t.startsWith("Cookie:", true)) return t.substring(7).trim()
    return t
}

@Composable
private fun SiteRow(
    site: CustomSite,
    onLogin: () -> Unit,
    onPaste: () -> Unit,
    onRead: () -> Unit,
    onClear: () -> Unit,
    onDelete: () -> Unit
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                site.name,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                if (site.loggedIn) "已登录 · cookie ${site.cookieLen} 字符" else "未登录",
                style = MaterialTheme.typography.labelSmall,
                color = if (site.loggedIn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Text(
            site.homeUrl,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp)
        )
        val hosts = site.allHosts()
        if (hosts.size > 1) {
            Text(
                "已知域：" + hosts.joinToString("、"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (site.loggedIn && site.savedAt > 0) {
            Text(
                "读取时间：" + SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(site.savedAt)),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            TextButton(onClick = onLogin) { Text("去登录") }
            TextButton(onClick = onPaste) { Text("粘贴Cookie") }
            TextButton(onClick = onRead) { Text("读取登录态") }
            if (site.loggedIn) TextButton(onClick = onClear) { Text("清除登录") }
            TextButton(onClick = onDelete) { Text("删除") }
        }
    }
}
