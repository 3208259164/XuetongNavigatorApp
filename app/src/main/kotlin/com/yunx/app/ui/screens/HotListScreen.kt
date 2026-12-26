/*
 * 学通导航 - 聚合热榜页
 *
 * 顶部平台切换（微博 / 知乎 / 哔哩哔哩 / 百度 / 今日头条 / 抖音 / 贴吧），
 * 榜首先三名列卡片突出，第 4 名起为列表；点条目用内置浏览器打开对应链接。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.yunx.app.data.hot.HotApi
import com.yunx.app.data.hot.HotItem
import com.yunx.app.ui.nav.WebViewActivity

@Composable
fun HotListScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    // 0.1.75：平台列表来自配置（远端 tools/hot-platforms.json 可改，拉不到用内置默认）
    var platforms by remember { mutableStateOf(HotApi.loadPlatforms(ctx)) }
    var idx by remember { mutableStateOf(0) }
    var tick by remember { mutableStateOf(0) }
    val cache = remember { mutableStateOf<Map<String, List<HotItem>>>(emptyMap()) }
    var loading by remember { mutableStateOf(false) }
    var err by remember { mutableStateOf("") }

    val cur = platforms.getOrNull(idx.coerceIn(0, (platforms.size - 1).coerceAtLeast(0)))
    val list = cur?.let { cache.value[it.id] }

    // 进页面时后台刷新一次远端配置（12 小时一次）；有更新就换平台列表
    LaunchedEffect(Unit) {
        val changed = runCatching { HotApi.refreshConfig(ctx) }.getOrDefault(false)
        if (changed) {
            val np = HotApi.loadPlatforms(ctx)
            if (np.isNotEmpty()) {
                platforms = np
                if (idx >= np.size) idx = 0
            }
        }
    }

    BackHandler(enabled = true) { onBack() }

    LaunchedEffect(cur?.id, tick) {
        val c = cur ?: return@LaunchedEffect
        loading = true
        err = ""
        val res = HotApi.fetch(ctx, c.id)
        if (res == null) {
            err = if (cache.value[c.id] != null) "「${c.name}」刷新失败（接口不可达或改版），下面显示的是上次成功加载的榜单"
            else "「${c.name}」榜单加载失败：接口不可达或改版了，稍后再试或换个平台看看"
        } else if (res.isEmpty()) {
            err = "「${c.name}」没有解析到榜单内容"
        } else {
            cache.value = cache.value + (c.id to res)
        }
        loading = false
    }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "聚合热榜",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(enabled = !loading, onClick = { tick++ }) { Text("刷新") }
        }
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            platforms.forEachIndexed { i, p ->
                FilterChip(
                    selected = i == idx,
                    onClick = { idx = i },
                    label = { Text(p.name) }
                )
            }
        }
        if (loading && list == null) {
            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        if (err.isNotBlank()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    err,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { tick++ }) { Text("重试") }
            }
        }
        if (cur != null && list != null && list.isNotEmpty()) {
            LazyColumn(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
                item {
                    // TOP 1：大卡片
                    val top = list[0]
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .padding(vertical = 6.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(MaterialTheme.colorScheme.primaryContainer)
                            .clickable { openHotWeb(ctx, top.url) }
                            .padding(14.dp)
                    ) {
                        Text(
                            "🔥 ${cur.name} · 榜首热议",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onPrimaryContainer
                        )
                        Text(
                            top.title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(top = 6.dp)
                        )
                        if (top.hot.isNotBlank()) {
                            Text(
                                top.hot,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onPrimaryContainer,
                                modifier = Modifier.padding(top = 4.dp)
                            )
                        }
                    }
                }
                if (list.size >= 2) {
                    item {
                        // TOP 2 / TOP 3：并排两张卡片
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (k in 1..2) {
                                val it2 = list.getOrNull(k)
                                Column(
                                    Modifier
                                        .weight(1f)
                                        .padding(vertical = 4.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f))
                                        .clickable(enabled = it2 != null) { if (it2 != null) openHotWeb(ctx, it2.url) }
                                        .padding(12.dp)
                                ) {
                                    Text(
                                        "TOP ${k + 1}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        it2?.title.orEmpty(),
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        maxLines = 3,
                                        overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.padding(top = 4.dp)
                                    )
                                    if (!it2?.hot.isNullOrBlank()) {
                                        Text(
                                            it2?.hot.orEmpty(),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(top = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                if (list.size > 3) {
                    itemsIndexed(list.drop(3)) { i, item ->
                        val rank = i + 4
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clickable { openHotWeb(ctx, item.url) }
                                .padding(horizontal = 4.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.Top
                        ) {
                            Text(
                                rank.toString(),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = if (rank <= 6) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(end = 10.dp)
                            )
                            Column(Modifier.weight(1f)) {
                                Text(
                                    item.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (item.hot.isNotBlank()) {
                                    Text(
                                        item.hot,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun openHotWeb(ctx: Context, url: String) {
    if (url.isBlank()) return
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, url)
        putExtra(WebViewActivity.EXTRA_NAME, "聚合热榜")
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, "")
        putExtra(WebViewActivity.EXTRA_DESC, "全网热榜")
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
