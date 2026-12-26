/*
 * 学通导航 - 自定义书源管理页（0.1.80）
 *
 * 公版电子书页右上角「书源」进来：添加/删除自定义书源。
 * 每条书源由用户自己填：搜索地址（{q} 关键词、{page} 页码）、GET/POST、可选关联的自建站点登录（带 cookie）、
 * 额外请求头、以及把 JSON 响应里的列表/标题/作者/链接取出来的字段路径（路径语法同热榜配置：段后缀 [] 展开数组）。
 * App 不预置任何站点，也不替用户写解析规则。
 */

package com.yunx.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yunx.app.data.book.CustomBookSource
import com.yunx.app.data.book.CustomBookSourceStore
import com.yunx.app.data.book.SiteAuthStore

@Composable
fun BookSourceScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf(CustomBookSourceStore.load(ctx)) }
    var sites by remember { mutableStateOf(SiteAuthStore.load(ctx)) }
    var showAdd by remember { mutableStateOf(false) }
    var msg by remember { mutableStateOf("") }

    // 表单
    var name by remember { mutableStateOf("") }
    var searchUrl by remember { mutableStateOf("") }
    var method by remember { mutableStateOf("GET") }
    var postBody by remember { mutableStateOf("q={q}") }
    var siteId by remember { mutableStateOf("") }
    var headers by remember { mutableStateOf("") }
    var listPath by remember { mutableStateOf("data[]") }
    var titleField by remember { mutableStateOf("title") }
    var authorField by remember { mutableStateOf("") }
    var snippetField by remember { mutableStateOf("") }
    var linkField by remember { mutableStateOf("") }
    var linkTpl by remember { mutableStateOf("") }

    BackHandler(enabled = true) { if (showAdd) showAdd = false else onBack() }

    if (showAdd) {
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { showAdd = false }) { Text("返回") }
                Text(
                    "添加自定义书源",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
            }
            Text(
                "填一个 JSON 搜索接口。搜索地址里的 {q} 会替换成关键词（自动 URL 编码）、{page} 替换成页码；列表路径段后缀 [] 表示展开数组（如 data.list[]）。登录态的网站先在「账号 → 自建站点登录」里添加并读取。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            OutlinedTextField(
                value = name, onValueChange = { name = it }, singleLine = true,
                placeholder = { Text("书源名称（如 我的书站）") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = searchUrl, onValueChange = { searchUrl = it }, singleLine = true,
                placeholder = { Text("搜索地址，如 https://example.com/search?q={q}&page={page}") },
                modifier = Modifier.fillMaxWidth()
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = method == "GET", onClick = { method = "GET" }, label = { Text("GET") })
                FilterChip(selected = method == "POST", onClick = { method = "POST" }, label = { Text("POST") })
            }
            if (method == "POST") {
                OutlinedTextField(
                    value = postBody, onValueChange = { postBody = it }, singleLine = true,
                    placeholder = { Text("POST 表单体，如 q={q}&page={page}") },
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (sites.isNotEmpty()) {
                Text("登录态（可选）", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = siteId.isBlank(), onClick = { siteId = "" }, label = { Text("自动（按域名匹配）") })
                    sites.forEach { s ->
                        FilterChip(
                            selected = siteId == s.id,
                            onClick = { siteId = s.id },
                            label = { Text(s.name + if (s.loggedIn) "（已登录）" else "（未登录）") }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = headers, onValueChange = { headers = it },
                placeholder = { Text("额外请求头，每行一个「名: 值」（可留空）") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = listPath, onValueChange = { listPath = it }, singleLine = true,
                placeholder = { Text("列表路径，如 data[] 或 data.list[]") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = titleField, onValueChange = { titleField = it }, singleLine = true,
                placeholder = { Text("标题字段，如 title") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = authorField, onValueChange = { authorField = it }, singleLine = true,
                placeholder = { Text("作者字段（可留空）") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = snippetField, onValueChange = { snippetField = it }, singleLine = true,
                placeholder = { Text("简介字段（可留空）") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = linkField, onValueChange = { linkField = it }, singleLine = true,
                placeholder = { Text("链接/id 字段（可留空）") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = linkTpl, onValueChange = { linkTpl = it }, singleLine = true,
                placeholder = { Text("链接模板（可留空），如 https://example.com/book/{id}") },
                modifier = Modifier.fillMaxWidth()
            )
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = {
                    val added = CustomBookSourceStore.add(
                        ctx,
                        CustomBookSource(
                            id = "", name = name, searchUrl = searchUrl, method = method, postBody = postBody,
                            siteId = siteId, headers = headers, listPath = listPath, titleField = titleField,
                            authorField = authorField, snippetField = snippetField, linkField = linkField, linkTpl = linkTpl
                        )
                    )
                    if (added == null) {
                        msg = "保存失败：名称/搜索地址为空、地址不是 http(s) 开头，或这个搜索地址已经添加过"
                    } else {
                        list = CustomBookSourceStore.load(ctx)
                        name = ""; searchUrl = ""; headers = ""; authorField = ""
                        snippetField = ""; linkField = ""; linkTpl = ""; listPath = "data[]"; titleField = "title"
                        method = "GET"; postBody = "q={q}"; siteId = ""
                        msg = "已添加「${added.name}」"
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
                "自定义书源",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { showAdd = true; msg = "" }) { Text("添加") }
        }
        Text(
            "这里是你自己添加的书源，App 不预置任何站点。搜索走你填的接口；请求可选带上「账号 → 自建站点登录」里的 cookie。结果只列标题/作者，点开用内置浏览器打开（与 WebView 共用 cookie，登录过的话自然带登录态）。",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp)
        )
        if (msg.isNotBlank()) {
            Text(msg, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp))
        }
        if (list.isEmpty()) {
            Text(
                "还没有自定义书源。点右上角「添加」。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 10.dp)
            )
        }
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
            list.forEach { s ->
                // 0.1.82：没指定站点时按搜索地址域名自动匹配（SiteAuthStore.matchSite）
                val site = if (s.siteId.isNotBlank()) sites.firstOrNull { it.id == s.siteId }
                else SiteAuthStore.matchSite(sites, s.searchUrl)
                val auto = s.siteId.isBlank() && site != null
                Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            s.name,
                            style = MaterialTheme.typography.bodyLarge,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            s.method + (if (site != null) " · 登录态：" + site.name + (if (auto) "（自动）" else "") else ""),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                    Text(
                        s.searchUrl,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                    Text(
                        "列表 ${s.listPath} · 标题 ${s.titleField} · 链接 ${s.linkField.ifBlank { "无" }}${if (s.linkTpl.isNotBlank()) " → ${s.linkTpl}" else ""}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    TextButton(onClick = {
                        CustomBookSourceStore.remove(ctx, s.id)
                        list = CustomBookSourceStore.load(ctx)
                        msg = "已删除「${s.name}」"
                    }) { Text("删除") }
                }
                HorizontalDivider()
            }
        }
    }
}
