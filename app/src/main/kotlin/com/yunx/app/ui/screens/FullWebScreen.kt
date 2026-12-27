/*
 * 学通导航 - 全屏浏览器页（0.1.82；0.1.84 接入 JS 插件）
 *
 * 和 WebViewActivity（X/推特式底部站点信息盖板）不同：这里只给网页本身，
 * 顶部只有一条细进度和一个← 返回小按钮，没有标题栏、底部卡片、分类描述。
 * 用于自建站点登录 → 去登录和公版电子书结果打开原文。
 *
 * 与 App 内其它 WebView 共用系统 CookieManager（同一进程同一 cookie 池）。
 * 0.1.84 起：给 WebView 挂上 GM 桥（__navGM），把启用中的 JS 插件按 @match 注入，
 * 插件用 GM_xmlhttpRequest / GM_download 发请求与下载（自动带站点登录态）。
 * 关闭时把最后停留的 URL 回调出去（域名轮换时用它抓该域的 cookie）。
 */

package com.yunx.app.ui.screens

import android.annotation.SuppressLint
import android.content.Intent
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.yunx.app.data.plugin.PluginHook

@SuppressLint("SetJavaScriptEnabled")
@Composable
fun FullWebScreen(url: String, onClose: (lastUrl: String) -> Unit, plugins: Boolean = true) {
    val ctx = LocalContext.current
    var progress by remember { mutableStateOf(0) }
    var lastUrl by remember { mutableStateOf(url) }
    var webRef by remember { mutableStateOf<WebView?>(null) }
    val primary = MaterialTheme.colorScheme.primary

    BackHandler(enabled = true) {
        val w = webRef
        if (w != null && w.canGoBack()) w.goBack() else onClose(lastUrl)
    }

    DisposableEffect(Unit) {
        runCatching { CookieManager.getInstance().setAcceptCookie(true) }
        onDispose {
            runCatching { CookieManager.getInstance().flush() }
            runCatching { webRef?.stopLoading() }
        }
    }

    Box(Modifier.fillMaxSize()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { c ->
                WebView(c).apply {
                    setBackgroundColor(android.graphics.Color.WHITE)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = true
                        loadWithOverviewMode = true
                        useWideViewPort = true
                        builtInZoomControls = true
                        displayZoomControls = false
                        mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                        mediaPlaybackRequiresUserGesture = false
                        userAgentString = userAgentString.replace("; wv", "")
                    }
                    runCatching { CookieManager.getInstance().setAcceptThirdPartyCookies(this, true) }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val u = request?.url ?: return false
                            val scheme = u.scheme ?: return false
                            if (scheme != "http" && scheme != "https") {
                                runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, u)) }
                                return true
                            }
                            return false
                        }

                        override fun onPageStarted(view: WebView?, u: String?, f: android.graphics.Bitmap?) {
                            if (!u.isNullOrBlank()) lastUrl = u
                        }

                        override fun doUpdateVisitedHistory(view: WebView?, u: String?, isReload: Boolean) {
                            if (!u.isNullOrBlank()) lastUrl = u
                        }

                        override fun onPageFinished(view: WebView?, u: String?) {
                            if (!plugins || view == null || u.isNullOrBlank()) return
                            PluginHook.onPageFinished(view, u, ctx)
                        }
                    }
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            progress = newProgress
                        }
                    }
                    if (plugins) PluginHook.attach(this, ctx)
                    webRef = this
                    loadUrl(url)
                }
            }
        )
        // 顶部细进度（自绘，避免依赖 Material 进度条 API 版本差异）
        if (progress in 1..99) {
            BoxWithConstraints(
                Modifier.fillMaxWidth().height(2.dp).align(Alignment.TopCenter).background(Color(0x22000000))
            ) {
                Box(
                    Modifier
                        .width(maxWidth * (progress / 100f))
                        .height(2.dp)
                        .background(primary)
                )
            }
        }
        // 返回（网页能后退就后退，否则关闭）
        TextButton(
            onClick = {
                val w = webRef
                if (w != null && w.canGoBack()) w.goBack() else onClose(lastUrl)
            },
            modifier = Modifier.align(Alignment.TopStart).statusBarsPadding().padding(start = 4.dp)
        ) { Text("← 返回") }
        // 0.1.91：切到推特式浏览（底部站点信息盖板，WebViewActivity，共用同一份 WebView 设置与插件注入）
        TextButton(
            onClick = {
                val cur = webRef?.url?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: lastUrl
                runCatching {
                    ctx.startActivity(
                        Intent(ctx, com.yunx.app.ui.nav.WebViewActivity::class.java).apply {
                            putExtra(com.yunx.app.ui.nav.WebViewActivity.EXTRA_URL, cur)
                            putExtra(
                                com.yunx.app.ui.nav.WebViewActivity.EXTRA_NAME,
                                runCatching { android.net.Uri.parse(cur).host }.getOrNull() ?: ""
                            )
                        }
                    )
                }
            },
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(end = 4.dp)
        ) { Text("推特式") }
    }
}
