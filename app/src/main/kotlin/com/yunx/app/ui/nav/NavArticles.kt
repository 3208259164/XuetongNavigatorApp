package com.yunx.app.ui.nav

import android.annotation.SuppressLint
import android.content.Intent
import android.net.Uri
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.viewinterop.AndroidView

private const val SITE_BASE_URL = "https://3208259164.github.io/XuetongNavigator/"

/**
 * 本地文章阅读页：加载 assets 下的静态 HTML，断网可读。
 * o/ 目录里是网络安全专题，站内相对链接直接放行；
 * 指向站内其他页面与外部站点的链接交给系统或线上站点。
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NavArticles(
    title: String,
    assetPath: String,
    trailing: String = "",
    onBack: () -> Unit
) {
    val ctx = LocalContext.current
    var wv by remember { mutableStateOf<WebView?>(null) }

    BackHandler(enabled = true) {
        val w = wv
        if (w != null && w.canGoBack()) w.goBack() else onBack()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 4.dp, end = 16.dp, top = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Text("←", style = MaterialTheme.typography.titleLarge)
                }
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                if (trailing.isNotBlank()) {
                    Text(
                        trailing,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            HorizontalDivider()

            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { c ->
                    WebView(c).apply {
                        settings.javaScriptEnabled = true
                        settings.domStorageEnabled = false
                        settings.textZoom = 100
                        webViewClient = object : WebViewClient() {
                            private fun handle(u: Uri): Boolean {
                                return when (u.scheme) {
                                    "http", "https", "mailto", "tel" -> {
                                        runCatching {
                                            ctx.startActivity(Intent(Intent.ACTION_VIEW, u))
                                        }
                                        true
                                    }
                                    "file" -> {
                                        // 站点自带的页面都在 assets 里（专题、指南、入门…）：
                                        // 一律内部加载，否则会被塞去外部浏览器打开线上站点，等于把内容又变成在线页
                                        val path = u.path ?: return false
                                        if (path.startsWith("/android_asset/")) return false
                                        val name = path.substringAfterLast('/')
                                        if (name.isEmpty()) return false
                                        val q = u.encodedQuery?.let { "?" + it } ?: ""
                                        val f = u.encodedFragment?.let { "#" + it } ?: ""
                                        runCatching {
                                            ctx.startActivity(
                                                Intent(
                                                    Intent.ACTION_VIEW,
                                                    Uri.parse(SITE_BASE_URL + name + q + f)
                                                )
                                            )
                                        }
                                        true
                                    }
                                    else -> false
                                }
                            }

                            override fun shouldOverrideUrlLoading(
                                view: WebView,
                                request: WebResourceRequest
                            ): Boolean = handle(request.url)

                            @Suppress("DEPRECATION", "OVERRIDE_DEPRECATION")
                            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean =
                                handle(Uri.parse(url))

                            // 页面自带的标题栏（.bhead）与外面的 Compose 顶栏标题相同，不隐藏就是
                            // 「两个上网入门」。只在 App 内注入样式，不改 HTML 本身。
                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(HIDE_PAGE_HEAD_JS, null)
                            }
                        }
                        setBackgroundColor(0xFFF6F7F9.toInt())
                        loadUrl("file:///android_asset/$assetPath")
                        wv = this
                    }
                }
            )
        }
    }

/** 隐藏页面自带的 .bhead（与 App 顶栏重复的那一条） */
private const val HIDE_PAGE_HEAD_JS =
    "(function(){if(document.getElementById('yz-hide-head'))return;" +
    "var s=document.createElement('style');s.id='yz-hide-head';" +
    "s.textContent='.bhead{display:none!important}';" +
    "document.head&&document.head.appendChild(s);})()"

}
