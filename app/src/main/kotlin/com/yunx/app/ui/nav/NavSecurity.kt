/*
 * 学通导航 - 隐私与安全工具专题
 * 数据来自包内 assets/data/security.json（PrivacyTools.io，CC0），断网可用。
 */

package com.yunx.app.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 一条专题工具 */
private data class SecItem(
    val name: String,
    val catZh: String,
    val gname: String,
    val gid: String,
    val desc: String,
    val site: String,
)

private fun loadSecurity(ctx: android.content.Context): List<SecItem> = runCatching {
    val raw = NavStore.assetText(ctx, "security.json")
    if (raw.isBlank()) return@runCatching emptyList<SecItem>()
    val arr = JSONObject(raw).optJSONArray("items") ?: return@runCatching emptyList<SecItem>()
    val out = ArrayList<SecItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val site = o.optString("site").ifBlank { o.optString("pt") }
        if (site.isBlank()) continue
        out.add(
            SecItem(
                name = o.optString("name"),
                catZh = o.optString("cat_zh"),
                gname = o.optString("gname").ifBlank { "其他" },
                gid = o.optString("gid"),
                desc = o.optString("desc"),
                site = site,
            )
        )
    }
    out
}.getOrDefault(emptyList())

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavSecurity(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    var q by remember { mutableStateOf("") }
    var all by remember { mutableStateOf<List<SecItem>>(emptyList()) }

    LaunchedEffect(Unit) {
        all = withContext(Dispatchers.IO) { loadSecurity(ctx) }
    }

    val shown = remember(q, all) {
        val k = q.trim()
        if (k.isEmpty()) all
        else all.filter {
            it.name.contains(k, true) || it.catZh.contains(k, true) ||
                it.gname.contains(k, true) || it.desc.contains(k, true)
        }
    }

    val groups = remember(shown) {
        val m = LinkedHashMap<String, MutableList<SecItem>>()
        for (it in shown) m.getOrPut(it.gname) { ArrayList() }.add(it)
        m
    }

    Scaffold { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, top = 2.dp, end = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "隐私与安全工具",
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
            }
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                singleLine = true,
                placeholder = { Text("搜工具、分类或说明") },
                shape = RoundedCornerShape(12.dp)
            )
            Text(
                text = "共 ${shown.size} 款 · 数据来自 PrivacyTools",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) {
                for ((g, list) in groups) {
                    item(key = "h-" + g) {
                        Text(
                            text = g + "   " + list.size,
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                        )
                    }
                    items(list) { it ->
                        SecRow(it) { openSecuritySite(ctx, it) }
                    }
                }
            }
        }
    }
}

private fun openSecuritySite(ctx: android.content.Context, it: SecItem) {
    val i = android.content.Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, it.site)
        putExtra(WebViewActivity.EXTRA_NAME, it.name)
        putExtra(WebViewActivity.EXTRA_CAT, "隐私与安全")
        putExtra(WebViewActivity.EXTRA_SUB, it.gname)
        putExtra(WebViewActivity.EXTRA_DESC, it.desc)
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}

@Composable
private fun SecRow(item: SecItem, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 16.dp, vertical = 9.dp)
    ) {
        Text(
            item.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
        val sub = buildString {
            if (item.catZh.isNotBlank()) append(item.catZh)
            if (item.desc.isNotBlank()) {
                if (isNotEmpty()) append("  ")
                append(item.desc)
            }
        }
        if (sub.isNotBlank()) {
            Text(
                sub,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
        HorizontalDivider(
            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}
