/*
 * 学通导航 - 工具页（GitHub 工具商店 / OpenAPK / 影视聚合）
 *
 * GitHub 工具商店（Komi Store 式聚合）与影视聚合按排期在后续版本内置，这里先放入口。
 */

package com.yunx.app.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.yunx.app.ui.nav.WebViewActivity

@Composable
fun ToolsScreen(scrollBehavior: androidx.compose.material3.TopAppBarScrollBehavior) {
    val ctx = LocalContext.current
    Scaffold(contentWindowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0)) { inner ->
        Column(Modifier.fillMaxSize().padding(inner)) {
            LazyColumn(
                modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                item {
                    ToolCard(
                        title = "GitHub 工具商店",
                        desc = "聚合 GitHub 上的开源安卓应用，看更新、下载 APK、装完自动打开安装器。下一版内置，现在先打开官网。",
                        badge = "即将内置"
                    ) { openToolWeb(ctx, "https://www.komistore.app/", "GitHub 工具商店", "聚合 GitHub 发布的开源应用") }
                }
                item {
                    ToolCard(
                        title = "OpenAPK",
                        desc = "openapk.net：从 GitHub 等平台收录的开源安卓应用，直接下载 APK，安全省心。",
                        badge = "网页接入"
                    ) { openToolWeb(ctx, "https://www.openapk.net/", "OpenAPK", "开源安卓应用下载") }
                }
                item {
                    ToolCard(
                        title = "影视聚合",
                        desc = "聚合搜索多个影视源并内置播放。下一版接入，先留个入口。",
                        badge = "即将内置"
                    ) { Toast.makeText(ctx, "下一版接入", Toast.LENGTH_SHORT).show() }
                }
            }
        }
    }
}

@Composable
private fun ToolCard(title: String, desc: String, badge: String, onClick: () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f))
            .clickable { onClick() }
            .padding(16.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f)
            )
            Text(badge, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
        }
        Text(
            desc,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
    }
}

private fun openToolWeb(ctx: Context, url: String, name: String, desc: String) {
    val i = Intent(ctx, WebViewActivity::class.java).apply {
        putExtra(WebViewActivity.EXTRA_URL, url)
        putExtra(WebViewActivity.EXTRA_NAME, name)
        putExtra(WebViewActivity.EXTRA_CAT, "工具")
        putExtra(WebViewActivity.EXTRA_SUB, "")
        putExtra(WebViewActivity.EXTRA_DESC, desc)
        putExtra(WebViewActivity.EXTRA_STATUS, "ok")
    }
    runCatching { ctx.startActivity(i) }
}
