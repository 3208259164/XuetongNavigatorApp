/*
 * 学通导航 - 自建站点登录页（0.1.80 起；0.1.82 改为云盘账号式：自动抓取 + 多域）
 *
 * 用户自己添加一个站点 → 点「去登录」→ 全屏浏览器（FullWebScreen）打开该站，用户本人登录 →
 * 关闭浏览器回来时自动读 cookie（不用手点），并把这次实际停留过的域名记进站点（域名轮换也能读到）。
 * 之后自定义书源按域名自动带上该站 cookie（见 SiteAuthStore.cookieForUrl）。
 * App 不保存账号密码、不做登录表单。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.webkit.CookieManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import com.yunx.app.data.book.CustomSite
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

@Composable
fun SiteLoginScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var sites by remember { mutableStateOf(SiteAuthStore.load(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var home by remember { mutableStateOf("") }
    var loginUrl by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    // 正在全屏登录的站点（非空时整屏切到 FullWebScreen）
    var webSite by remember { mutableStateOf<CustomSite?>(null) }

    val ws = webSite
    if (ws != null) {
        FullWebScreen(url = ws.startUrl, onClose = { lastUrl ->
            val merged = harvestCookies(ctx, ws, lastUrl)
            webSite = null
            sites = SiteAuthStore.load(ctx)
            msg = if (merged.isBlank()) {
                "已关闭浏览器，但没读到 cookie：确认已在页面里登录成功再返回"
            } else {
                "已自动保存「${ws.name}」的登录态（cookie ${merged.length} 字符）"
            }
        })
        return
    }

    BackHandler(enabled = true) { if (showAdd) showAdd = false else onBack() }

    if (showAdd) {
        Column(Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showAdd = false }) { Text("返回") }
                Text(
                    "添加站点",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "填你想登录的网站（例如图书馆读者入口）。点「去登录」后用全屏浏览器打开，你自己登录，关掉浏览器时自动保存登录态；App 不保存账号密码。之后自定义书源按域名自动带上这份登录态。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                placeholder = { Text("名称（如 我的图书馆）") },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            )
            OutlinedTextField(
                value = home, onValueChange = { home = it }, singleLine = true,
                placeholder = { Text("站点地址，如 https://example.com/") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            OutlinedTextField(
                value = loginUrl, onValueChange = { loginUrl = it }, singleLine = true,
                placeholder = { Text("登录页地址（可留空，默认打开站点地址）") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    if (home.isBlank()) {
                        msg = "站点地址不能为空"
                        return@TextButton
                    }
                    val added = SiteAuthStore.add(ctx, name, home, loginUrl)
                    if (added == null) {
                        msg = "添加失败：地址不合法或这个域名已经添加过了"
                    } else {
                        sites = SiteAuthStore.load(ctx)
                        name = ""; home = ""; loginUrl = ""
                        msg = ""
                        showAdd = false
                    }
                }) { Text("保存") }
                if (msg.isNotBlank()) {
                    Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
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
            TextButton(onClick = { showAdd = true; msg = "" }) { Text("添加") }
        }
        Text(
            "点「去登录」用全屏浏览器打开该站，你登录完关掉浏览器时会自动读取并保存登录态（换过域名也能读到，会记住实际登录的域）。App 不保存账号密码。",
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
                "还没有添加站点。点右上角「添加」，填一个你想登录的网站即可。",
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
}

@Composable
private fun SiteRow(
    site: CustomSite,
    onLogin: () -> Unit,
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
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            TextButton(onClick = onLogin) { Text("去登录") }
            TextButton(onClick = onRead) { Text("读取登录态") }
            if (site.loggedIn) TextButton(onClick = onClear) { Text("清除登录") }
            TextButton(onClick = onDelete) { Text("删除") }
        }
    }
}
