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
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView

/**
 * 站点详情页（参照推特 / 小红书的外链形态）：
 * 上半屏是网页卡片，下半屏是这个站点自己的信息，而不是把网页铺满整屏。
 * 顶部 ⤢ 可切换「整页浏览」与「半屏预览」。
 */
class WebViewActivity : Activity() {

    private var web: WebView? = null
    private var hostView: TextView? = null
    private var prog: ProgressBar? = null
    private var bar: LinearLayout? = null
    private var detailPanel: View? = null
    private var expandBtn: TextView? = null
    private var expanded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) { finish(); return }
        val name = intent?.getStringExtra(EXTRA_NAME) ?: hostOf(url)
        val cat = intent?.getStringExtra(EXTRA_CAT) ?: ""
        val sub = intent?.getStringExtra(EXTRA_SUB) ?: ""
        val desc = intent?.getStringExtra(EXTRA_DESC) ?: ""
        val icon = intent?.getStringExtra(EXTRA_ICON) ?: ""

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#F7F8FA"))
        }

        // ── 顶栏 ──
        val toolbar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(6))
            setBackgroundColor(Color.WHITE)
        }
        bar = toolbar

        val back = TextView(this).apply {
            text = "\u2190"; textSize = 20f; setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(12), 0, dp(10), dp(2)); setOnClickListener { finish() }
        }
        hostView = TextView(this).apply {
            text = hostOf(url); textSize = 14f; setTextColor(Color.parseColor("#1A1A1A"))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.MIDDLE; setPadding(dp(4), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        expandBtn = TextView(this).apply {
            text = "\u2922"; textSize = 18f; setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(8), 0, dp(8), dp(2)); setOnClickListener { toggleExpand() }
        }
        val more = TextView(this).apply {
            text = "\u22EF"; textSize = 22f; setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(4), 0, dp(12), dp(4)); setOnClickListener { showMenu() }
        }
        toolbar.addView(back); toolbar.addView(hostView); toolbar.addView(expandBtn); toolbar.addView(more)

        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        }
        prog = progress

        // ── 网页卡片 ──
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            setPadding(dp(6), 0, dp(6), dp(6))
        }
        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.WHITE)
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
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url ?: return false
                    val scheme = u.scheme ?: return false
                    if (scheme != "http" && scheme != "https") {
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) }
                        return true
                    }
                    return false
                }
                override fun onPageStarted(view: WebView?, u: String?, f: Bitmap?) {
                    hostView?.text = hostOf(u ?: "")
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
        card.addView(wv)

        // ── 下方：站点信息 ──
        val detail = buildDetail(name, url, cat, sub, desc, icon)
        detailPanel = detail

        root.addView(toolbar)
        root.addView(progress)
        root.addView(card, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        root.addView(detail)
        setContentView(root)
    }

    private fun buildDetail(name: String, url: String, cat: String, sub: String, desc: String, icon: String): View {
        val wrap = ScrollView(this).apply {
            setBackgroundColor(Color.WHITE)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(250))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(14), dp(18), dp(18))
        }

        // 图标 + 名称 + 域名
        val head = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val icoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat()
                setColor(Color.parseColor("#2F6BFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        }
        val letter = TextView(this).apply {
            text = if (name.isNotEmpty()) name.substring(0, 1) else "?"
            textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        }
        icoBox.addView(letter)
        val ico = ImageView(this)
        ico.layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
        ico.scaleType = ImageView.ScaleType.CENTER_CROP
        if (icon.isNotBlank()) {
            icoBox.addView(ico)
            Thread {
                runCatching {
                    val bmp = android.graphics.BitmapFactory.decodeStream(
                        java.net.URL(ICON_BASE + icon).openStream()
                    )
                    runOnUiThread { if (bmp != null) ico.setImageBitmap(bmp) }
                }
            }.start()
        }
        (icoBox.layoutParams as LinearLayout.LayoutParams).setMargins(0, 0, dp(12), 0)

        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(this).apply {
            text = name; textSize = 17f; setTextColor(Color.parseColor("#111111")); typeface = Typeface.DEFAULT_BOLD
            maxLines = 2; ellipsize = TextUtils.TruncateAt.END
        })
        titles.addView(TextView(this).apply {
            text = hostOf(url); textSize = 12f; setTextColor(Color.parseColor("#8A8F99"))
            setPadding(0, dp(3), 0, 0)
        })
        head.addView(icoBox); head.addView(titles)
        col.addView(head)

        // 分类标签
        val catText = buildString {
            if (cat.isNotBlank()) append(cat)
            if (sub.isNotBlank()) { if (isNotEmpty()) append(" · "); append(sub) }
        }
        if (catText.isNotBlank()) {
            val chip = TextView(this).apply {
                text = catText; textSize = 12f; setTextColor(Color.parseColor("#2F6BFF"))
                background = GradientDrawable().apply {
                    cornerRadius = dp(6).toFloat()
                    setColor(Color.parseColor("#EDF2FF"))
                }
                setPadding(dp(9), dp(4), dp(9), dp(4))
                layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                    .apply { setMargins(0, dp(12), 0, 0) }
            }
            col.addView(chip)
        }

        // 简介
        if (desc.isNotBlank()) {
            col.addView(TextView(this).apply {
                text = desc; textSize = 14f; setTextColor(Color.parseColor("#333333"))
                setLineSpacing(dp(4).toFloat(), 1f)
                setPadding(0, dp(12), 0, 0)
            })
        }

        // 操作
        val ops = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(16), 0, 0)
        }
        ops.addView(button("在浏览器中打开") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        })
        ops.addView(button("分享") {
            val send = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }
            runCatching { startActivity(Intent.createChooser(send, "分享链接")) }
        })
        col.addView(ops)

        wrap.addView(col)
        return wrap
    }

    private fun button(text: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text
            textSize = 13f
            setTextColor(Color.parseColor("#1A1A1A"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(9).toFloat()
                setColor(Color.parseColor("#F0F2F5"))
            }
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(10), 0) }
        }

    private fun toggleExpand() {
        expanded = !expanded
        detailPanel?.visibility = if (expanded) View.GONE else View.VISIBLE
        expandBtn?.text = if (expanded) "\u2921" else "\u2922"
    }

    private fun showMenu() {
        val wv = web ?: return
        val anchor = bar ?: return
        val pop = PopupMenu(this, anchor)
        pop.menu.add("刷新").setOnMenuItemClickListener { wv.reload(); true }
        pop.menu.add("在浏览器中打开").setOnMenuItemClickListener {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(wv.url))) }; true
        }
        pop.menu.add("分享").setOnMenuItemClickListener {
            val s = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, wv.url) }
            runCatching { startActivity(Intent.createChooser(s, "分享链接")) }; true
        }
        pop.menu.add("关闭").setOnMenuItemClickListener { finish(); true }
        pop.show()
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        val wv = web
        if (wv != null && wv.canGoBack()) wv.goBack() else super.onBackPressed()
    }

    override fun onDestroy() {
        web?.let { it.loadUrl("about:blank"); it.destroy() }
        web = null
        super.onDestroy()
    }

    private fun hostOf(u: String): String = runCatching { Uri.parse(u).host ?: u }.getOrDefault(u)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_URL = "nav_url"
        const val EXTRA_NAME = "nav_name"
        const val EXTRA_CAT = "nav_cat"
        const val EXTRA_SUB = "nav_sub"
        const val EXTRA_DESC = "nav_desc"
        const val EXTRA_ICON = "nav_icon"
        private const val ICON_BASE = "https://3208259164.github.io/XuetongNavigator/"
    }
}
