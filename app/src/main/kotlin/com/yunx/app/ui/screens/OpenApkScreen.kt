/*
 * 学通导航 - OpenAPK 最新上架列表
 *
 * 数据来自 openapk.net 的公开 RSS（https://www.openapk.net/rss/），
 * 点条目再用 App 内置浏览器打开详情页下载 APK。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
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
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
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
import coil3.compose.AsyncImage
import com.yunx.app.data.network.HttpClients
import com.yunx.app.ui.nav.WebViewActivity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request

private const val OPENAPK_RSS = "https://www.openapk.net/rss/"
private const val OPENAPK_HOME = "https://www.openapk.net/"

data class OpenApkItem(val title: String, val link: String, val desc: String, val pic: String, val date: String)

private object OpenApkFeed {
    private fun cdata(block: String, tag: String): String {
        val re1 = Regex("<$tag><!\\[CDATA\\[(.*?)]]></$tag>", RegexOption.DOT_MATCHES_ALL)
        re1.find(block)?.let { return it.groupValues[1].trim() }
        val re2 = Regex("<$tag>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL)
        return re2.find(block)?.groupValues?.get(1)?.trim().orEmpty()
    }

    fun parse(xml: String): List<OpenApkItem> {
        val out = ArrayList<OpenApkItem>()
        Regex("<item>(.*?)</item>", RegexOption.DOT_MATCHES_ALL).findAll(xml).forEach { m ->
            val b = m.groupValues[1]
            val title = cdata(b, "title")
            val link = cdata(b, "link")
            if (title.isBlank() || link.isBlank()) return@forEach
            val raw = cdata(b, "description")
            val pic = Regex("src=\"([^\"]+)\"").find(raw)?.groupValues?.get(1).orEmpty()
            val text = raw
                .replace(Regex("<[^>]+>"), " ")
                .replace(Regex("Download\\s+.*?\\s+APK", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\s+"), " ")
                .trim()
            val pub = cdata(b, "pubDate")
            val date = if (pub.length >= 16) pub.substring(5, 16).trim() else pub.take(16)
            out.add(OpenApkItem(title, link, text, pic, date))
        }
        return out
    }

    suspend fun load(): List<OpenApkItem>? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(OPENAPK_RSS)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36")
                .header("Accept", "application/rss+xml, application/xml, text/xml, */*")
                .build()
            HttpClients.apiClient().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (body.isBlank()) return@use null
                parse(body)
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
    }
}

@Composable
fun OpenApkScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    var list by remember { mutableStateOf<List<OpenApkItem>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var err by remember { mutableStateOf("") }

    LaunchedEffect(Unit) {
        val res = OpenApkFeed.load()
        if (res == null) {
            err = "读取 OpenAPK 失败：网络不通或站点暂时不可用，可点右上角直接打开网页"
        } else {
            list = res
        }
        loading = false
    }

    BackHandler(enabled = true) { onBack() }

    Column(Modifier.fillMaxSize()) {
        Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = onBack) { Text("返回") }
            Text(
                "OpenAPK 最新上架",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            TextButton(onClick = { openOpenApkWeb(ctx, OPENAPK_HOME) }) { Text("官网") }
        }
        if (loading) {
            Row(Modifier.fillMaxWidth().padding(24.dp), horizontalArrangement = androidx.compose.foundation.layout.Arrangement.Center) {
                CircularProgressIndicator()
            }
        }
        if (err.isNotBlank()) {
            Text(err, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(16.dp))
        }
        LazyColumn(Modifier.fillMaxSize()) {
            items(list) { it ->
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { openOpenApkWeb(ctx, it.link) }
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (it.pic.isNotBlank()) {
                        AsyncImage(
                            model = it.pic,
                            contentDescription = null,
                            modifier = Modifier.size(48.dp).clip(RoundedCornerShape(10.dp))
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    Column(Modifier.weight(1f)) {
                        Text(it.title, style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (it.desc.isNotBlank()) {
                            Text(
                                it.desc,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (it.date.isNotBlank()) {
                            Text(it.date, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

private fun openOpenApkWeb(ctx: Context, url: String) {
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, url)
        putExtra(WebViewActivity.EXTRA_NAME, "OpenAPK")
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, "")
        putExtra(WebViewActivity.EXTRA_DESC, "开源安卓应用下载")
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
