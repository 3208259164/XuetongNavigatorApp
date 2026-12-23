/*
 * 学通导航 - 隐私与安全工具专题
 * 一级：九个大类卡片（与站点 security.html 同一套分法）
 * 二级：该类的工具列表
 * 图标：每类前 4 个内置在包里，其余首次显示时从站点拉取，Coil 自动磁盘缓存
 */

package com.yunx.app.ui.nav

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 九大类之一 */
private data class SecCat(
    val id: String,
    val name: String,
    val desc: String,
    val count: Int,
    val icons: List<String>,
    val slugs: List<String>,
)

/** 一个工具 */
private data class SecItem(
    val slug: String,
    val name: String,
    val catZh: String,
    val desc: String,
    val site: String,
)

private const val ICON_CDN = "https://cdn.jsdelivr.net/gh/3208259164/XuetongNavigator@main/icons/"

private fun loadCats(ctx: android.content.Context): List<SecCat> = runCatching {
    val raw = NavStore.assetText(ctx, "security-cats.json")
    if (raw.isBlank()) return@runCatching emptyList<SecCat>()
    val arr = org.json.JSONArray(raw)
    val out = ArrayList<SecCat>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val slugs = o.optJSONArray("slugs")
        val icons = o.optJSONArray("icons")
        out.add(
            SecCat(
                id = o.optString("id"),
                name = o.optString("name"),
                desc = o.optString("desc"),
                count = o.optInt("count"),
                icons = if (icons == null) emptyList() else (0 until icons.length()).map { icons.optString(it) },
                slugs = if (slugs == null) emptyList() else (0 until slugs.length()).map { slugs.optString(it) },
            )
        )
    }
    out
}.getOrDefault(emptyList())

private fun loadTools(ctx: android.content.Context): Map<String, SecItem> = runCatching {
    val raw = NavStore.assetText(ctx, "security.json")
    if (raw.isBlank()) return@runCatching emptyMap<String, SecItem>()
    val arr = JSONObject(raw).optJSONArray("items") ?: return@runCatching emptyMap<String, SecItem>()
    val out = HashMap<String, SecItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.optJSONObject(i) ?: continue
        val site = o.optString("site").ifBlank { o.optString("pt") }
        val slug = o.optString("slug")
        if (slug.isBlank()) continue
        out[slug] = SecItem(
            slug = slug,
            name = o.optString("name"),
            catZh = o.optString("cat_zh"),
            desc = o.optString("desc"),
            site = site,
        )
    }
    out
}.getOrDefault(emptyMap())

@Composable
fun NavSecurity(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var cats by remember { mutableStateOf<List<SecCat>>(emptyList()) }
    var tools by remember { mutableStateOf<Map<String, SecItem>>(emptyMap()) }
    var localIcons by remember { mutableStateOf<Set<String>>(emptySet()) }
    var sel by remember { mutableStateOf<SecCat?>(null) }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            cats = loadCats(ctx)
            tools = loadTools(ctx)
            localIcons = runCatching { ctx.assets.list("icons")?.toHashSet() ?: emptySet() }.getOrDefault(emptySet())
        }
    }

    val cur = sel
    if (cur != null) {
        BackHandler(enabled = true) { sel = null }
        SecCatPage(
            cat = cur,
            tools = tools,
            localIcons = localIcons,
            onBack = { sel = null },
        )
        return
    }

    BackHandler(enabled = true) { onBack() }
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
                Text(
                    "${cats.sumOf { it.count }} 个",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
            LazyColumn(Modifier.fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp)) {
                items(cats) { cat ->
                    SecCatCard(cat) { sel = cat }
                }
            }
        }
    }
}

@Composable
private fun SecCatCard(cat: SecCat, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .padding(bottom = 12.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .clickable { onClick() }
            .padding(14.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                cat.name,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(
                "${cat.count} 个",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.9f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
        Text(
            cat.desc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp)
        )
        if (cat.icons.isNotEmpty()) {
            Row(
                modifier = Modifier.padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                for (ic in cat.icons) {
                    AsyncImage(
                        model = "file:///android_asset/icons/" + ic,
                        contentDescription = null,
                        modifier = Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)),
                        contentScale = ContentScale.Crop
                    )
                }
            }
        }
    }
}

@Composable
private fun SecCatPage(cat: SecCat, tools: Map<String, SecItem>, localIcons: Set<String>, onBack: () -> Unit) {
    val ctx = LocalContext.current
    var q by remember { mutableStateOf("") }
    val list = remember(cat, tools, q) {
        val base = cat.slugs.mapNotNull { tools[it] }
        val k = q.trim()
        if (k.isEmpty()) base else base.filter {
            it.name.contains(k, true) || it.desc.contains(k, true) || it.catZh.contains(k, true)
        }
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
                    cat.name,
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${list.size} 个",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 2.dp),
                singleLine = true,
                placeholder = { Text("在" + cat.name + "里搜") },
                shape = RoundedCornerShape(12.dp)
            )
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) {
                items(list, key = { it.slug }) { it ->
                    val local = localIcons.contains("s-" + it.slug + ".webp")
                    val model = if (local) "file:///android_asset/icons/s-" + it.slug + ".webp"
                    else ICON_CDN + "s-" + it.slug + ".webp"
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clickable { openSecuritySite(ctx, it) }
                            .padding(horizontal = 16.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp))
                                .background(MaterialTheme.colorScheme.surfaceVariant),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                if (it.name.isNotEmpty()) it.name.substring(0, 1) else "?",
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            AsyncImage(
                                model = model,
                                contentDescription = null,
                                modifier = Modifier.matchParentSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(it.name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val sub = buildString {
                                if (it.catZh.isNotBlank()) append(it.catZh)
                                if (it.desc.isNotBlank()) {
                                    if (isNotEmpty()) append("  ")
                                    append(it.desc)
                                }
                            }
                            if (sub.isNotBlank()) {
                                Text(
                                    sub,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))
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
        putExtra(WebViewActivity.EXTRA_SUB, it.catZh)
        putExtra(WebViewActivity.EXTRA_DESC, it.desc)
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
