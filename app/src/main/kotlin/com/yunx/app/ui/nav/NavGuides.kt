/*
 * 学通导航 - 指南页
 * 数据来自包内 assets/data/guides.json（22 篇：工具怎么选 6 篇 + 概念与做法 16 篇）。
 */

package com.yunx.app.ui.nav

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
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
import org.json.JSONObject

/** 指南里的一行内容 */
sealed class GBlock {
    data class P(val text: String) : GBlock()
    data class H2(val text: String) : GBlock()
    data class Li(val text: String) : GBlock()
    data class Tool(val name: String, val one: String, val links: List<Pair<String, String>>) : GBlock()
}

data class Guide(
    val slug: String,
    val title: String,
    val summary: String,
    val minutes: Int,
    val source: String,
    val blocks: List<GBlock>
)

private fun parseTool(raw: String): GBlock.Tool {
    val seg = raw.split("|")
    val name = seg.getOrNull(0)?.trim().orEmpty()
    val one = seg.getOrNull(1)?.trim().orEmpty()
    val links = ArrayList<Pair<String, String>>()
    var i = 2
    while (i + 1 < seg.size) {
        val t = seg[i].trim()
        val u = seg[i + 1].trim()
        if (t.isNotBlank() && u.isNotBlank()) links.add(t to u)
        i += 2
    }
    return GBlock.Tool(name, one, links)
}

private fun loadGuides(ctx: Context): List<Guide> {
    val raw = NavStore.assetText(ctx, "guides.json")
    if (raw.isBlank()) return emptyList()
    val arr = JSONObject(raw).optJSONArray("items") ?: return emptyList()
    val out = ArrayList<Guide>(arr.length())
    for (i in 0 until arr.length()) {
        val g = arr.optJSONObject(i) ?: continue
        val blocks = ArrayList<GBlock>()
        g.optJSONArray("blocks")?.let { ba ->
            for (j in 0 until ba.length()) {
                val pair = ba.optJSONArray(j) ?: continue
                val tag = pair.optString(0)
                val text = pair.optString(1)
                blocks.add(
                    when (tag) {
                        "h2" -> GBlock.H2(text)
                        "li" -> GBlock.Li(text)
                        "tool" -> parseTool(text)
                        else -> GBlock.P(text)
                    }
                )
            }
        }
        out.add(
            Guide(
                slug = g.optString("slug"),
                title = g.optString("title"),
                summary = g.optString("summary"),
                minutes = g.optInt("minutes", 0),
                source = g.optString("source"),
                blocks = blocks
            )
        )
    }
    return out
}

@Composable
fun NavGuides(onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    val guides = remember { loadGuides(ctx) }
    var open by remember { mutableStateOf<Guide?>(null) }

    val cur = open
    if (cur != null) {
        GuideArticle(cur, onBack = { open = null })
        return
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    "指南",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "${guides.size} 篇",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 28.dp)
            ) {
                val tools = guides.filter { it.source == "pg" }
                val basics = guides.filter { it.source != "pg" }
                if (tools.isNotEmpty()) {
                    item { GroupTitle("工具怎么选") }
                    items(tools, key = { it.slug }) { g -> GuideCard(g) { open = g } }
                }
                if (basics.isNotEmpty()) {
                    item { GroupTitle("概念与做法") }
                    items(basics, key = { it.slug }) { g -> GuideCard(g) { open = g } }
                }
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)
    )
}

@Composable
private fun GuideCard(g: Guide, onClick: () -> Unit) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(bottom = 10.dp)
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(
                text = g.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold
            )
            if (g.summary.isNotBlank()) {
                Text(
                    text = g.summary,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (g.minutes > 0) {
                Text(
                    text = "约 ${g.minutes} 分钟",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.outline,
                    modifier = Modifier.padding(top = 6.dp)
                )
            }
        }
    }
}

@Composable
private fun GuideArticle(g: Guide, onBack: () -> Unit) {
    val ctx = LocalContext.current
    BackHandler(enabled = true) { onBack() }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    g.title,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )
            }
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = 6.dp, bottom = 30.dp)
            ) {
                item {
                    Text(
                        text = g.title,
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = if (g.source == "pg") "判断参考 Privacy Guides，CC BY-SA 4.0"
                        else "译自 PrivacyTools.io，原以 CC0 1.0 发布",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(top = 8.dp, bottom = 4.dp)
                    )
                }
                items(g.blocks) { b ->
                    when (b) {
                        is GBlock.H2 -> Text(
                            text = b.text,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.padding(top = 22.dp, bottom = 6.dp)
                        )
                        is GBlock.P -> Text(
                            text = b.text,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                        is GBlock.Li -> Row(Modifier.padding(top = 6.dp)) {
                            Text("·", style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.primary)
                            Spacer(Modifier.padding(horizontal = 3.dp))
                            Text(b.text, style = MaterialTheme.typography.bodyMedium)
                        }
                        is GBlock.Tool -> ToolCard(b) { url ->
                            runCatching {
                                ctx.startActivity(
                                    Intent(ctx, WebViewActivity::class.java)
                                        .putExtra(WebViewActivity.EXTRA_URL, url)
                                        .putExtra(WebViewActivity.EXTRA_NAME, b.name)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(t: GBlock.Tool, onOpen: (String) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
    ) {
        Column(Modifier.padding(14.dp)) {
            Text(t.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            if (t.one.isNotBlank()) {
                Text(
                    t.one,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            if (t.links.isNotEmpty()) {
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((label, url) in t.links) {
                        TextButton(onClick = { onOpen(url) }) {
                            Text(label, style = MaterialTheme.typography.labelMedium)
                        }
                    }
                }
            }
        }
    }
}
