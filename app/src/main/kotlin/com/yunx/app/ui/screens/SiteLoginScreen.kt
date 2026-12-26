/*
 * 学通导航 - 自建站点登录页（0.1.80 起；0.1.82 自动抓取 + 多域；0.1.83 只填一个地址 + 登录教程 + 探测书源）
 *
 * 用户只填一个站点地址（名称自动取域名）→ 首次进入弹「登录教程」→ 点「去登录」全屏浏览器打开该站，
 * 用户本人登录 → 关闭浏览器回来时自动读 cookie（换过域名也读得到），读不到可点「粘贴Cookie」。
 * 每行还有「探测书源」：带着记录器打开全屏浏览器，用户在站内搜一次关键词后返回，
 * 自动从网页发出的请求里找出搜索接口并生成书源（预览确认后保存），书源与该站点关联（强制带 cookie）。
 * App 不预置任何站点、不保存账号密码、不做登录表单。
 */

package com.yunx.app.ui.screens

import android.content.ClipboardManager
import android.content.Context
import android.webkit.CookieManager
import android.widget.Toast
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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import com.yunx.app.data.book.ApiDetector
import com.yunx.app.data.book.BookHit
import com.yunx.app.data.book.BookParsers
import com.yunx.app.data.book.CustomBookSourceStore
import com.yunx.app.data.book.CustomSite
import com.yunx.app.data.book.DetectedSearch
import com.yunx.app.data.book.NetRecorder
import com.yunx.app.data.book.SiteAuthStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 读 cookie：把站点所有已知域 + 这次最后停留地址都试一遍，合并成一个 cookie 串。
 * 读到就保存，并把「读到 cookie 的域名」补记进站点（域名轮换后下次也能读到）。
 * 返回合并后的 cookie 串（读不到返回空串）。
 */
private fun harvestCookies(ctx: Context, site: CustomSite, lastUrl: String): String {
    val urls = LinkedHashSet<String>()
    urls.add(site.homeUrl)
    if (site.loginUrl.isNotBlank()) urls.add(site.loginUrl)
    if (lastUrl.isNotBlank()) urls.add(lastUrl)
    site.allHosts().forEach { h -> urls.add("https://$h/") }
    val cm = CookieManager.getInstance()
    val parts = ArrayList<String>()
    val hostsWithCookie = ArrayList<String>()
    urls.forEach { u ->
        val ck = runCatching { cm.getCookie(u) }.getOrNull().orEmpty()
        if (ck.isNotBlank()) {
            parts.add(ck)
            SiteAuthStore.hostOf(u).takeIf { it.isNotBlank() }?.let { hostsWithCookie.add(it) }
        }
    }
    val merged = SiteAuthStore.mergeCookies(parts)
    if (merged.isBlank()) return ""
    SiteAuthStore.saveCookies(ctx, site.id, merged)
    SiteAuthStore.addHosts(ctx, site.id, hostsWithCookie)
    runCatching { cm.flush() }
    return merged
}

/** 读系统剪贴板（Android 10+ 只在前台可读，读不到返回空串） */
private fun readClipboard(ctx: Context): String = runCatching {
    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = cm.primaryClip ?: return ""
    if (clip.itemCount == 0) return ""
    clip.getItemAt(0).coerceToText(ctx)?.toString().orEmpty().trim()
}.getOrDefault("")

/** 探测结果预览 */
private data class DetectPreview(
    val site: CustomSite,
    val detected: DetectedSearch,
    val hits: List<BookHit>
)

@Composable
fun SiteLoginScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var sites by remember { mutableStateOf(SiteAuthStore.load(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var home by remember { mutableStateOf("") }
    var addMsg by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    // 正在全屏打开的站点；webRecord=true 表示「探测书源」模式（记录网页请求）
    var webSite by remember { mutableStateOf<CustomSite?>(null) }
    var webRecord by remember { mutableStateOf(false) }
    // 首次进入弹登录教程
    var showTut by remember { mutableStateOf(!SiteAuthStore.tutSeen(ctx)) }
    // 探测流程：问关键词 → 预览
    var askKwSite by remember { mutableStateOf<CustomSite?>(null) }
    var kw by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<DetectPreview?>(null) }

    val doDetect: (CustomSite) -> Unit = { site ->
        val k = kw.trim()
        askKwSite = null
        val logs = NetRecorder.snapshot()
        val d = if (k.isBlank()) null else ApiDetector.detect(logs, k)
        if (d == null) {
            msg = "没探测到搜索接口：该站的搜索可能不是网页直接发 JSON 请求，或关键词被加密。" +
                "请确认已在页面里点了搜索并出了结果再返回，也可到公版电子书右上角「书源」手动填写。"
        } else {
            val src = ApiDetector.toSource(d, site.name + " · 搜索", site.id)
            val hits = logs.asReversed().firstNotNullOfOrNull { e ->
                runCatching { BookParsers.parseCustomList(e.resp, src) }.getOrNull()?.takeIf { it.isNotEmpty() }
            } ?: emptyList()
            preview = DetectPreview(site, d, hits)
        }
    }

    val ws = webSite
    if (ws != null) {
        FullWebScreen(url = ws.startUrl, record = webRecord, onClose = { lastUrl ->
            val merged = harvestCookies(ctx, ws, lastUrl)
            val rec = webRecord
            webSite = null
            webRecord = false
            sites = SiteAuthStore.load(ctx)
            val ckNote = if (merged.isBlank()) {
                "没读到 cookie：确认已在页面里登录成功（读不到可点「粘贴Cookie」）"
            } else {
                "已保存「${ws.name}」的登录态（cookie ${merged.length} 字符）"
            }
            if (rec) {
                kw = ""
                askKwSite = ws
                msg = ckNote + "；接着输入刚才在站内搜的关键词，自动生成书源"
            } else {
                msg = ckNote
            }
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
                "只贴一个网址就行（名称自动用域名），登录页也不用填。添加后点「去登录」，用页面里的账号自己登录，回来自动保存登录态；之后用「探测书源」就能在这个站里搜书。",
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
                        msg = "已添加「${added.name}」，点「去登录」登录它"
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
                "自建站点登录",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showAdd = true; addMsg = ""; msg = "" }) { Text("添加") }
        }
        Text(
            "点「去登录」打开该站，你登录完关掉浏览器时会自动保存登录态（换过域名也能读到）；要在这里搜书，点「探测书源」：在里面搜一次书再返回，自动生成书源。",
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
                "还没有添加站点。点右上角「添加」，贴一个网址即可。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(sites, key = { it.id }) { s ->
                SiteRow(
                    site = s,
                    onLogin = { webRecord = false; webSite = s; msg = "" },
                    onDetect = {
                        webRecord = true
                        webSite = s
                        msg = ""
                        runCatching {
                            Toast.makeText(ctx, "打开后在站内搜一次书，再点左上角 ← 返回，就能自动生成书源", Toast.LENGTH_LONG).show()
                        }
                    },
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
                            "没读到登录 cookie：先点「去登录」在页面里完成登录，再回来读"
                        } else {
                            "已保存「${s.name}」的登录态（cookie ${merged.length} 字符）"
                        }
                    },
                    onClear = {
                        SiteAuthStore.clearCookies(ctx, s.id)
                        sites = SiteAuthStore.load(ctx)
                        msg = "已清除「${s.name}」的登录态"
                    },
                    onDelete = {
                        SiteAuthStore.remove(ctx, s.id)
                        sites = SiteAuthStore.load(ctx)
                        msg = "已删除「${s.name}」"
                    }
                )
                HorizontalDivider()
            }
        }
    }

    if (showTut) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("登录教程") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("1. 贴该站网址添加（只填网址，名称自动用域名）", style = MaterialTheme.typography.bodySmall)
                    Text("2. 点「去登录」，在全屏页面里用你自己的账号登录", style = MaterialTheme.typography.bodySmall)
                    Text("3. 登录成功后在页面里搜一次书，再点左上角 ← 返回", style = MaterialTheme.typography.bodySmall)
                    Text("4. 回到这里点「探测书源」，输入刚才搜的词，就会自动生成书源", style = MaterialTheme.typography.bodySmall)
                    Text("5. 到「公版电子书」用这个书源搜书，会自动带上这份登录态", style = MaterialTheme.typography.bodySmall)
                    Text("登录态只存在本机；App 不保存账号密码。页面登录过但没自动读到 cookie 时，可点「粘贴Cookie」从剪贴板粘贴。", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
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

    val ak = askKwSite
    if (ak != null) {
        AlertDialog(
            onDismissRequest = { askKwSite = null },
            title = { Text("刚才在站内搜了什么词？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("用它找出搜索接口（输入越完整越准，和刚才在页面里搜的词保持一致）。", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(
                        value = kw, onValueChange = { kw = it }, singleLine = true,
                        placeholder = { Text("例如 红楼梦") },
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = { TextButton(onClick = { doDetect(ak) }) { Text("自动生成书源") } },
            dismissButton = { TextButton(onClick = { askKwSite = null }) { Text("取消") } }
        )
    }

    val pv = preview
    if (pv != null) {
        val d = pv.detected
        AlertDialog(
            onDismissRequest = { preview = null },
            title = { Text("探测到搜索接口") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("${d.method} ${d.searchUrl}", style = MaterialTheme.typography.labelSmall)
                    if (d.method.equals("POST", true)) {
                        Text("表单：${d.postBody}", style = MaterialTheme.typography.labelSmall)
                    }
                    Text(
                        "列表路径：${d.listPath}；标题：${d.titleField}" +
                            (if (d.authorField.isNotBlank()) "；作者：${d.authorField}" else "") +
                            (if (d.linkField.isNotBlank()) "；链接：${d.linkField}" else ""),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (pv.hits.isEmpty()) {
                        Text("预览没解析出条目，仍可保存后在电子书页试搜一次。", style = MaterialTheme.typography.bodySmall)
                    } else {
                        Text("预览（前 5 条）：", style = MaterialTheme.typography.labelSmall)
                        pv.hits.take(5).forEach { h ->
                            Text(
                                "· " + h.title + (if (h.meta.isNotBlank()) " / " + h.meta else ""),
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    val src = ApiDetector.toSource(d, pv.site.name + " · 搜索", pv.site.id)
                    val added = runCatching { CustomBookSourceStore.add(ctx, src) }.getOrNull()
                    preview = null
                    msg = if (added == null) {
                        "保存失败：这个搜索地址已经添加过了（去公版电子书右上角「书源」里查看）"
                    } else {
                        "已保存书源「${added.name}」，去公版电子书搜书试试（自动带该站登录态）"
                    }
                }) { Text("保存书源") }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("取消") } }
        )
    }
}

@Composable
private fun SiteRow(
    site: CustomSite,
    onLogin: () -> Unit,
    onDetect: () -> Unit,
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
            TextButton(onClick = onDetect) { Text("探测书源") }
            TextButton(onClick = onPaste) { Text("粘贴Cookie") }
            TextButton(onClick = onRead) { Text("读取登录态") }
            if (site.loggedIn) TextButton(onClick = onClear) { Text("清除登录") }
            TextButton(onClick = onDelete) { Text("删除") }
        }
    }
}
