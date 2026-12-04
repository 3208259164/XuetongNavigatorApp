/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.TextView

/**
 * 内嵌浏览器：点站点不跳出 App，就地打开。
 * 顶栏仿 X：返回 / 域名 / ⋯ 菜单。
 */
class WebViewActivity : Activity() {

    private var web: WebView? = null
    private var hostView: TextView? = null
    private var prog: ProgressBar? = null
    private var bar: LinearLayout? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            finish()
            return
        }

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }

        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
            setBackgroundColor(Color.WHITE)
        }
        bar = toolbar

        val back = TextView(this).apply {
            text = "\u2190"
            textSize = 20f
            setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(12), dp(2), dp(12), dp(2))
            setOnClickListener { finish() }
        }
        hostView = TextView(this).apply {
            text = hostOf(url)
            textSize = 15f
            setTextColor(Color.parseColor("#1A1A1A"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
            setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val more = TextView(this).apply {
            text = "\u22EF"
            textSize = 22f
            setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(12), 0, dp(12), dp(4))
            setOnClickListener { showMenu() }
        }
        toolbar.addView(back)
        toolbar.addView(hostView)
        toolbar.addView(more)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        }
        prog = progress

        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = true
                loadWithOverviewMode = true
                useWideViewPort = true
                setSupportZoom(true)
                builtInZoomControls = true
                displayZoomControls = false
                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                mediaPlaybackRequiresUserGesture = false
                // 去掉 WebView 标记，避免部分站点判定为内置浏览器而降级/拦截
                userAgentString = userAgentString.replace("; wv", "")
            }
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url ?: return false
                    val scheme = u.scheme ?: return false
                    if (scheme != "http" && scheme != "https") {
                        // 非 http(s)（tel/mailto/网盘 scheme 等）交给系统
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) }
                        return true
                    }
                    return false
                }

                override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                    hostView?.text = hostOf(url ?: "")
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    prog?.progress = newProgress
                    prog?.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }
            }
            setDownloadListener { dlUrl, _, _, _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dlUrl))) }
            }
            loadUrl(url)
        }
        web = wv

        root.addView(toolbar)
        root.addView(progress)
        root.addView(wv)
        setContentView(root)
    }

    private fun showMenu() {
        val wv = web ?: return
        val anchor = bar ?: return
        val pop = PopupMenu(this, anchor)
        pop.menu.add("刷新").setOnMenuItemClickListener {
            wv.reload(); true
        }
        pop.menu.add("在浏览器中打开").setOnMenuItemClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(wv.url))) }
            true
        }
        pop.menu.add("分享").setOnMenuItemClickListener {
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, wv.url)
            }
            runCatching { startActivity(Intent.createChooser(send, "分享链接")) }
            true
        }
        pop.menu.add("关闭").setOnMenuItemClickListener {
            finish(); true
        }
        pop.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = web
        if (wv != null && wv.canGoBack()) wv.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web?.let {
            it.loadUrl("about:blank")
            it.destroy()
        }
        web = null
        super.onDestroy()
    }

    private fun hostOf(u: String): String =
        runCatching { Uri.parse(u).host ?: u }.getOrDefault(u)

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_URL = "nav_url"
    }
}
