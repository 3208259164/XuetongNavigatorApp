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

private const val SITE_BASE = "https://3208259164.github.io/XuetongNavigator/"

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun NavBeginner(onBack: () -> Unit) {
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
                    "网络扫盲",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    "离线可读",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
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
                                        // assets 里的页面（入门、提问的智慧…）一律内部加载：
                                        // 之前只放通 beginner.html，点「提问的智慧」会被塞去外部浏览器开线上站点
                                        val path = u.path ?: ""
                                        if (path.startsWith("/android_asset/")) {
                                            false
                                        } else {
                                            val name = path.substringAfterLast('/')
                                            if (name.isEmpty()) {
                                                false
                                            } else {
                                                val q = u.encodedQuery?.let { "?" + it } ?: ""
                                                val f = u.encodedFragment?.let { "#" + it } ?: ""
                                                runCatching {
                                                    ctx.startActivity(
                                                        Intent(
                                                            Intent.ACTION_VIEW,
                                                            Uri.parse(SITE_BASE + name + q + f)
                                                        )
                                                    )
                                                }
                                                true
                                            }
                                        }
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

                            // 页面自带的标题栏与外面的 Compose 顶栏重复，注入样式隐藏（不改 HTML）
                            override fun onPageFinished(view: WebView?, url: String?) {
                                view?.evaluateJavascript(HIDE_PAGE_HEAD_JS, null)
                            }
                        }
                        setBackgroundColor(0xFFF6F7F9.toInt())
                        loadUrl("file:///android_asset/beginner.html")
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
