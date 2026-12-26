/*
 * 学通导航 - 自建站点登录页（0.1.80）
 *
 * 用户在账号页进来，自己添加一个站点（图书馆读者入口、想登录的内置浏览器站点等）：
 * 「去登录」→ 内置浏览器打开该站官方登录页，用户自己在页面里完成登录；
 * 返回后点「读取登录态」→ CookieManager 读该域 cookie 存到本机私有 prefs，之后自定义书源请求会带上它。
 * App 不保存账号密码、不做登录表单。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import android.webkit.CookieManager
import android.widget.Toast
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
import com.yunx.app.ui.nav.WebViewActivity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SiteLoginScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var sites by remember { mutableStateOf(SiteAuthStore.load(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var home by remember { mutableStateOf("") }
    var loginUrl by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }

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
                "填你想登录的网站（例如图书馆读者入口）。登录在内置浏览器里由你本人完成，App 不保存账号密码，只在你点「读取登录态」时保存该站 cookie；自定义书源可以选用这份登录态。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                placeholder = { Text("名称（如 国家数字图书馆）") },
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp)
            )
            OutlinedTextField(
                value = home, onValueChange = { home = it }, singleLine = true,
                placeholder = { Text("站点地址，如 https://read.nlc.cn/") },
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
            "点「去登录」在内置浏览器里打开该站官方登录页，你自己登录完回来点「读取登录态」，cookie 存在本机，供自定义书源选用。App 不保存账号密码。",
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
                    onLogin = { openSiteLoginWeb(ctx, s) },
                    onRead = {
                        val ck = runCatching { CookieManager.getInstance().getCookie(s.homeUrl) }.getOrNull().orEmpty()
                        if (ck.isBlank()) {
                            msg = "没读到登录 cookie：先在打开的页面里完成登录，再回来点「读取登录态」"
                        } else {
                            val ok = SiteAuthStore.saveCookies(ctx, s.id, ck)
                            runCatching { CookieManager.getInstance().flush() }
                            sites = SiteAuthStore.load(ctx)
                            msg = if (ok) "已保存「${s.name}」的登录态（cookie ${ck.length} 字符）" else "保存失败"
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

private fun openSiteLoginWeb(ctx: Context, site: CustomSite) {
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, site.startUrl)
        putExtra(WebViewActivity.EXTRA_NAME, site.name)
        putExtra(WebViewActivity.EXTRA_CAT, "账号")
        putExtra(WebViewActivity.EXTRA_SUB, "站点登录")
        putExtra(WebViewActivity.EXTRA_DESC, "自建站点登录")
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching {
        ctx.startActivity(i)
    }.onFailure { Toast.makeText(ctx, "打不开内置浏览器", Toast.LENGTH_SHORT).show() }
}
