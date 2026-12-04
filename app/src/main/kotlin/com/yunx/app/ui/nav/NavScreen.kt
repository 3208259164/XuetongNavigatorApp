/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.content.Context
import android.content.Intent
import android.net.Uri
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
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject

/** 导航条目（对应站点 data/links.json 的一条） */
data class NavItem(
    val id: String,
    val name: String,
    val url: String,
    val cat: String,
    val sub: String,
    val desc: String
)

/** 从 assets/nav/links.json 读取全部条目 */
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
                desc = o.optString("desc")
            )
        )
    }
    return out
}

/** 按名字生成稳定的头像底色 */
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
    var all by remember { mutableStateOf<List<NavItem>>(emptyList()) }
    var err by remember { mutableStateOf<String?>(null) }

    var dataStamp by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            runCatching { loadNavItems(ctx) }
                .onSuccess { all = it; dataStamp = NavStore.localUpdated(ctx) }
                .onFailure { err = it.message ?: "读取失败" }
        }
        // 后台静默更新：有新版数据就重载，失败不影响使用
        if (NavStore.refresh(ctx)) {
            withContext(Dispatchers.IO) { runCatching { loadNavItems(ctx) } }
                .onSuccess { all = it; dataStamp = NavStore.localUpdated(ctx) }
        }
    }

    val shown = remember(q, all) {
        if (q.isBlank()) all
        else all.filter {
            it.name.contains(q, true) || it.desc.contains(q, true) ||
                it.cat.contains(q, true) || it.sub.contains(q, true)
        }
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(title = { Text("学通导航") })
        }
    ) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            OutlinedTextField(
                value = q,
                onValueChange = { q = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                singleLine = true,
                placeholder = { Text("搜站点、分类或简介") },
                shape = RoundedCornerShape(12.dp)
            )
            Text(
                text = if (err != null) "目录加载失败：$err"
                else "共 ${shown.size} 个站点" + (if (dataStamp.isNotBlank()) " · 数据 $dataStamp" else ""),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 2.dp)
            )
            HorizontalDivider()
            LazyColumn(Modifier.fillMaxSize()) {
                items(shown, key = { it.id }) { item ->
                    NavRow(item)
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                }
            }
        }
    }
}

@Composable
private fun NavRow(item: NavItem) {
    val ctx = LocalContext.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                runCatching {
                    ctx.startActivity(
                        android.content.Intent(ctx, WebViewActivity::class.java)
                            .putExtra(WebViewActivity.EXTRA_URL, item.url)
                    )
                }
            }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .background(colorOf(item.name), RoundedCornerShape(10.dp)),
            contentAlignment = Alignment.Center
        ) {
            Text(
                text = if (item.name.isNotEmpty()) item.name.substring(0, 1) else "?",
                color = Color.White,
                fontWeight = FontWeight.Bold
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                text = item.name,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (item.cat.isNotEmpty()) {
                Text(
                    text = item.cat + (if (item.sub.isNotEmpty()) " · " + item.sub else ""),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
