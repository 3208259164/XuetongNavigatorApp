/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.content.Context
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AssistChip
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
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


/** 导航条目 */
data class NavItem(
    val id: String,
    val name: String,
    val url: String,
    val cat: String,
    val sub: String,
    val desc: String,
    val icon: String,
    val tags: List<String> = emptyList()
)

private fun loadNavItems(ctx: Context): List<NavItem> {
    val txt = NavStore.readText(ctx)
    val arr = JSONObject(txt).getJSONArray("links")
    val out = ArrayList<NavItem>(arr.length())
    for (i in 0 until arr.length()) {
        val o = arr.getJSONObject(i)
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
                icon = o.optString("icon").ifBlank { "icons/" + o.optString("id") + ".png" },
                tags = runCatching {
                    val a = o.optJSONArray("tags") ?: org.json.JSONArray()
                    (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
                }.getOrDefault(emptyList())
            )
        )
    }
    return out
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NavScreen() {
    val ctx = LocalContext.current
    var q by rememberSaveable { mutableStateOf("") }
    var cat by rememberSaveable { mutableStateOf("全部") }
    var all by remember { mutableStateOf<List<NavItem>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }
    var dataStamp by remember { mutableStateOf("") }
    var sel by remember { mutableStateOf<NavItem?>(null) }
    var showLib by remember { mutableStateOf(false) }
    var showGuide by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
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

    val cats = remember(all) {
        val list = ArrayList<String>()
        list.add("全部")
        for (it in all) if (it.cat.isNotBlank() && !list.contains(it.cat)) list.add(it.cat)
        list
    }

    val shown = remember(q, all, cat) {
        var r = all
        if (cat != "全部") r = r.filter { it.cat == cat }
        if (q.isNotBlank()) {
            r = r.filter {
                it.name.contains(q, true) || it.desc.contains(q, true) ||
                    it.cat.contains(q, true) || it.sub.contains(q, true)
            }
        }
        r
    }

    val cur = sel
    if (cur != null) {
        NavDetail(item = cur, onBack = { sel = null })
        return
    }
    if (showLib) {
        NavLibrary { showLib = false }
        return
    }
    if (showGuide) {
        NavGuides { showGuide = false }
        return
    }

    Scaffold { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp),
                singleLine = true,
                placeholder = { Text("搜站点、分类或简介") },
                shape = RoundedCornerShape(12.dp)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AssistChip(onClick = { showLib = true }, label = { Text("书库") })
                AssistChip(onClick = { showGuide = true }, label = { Text("指南") })
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp),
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

            Text(
                text = if (err != null) "目录加载失败：$err"
                else "共 ${shown.size} 个站点" + (if (dataStamp.isNotBlank()) " · 数据 $dataStamp" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 4.dp)
            )
            HorizontalDivider()

            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.id }) { item ->
                    NavRow(item) { sel = item }
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun NavRow(item: NavItem, onClick: () -> Unit) {
    val ctx = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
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
                val req = remember(item.id) {
                    ImageRequest.Builder(ctx)
                        .data("file:///android_asset/icons/" + item.id + ".webp")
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
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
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
