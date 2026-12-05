/*
 * 学通导航 - 站点详情页
 * 纯本地渲染：数据来自包内 assets，断网与网站关闭时同样可用。
 */

package com.yunx.app.ui.nav

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import org.json.JSONObject

/** 读取包内 longdesc.json 中该站点的补充介绍（可能没有，返回空列表） */
private fun loadLongDesc(ctx: Context, id: String): List<String> = runCatching {
    val raw = NavStore.assetText(ctx, "longdesc.json")
    if (raw.isBlank()) return@runCatching emptyList()
    val arr = JSONObject(raw).optJSONArray(id) ?: return@runCatching emptyList()
    (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
}.getOrDefault(emptyList())

@Composable
fun NavDetail(item: NavItem, onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    val longDesc = remember(item.id) { loadLongDesc(ctx, item.id) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            // 顶栏：返回 + 站点名
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 6.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp
                )
            ) {
                item {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .background(colorOfNav(item.name)),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = if (item.name.isNotEmpty()) item.name.substring(0, 1) else "?",
                                color = Color.White,
                                fontWeight = FontWeight.Bold,
                                style = MaterialTheme.typography.titleLarge
                            )
                            AsyncImage(
                                model = remember(item.id) {
                                    ImageRequest.Builder(ctx)
                                        .data("file:///android_asset/icons/" + item.id + ".webp")
                                        .build()
                                },
                                contentDescription = null,
                                modifier = Modifier.matchParentSize(),
                                contentScale = ContentScale.Crop
                            )
                        }
                        Spacer(Modifier.width(14.dp))
                        Column(Modifier.weight(1f)) {
                            Text(item.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                            val crumb = buildString {
                                if (item.cat.isNotBlank()) append(item.cat)
                                if (item.sub.isNotBlank()) { if (isNotEmpty()) append(" · "); append(item.sub) }
                            }
                            if (crumb.isNotBlank()) {
                                Text(
                                    crumb,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.padding(top = 2.dp)
                                )
                            }
                        }
                    }
                }

                if (item.tags.isNotEmpty()) {
                    item {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState())
                                .padding(top = 14.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            for (t in item.tags) TagChip(t)
                        }
                    }
                }

                if (item.desc.isNotBlank()) {
                    item {
                        Text(
                            text = item.desc,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.padding(top = 16.dp)
                        )
                    }
                }

                if (longDesc.isNotEmpty()) {
                    items(longDesc) { p ->
                        Text(
                            text = p,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                }

                item {
                    Spacer(Modifier.height(22.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = {
                                runCatching {
                                    ctx.startActivity(
                                        android.content.Intent(ctx, WebViewActivity::class.java)
                                            .putExtra(WebViewActivity.EXTRA_URL, item.url)
                                            .putExtra(WebViewActivity.EXTRA_NAME, item.name)
                                            .putExtra(WebViewActivity.EXTRA_CAT, item.cat)
                                            .putExtra(WebViewActivity.EXTRA_SUB, item.sub)
                                            .putExtra(WebViewActivity.EXTRA_DESC, item.desc)
                                            .putExtra(WebViewActivity.EXTRA_ICON, item.icon)
                                    )
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("访问站点") }
                        OutlinedButton(
                            onClick = {
                                runCatching {
                                    val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    cm.setPrimaryClip(ClipData.newPlainText("url", item.url))
                                    Toast.makeText(ctx, "链接已复制", Toast.LENGTH_SHORT).show()
                                }
                            },
                            modifier = Modifier.weight(1f)
                        ) { Text("复制链接") }
                    }
                }

                item {
                    Text(
                        text = item.url,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 14.dp)
                    )
                }
            }
        }
    }
}

/** 标签胶囊：跟随主题色，长标签单行滚动 */
@Composable
private fun TagChip(text: String) {
    Surface(
        shape = RoundedCornerShape(999.dp),
        color = MaterialTheme.colorScheme.secondaryContainer
    ) {
        Text(
            text = text,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSecondaryContainer,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
        )
    }
}

/** 与列表一致的首字母底色 */
private fun colorOfNav(name: String): Color {
    val palette = intArrayOf(
        0xFF2F6BFF.toInt(), 0xFF16A34A.toInt(), 0xFFDC2626.toInt(), 0xFF9333EA.toInt(),
        0xFFEA580C.toInt(), 0xFF0891B2.toInt(), 0xFF4F46E5.toInt(), 0xFFBE123C.toInt()
    )
    var h = 0
    for (c in name) h = (h * 31 + c.code) % 100000
    return Color(palette[h % palette.size])
}
