/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.app.Activity
import android.app.AlertDialog
import android.app.DownloadManager
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Environment
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.yunx.app.data.plugin.PluginHook

/**
 * 站点浏览页，照 X（推特）2025 年的外链形态做：
 *   - 网页占满屏幕
 *   - 站点信息做成底部「悬浮盖板」，可上下拖拽
 *   - 上拉展开看完整信息，下拉收到只露一条摘要
 */
class WebViewActivity : Activity() {

    private var web: WebView? = null
    private var hostView: TextView? = null
    private var prog: ProgressBar? = null
    private var bar: LinearLayout? = null
    private var sheet: LinearLayout? = null
    private var findBtn: TextView? = null
    private val found = LinkedHashMap<String, String>()

    private var peekPx = 0
    private var expandPx = 0
    private var curPx = 0
    private var downRawY = 0f
    private var startPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) { finish(); return }
        val id = intent?.getStringExtra(EXTRA_ID) ?: ""
        // 本机覆盖层：详情页编辑保存过的内容优先于站点数据传来的默认值
        val ov = if (id.isNotBlank()) NavOverrides.get(this, id) else null
        val name = (ov?.name ?: "").ifBlank { intent?.getStringExtra(EXTRA_NAME) ?: hostOf(url) }
        val cat = if (ov != null) ov.cat else (intent?.getStringExtra(EXTRA_CAT) ?: "")
        val sub = if (ov != null) ov.sub else (intent?.getStringExtra(EXTRA_SUB) ?: "")
        val desc = if (ov != null) ov.desc else (intent?.getStringExtra(EXTRA_DESC) ?: "")
        val icon = intent?.getStringExtra(EXTRA_ICON) ?: ""
        val tagsRaw = if (ov != null) ov.tags.joinToString("|") else (intent?.getStringExtra(EXTRA_TAGS) ?: "")
        val status = intent?.getStringExtra(EXTRA_STATUS) ?: ""

        val dm = resources.displayMetrics
        expandPx = (dm.heightPixels * 0.86f).toInt()
        peekPx = dp(148)
        curPx = peekPx

        val root = FrameLayout(this)

        // ── 网页（铺满） ──
        val webWrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val toolbar = buildToolbar(url)
        val progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100; progress = 0
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(2))
        }
        prog = progress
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

                override fun onPageFinished(view: WebView?, u: String?) {
                    if (view != null && !u.isNullOrBlank()) PluginHook.onPageFinished(view, u, this@WebViewActivity)
                }

                // 资源嗅探：抓播放列表与媒体文件
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    val u = request?.url?.toString() ?: return null
                    val low = u.lowercase()
                    val kind = when {
                        low.contains(".m3u8") -> "HLS"
                        low.contains(".mp4") -> "MP4"
                        low.contains(".webm") -> "WEBM"
                        low.contains(".flv") -> "FLV"
                        low.contains(".mp3") -> "MP3"
                        low.contains(".m4a") -> "M4A"
                        else -> null
                    }
                    if (kind != null) addFound(u, kind)
                    return null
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
            runCatching { PluginHook.attach(this, this@WebViewActivity) }
            loadUrl(url)
        }
        web = wv
        webWrap.addView(toolbar)
        webWrap.addView(progress)
        webWrap.addView(wv)
        root.addView(webWrap, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // ── 底部悬浮盖板 ──
        val tagList = if (tagsRaw.isBlank()) emptyList() else tagsRaw.split("|").filter { it.isNotBlank() }
        val panel = buildSheet(name, url, cat, sub, desc, icon, id, tagList, status)
        val lp = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, curPx)
        lp.gravity = Gravity.BOTTOM
        root.addView(panel, lp)
        sheet = panel
        applySheetShape(panel, curPx >= expandPx - dp(4))

        setContentView(root)
    }

    private fun buildToolbar(url: String): LinearLayout {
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
        findBtn = TextView(this).apply {
            text = "\u2193"; textSize = 17f; setTextColor(Color.parseColor("#2F6BFF"))
            setPadding(dp(10), dp(2), dp(10), dp(2)); visibility = View.GONE
            setOnClickListener { showFound() }
        }
        val more = TextView(this).apply {
            text = "\u22EF"; textSize = 22f; setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(4), 0, dp(12), dp(4)); setOnClickListener { showMenu() }
        }
        toolbar.addView(back); toolbar.addView(hostView); toolbar.addView(findBtn); toolbar.addView(more)
        return toolbar
    }

    private fun buildSheet(
        name: String, url: String, cat: String, sub: String, desc: String, icon: String,
        id: String, tagList: List<String>, status: String
    ): LinearLayout {
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
            elevation = dp(14).toFloat()
        }
        val padH = dp(18)

        // 手势：把手与头部可拖，内容区交给 ScrollView 自己滚动，按钮保持点击
        val touch = View.OnTouchListener { _, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downRawY = e.rawY; startPx = curPx; true }
                MotionEvent.ACTION_MOVE -> {
                    val dy = (downRawY - e.rawY).toInt()
                    setSheetHeight((startPx + dy).coerceIn(peekPx, expandPx))
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dy = (downRawY - e.rawY).toInt()
                    val fling = Math.abs(dy) > dp(60)
                    val mid = (peekPx + expandPx) / 2
                    val open = when {
                        fling && dy > 0 -> true
                        fling && dy < 0 -> false
                        else -> curPx >= mid
                    }
                    setSheetHeight(if (open) expandPx else peekPx)
                    true
                }
                else -> false
            }
        }

        // 拖拽把手
        val handleArea = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(8))
        }
        handleArea.addView(View(this).apply {
            background = GradientDrawable().apply {
                cornerRadius = dp(2).toFloat(); setColor(Color.parseColor("#D5D8DE"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(4))
        })
        handleArea.setOnTouchListener(touch)
        handleArea.setOnClickListener {
            setSheetHeight(if (curPx >= (peekPx + expandPx) / 2) peekPx else expandPx)
        }
        panel.addView(handleArea)

        // 图标 + 名称 + 域名
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(padH, 0, padH, dp(10))
        }
        val icoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(11).toFloat(); setColor(Color.parseColor("#2F6BFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply { setMargins(0, 0, dp(12), 0) }
        }
        icoBox.addView(TextView(this).apply {
            text = if (name.isNotEmpty()) name.substring(0, 1) else "?"
            textSize = 18f; setTextColor(Color.WHITE); typeface = Typeface.DEFAULT_BOLD
        })
        val icoImg = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            scaleType = ImageView.ScaleType.CENTER_CROP
        }
        icoBox.addView(icoImg)
        // 图标：包内文件优先，断网也能显示；包内没有再从网络取
        Thread {
            val bmp = runCatching {
                val local = if (id.isNotBlank()) {
                    assets.open("icons/" + id + ".webp").use { android.graphics.BitmapFactory.decodeStream(it) }
                } else null
                if (local != null) local else {
                    // 包内没有时才走网络：先 jsDelivr 镜像，失败再回退 GitHub Pages
                    val dv = intent?.getStringExtra(EXTRA_DATA_VER) ?: ""
                    val cdn = if (id.isNotBlank())
                        ICON_CDN + id + ".webp" + (if (dv.isNotBlank()) "?v=" + dv else "") else null
                    val pages = if (icon.isNotBlank()) ICON_BASE + icon else null
                    var bmp: android.graphics.Bitmap? = null
                    for (u in listOfNotNull(cdn, pages)) {
                        bmp = runCatching {
                            val conn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                            conn.connectTimeout = 8000
                            conn.readTimeout = 8000
                            conn.setRequestProperty("User-Agent", NAV_UA)
                            conn.inputStream.use { android.graphics.BitmapFactory.decodeStream(it) }
                        }.getOrNull()
                        if (bmp != null) break
                    }
                    bmp
                }
            }.getOrNull()
            if (bmp != null) runOnUiThread { icoImg.setImageBitmap(bmp) }
        }.start()

        val titles = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        titles.addView(TextView(this).apply {
            text = name; textSize = 17f; setTextColor(Color.parseColor("#111111")); typeface = Typeface.DEFAULT_BOLD
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        titles.addView(TextView(this).apply {
            text = hostOf(url); textSize = 12f; setTextColor(Color.parseColor("#8A8F99")); setPadding(0, dp(3), 0, 0)
        })
        head.addView(icoBox)
        head.addView(titles, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        head.setOnTouchListener(touch)
        panel.addView(head)

        // 内容区：可上下滚动
        val scroller = android.widget.ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        val body = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padH, 0, padH, dp(22))
        }
        scroller.addView(body)
        panel.addView(scroller)

        val crumb = buildString {
            if (cat.isNotBlank()) append(cat)
            if (sub.isNotBlank()) { if (isNotEmpty()) append(" · "); append(sub) }
        }

        // 分类 + 标签
        if (crumb.isNotBlank() || tagList.isNotEmpty()) {
            val hs = android.widget.HorizontalScrollView(this).apply {
                isHorizontalScrollBarEnabled = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            if (crumb.isNotBlank()) row.addView(chipView(crumb, "#2F6BFF", "#EDF2FF"))
            for (t in tagList) row.addView(chipView(t, "#4B5563", "#F3F4F6"))
            hs.addView(row)
            body.addView(hs)
        }

        // 一句简介
        if (desc.isNotBlank()) {
            body.addView(TextView(this).apply {
                text = desc; textSize = 14f; setTextColor(Color.parseColor("#333333"))
                setLineSpacing(dp(4).toFloat(), 1f); setPadding(0, dp(10), 0, 0)
            })
        }

        // 补充介绍（后台读取后填充）
        val longBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(4), 0, 0)
        }
        body.addView(longBox)

        // 网盘分享链接：在软件内直接解析，不跳浏览器
        if (isPanLink(url)) {
            body.addView(TextView(this).apply {
                text = "解析并下载"
                textSize = 15f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                typeface = Typeface.DEFAULT_BOLD
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor("#2F6BFF"))
                }
                isClickable = true
                setOnClickListener {
                    sendToResolver(url)
                    finish()
                }
            }, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(46)
            ).apply { setMargins(0, dp(12), 0, 0) })
            body.addView(TextView(this).apply {
                text = "识别到网盘分享链接，可在软件内直接解析下载"
                textSize = 11f; setTextColor(Color.parseColor("#8A8F99")); setPadding(0, dp(6), 0, 0)
            })
        }

        // 信息表
        val infoBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(14), 0, 0)
        }
        infoBox.addView(infoRow("域名", hostOf(url)))
        if (crumb.isNotBlank()) infoBox.addView(infoRow("分类", crumb))
        infoBox.addView(infoRow("标签", if (tagList.isEmpty()) "未标注" else tagList.joinToString("、")))
        if (desc.isNotBlank()) infoBox.addView(infoRow("简介", desc))
        val st = statusText(status)
        if (st.isNotBlank()) infoBox.addView(infoRow("巡检", st))
        body.addView(infoBox)

        // 操作
        val ops = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(14), 0, 0) }
        val sid = intent?.getStringExtra(EXTRA_ID) ?: ""
        if (sid.isNotBlank()) {
            var favBtn: TextView? = null
            favBtn = button(if (NavMarks.isFav(this, sid)) "已收藏" else "收藏") {
                val on = NavMarks.toggleFav(this, sid)
                Toast.makeText(this, if (on) "已加入收藏" else "已取消收藏", Toast.LENGTH_SHORT).show()
                favBtn?.text = if (on) "已收藏" else "收藏"
            }
            ops.addView(favBtn)
        }
        ops.addView(button("在浏览器打开") { runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) } })
        // PDF：默认交给浏览器，这里只提供一个可选的「下载到本地看」，点了才耗流量
        if (url.lowercase().contains(".pdf")) {
            ops.addView(button("下载到本地看") { confirmPdfDownload(url, name) })
        }
        val altU = intent?.getStringExtra(EXTRA_ALT_URL) ?: ""
        val altN = intent?.getStringExtra(EXTRA_ALT_NAME) ?: ""
        if (altU.isNotBlank()) {
            ops.addView(button(altN.ifBlank { "备用入口" }) {
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(altU))) }
            })
        }
        ops.addView(button("复制链接") { copyText(url) })
        ops.addView(button("分享") {
            val s = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, url) }
            runCatching { startActivity(Intent.createChooser(s, "分享链接")) }
        })
        body.addView(ops)

        // 编辑本页内容（保存在本机；导出 JSON 可回写站点数据）
        if (sid.isNotBlank()) {
            val editRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL; setPadding(0, dp(8), 0, 0)
            }
            editRow.addView(button("✎ 编辑本页内容") { openEditDialog(sid) })
            body.addView(editRow)
        }

        // 反馈
        body.addView(TextView(this).apply {
            text = "反馈"
            textSize = 13f; setTextColor(Color.parseColor("#8A8F99")); setPadding(0, dp(20), 0, dp(8))
        })
        val fb = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        fb.addView(button("复制反馈模板") {
            copyText("资源：" + name + "\n地址：" + url + "\n问题描述：")
        })
        fb.addView(button("加 QQ 群") {
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(QQ_GROUP_URL))) }
                .onFailure { copyText("1131617385") }
        })
        fb.addView(button("发邮件") {
            val subj = Uri.encode("资源反馈：" + name)
            val bodyTxt = Uri.encode("资源：" + name + "\n地址：" + url + "\n问题描述：")
            runCatching { startActivity(Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:" + FEEDBACK_MAIL + "?subject=" + subj + "&body=" + bodyTxt))) }
                .onFailure { copyText(FEEDBACK_MAIL) }
        })
        body.addView(fb)

        // 同类站点（后台读取后填充）
        val relBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(0, dp(18), 0, 0)
        }
        body.addView(relBox)

        body.addView(TextView(this).apply {
            text = "仅收录名称、简介与链接，不存储、不代理任何内容。"
            textSize = 11f; setTextColor(Color.parseColor("#A0A5AE")); setPadding(0, dp(20), 0, 0)
        })

        panel.setOnTouchListener(touch)

        if (id.isNotBlank()) {
            Thread {
                val long = readLongDesc(id)
                val rel = readRelatives(cat, id, 4)
                runOnUiThread {
                    for (p in long) longBox.addView(TextView(this).apply {
                        text = p; textSize = 14f; setTextColor(Color.parseColor("#333333"))
                        setLineSpacing(dp(5).toFloat(), 1f); setPadding(0, dp(6), 0, 0)
                    })
                    if (rel.isNotEmpty()) {
                        relBox.addView(TextView(this).apply {
                            text = "同类站点"
                            textSize = 13f; setTextColor(Color.parseColor("#8A8F99")); setPadding(0, 0, 0, dp(8))
                        })
                        for (r in rel) relBox.addView(relRow(r))
                    }
                }
            }.start()
        }

        return panel
    }

    private data class Rel(
        val id: String, val name: String, val url: String, val cat: String,
        val sub: String, val desc: String, val icon: String, val tags: String, val status: String
    )

    /** 编辑详情：名称/简介/分类/子类/标签/长介绍，保存进本机覆盖层后重建界面 */
    private fun openEditDialog(id: String) {
        val cur = NavOverrides.get(this, id) ?: NavOverrides.Ov(
            name = intent?.getStringExtra(EXTRA_NAME).orEmpty(),
            desc = intent?.getStringExtra(EXTRA_DESC).orEmpty(),
            cat = intent?.getStringExtra(EXTRA_CAT).orEmpty(),
            sub = intent?.getStringExtra(EXTRA_SUB).orEmpty(),
            tags = (intent?.getStringExtra(EXTRA_TAGS).orEmpty()).split("|").filter { it.isNotBlank() },
            long = readLongDesc(id)
        )
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; setPadding(dp(18), dp(4), dp(18), 0)
        }
        fun mkField(value: String, single: Boolean): EditText = EditText(this).apply {
            setText(value)
            if (!single) { minLines = 2; maxLines = 6 }
        }
        fun addField(label: String, v: View) {
            wrap.addView(TextView(this).apply {
                text = label; textSize = 12f; setTextColor(Color.parseColor("#8A8F99"))
                setPadding(0, dp(8), 0, 0)
            })
            wrap.addView(v)
        }
        val fName = mkField(cur.name, true)
        val fDesc = mkField(cur.desc, false)
        val fCat = mkField(cur.cat, true)
        val fSub = mkField(cur.sub, true)
        val fTags = mkField(cur.tags.joinToString("，"), true)
        val fLong = mkField(cur.long.joinToString("\n"), false)
        addField("名称", fName)
        addField("简介", fDesc)
        addField("分类", fCat)
        addField("子类", fSub)
        addField("标签（逗号分隔）", fTags)
        addField("长介绍（每行一段）", fLong)
        val sv = ScrollView(this).apply { addView(wrap) }
        AlertDialog.Builder(this)
            .setTitle("编辑详情")
            .setView(sv)
            .setPositiveButton("保存") { _, _ ->
                val tags = fTags.text.toString().split("，", ",", "、", " ")
                    .map { it.trim() }.filter { it.isNotBlank() }
                val long = fLong.text.toString().split("\n")
                    .map { it.trim() }.filter { it.isNotBlank() }
                NavOverrides.save(this, id, NavOverrides.Ov(
                    name = fName.text.toString().trim(),
                    desc = fDesc.text.toString().trim(),
                    cat = fCat.text.toString().trim(),
                    sub = fSub.text.toString().trim(),
                    tags = tags,
                    long = long
                ))
                Toast.makeText(this, "已保存，正在刷新详情", Toast.LENGTH_SHORT).show()
                recreate()
            }
            .setNeutralButton("恢复默认") { _, _ ->
                NavOverrides.remove(this, id)
                Toast.makeText(this, "已恢复默认内容", Toast.LENGTH_SHORT).show()
                recreate()
            }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 补充介绍：本机改过用覆盖层，否则读包内 longdesc.json */
    private fun readLongDesc(id: String): List<String> = runCatching {
        val ov = NavOverrides.get(this, id)
        if (ov != null && ov.long.isNotEmpty()) return@runCatching ov.long
        val raw = NavStore.assetText(this, "longdesc.json")
        if (raw.isBlank()) return@runCatching emptyList<String>()
        val arr = org.json.JSONObject(raw).optJSONArray(id) ?: return@runCatching emptyList<String>()
        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
    }.getOrDefault(emptyList())

    /** 同类站点：同分类里权重最高的几条 */
    private fun readRelatives(cat: String, selfId: String, n: Int): List<Rel> = runCatching {
        if (cat.isBlank()) return@runCatching emptyList<Rel>()
        val root = org.json.JSONObject(NavStore.readText(this))
        val arr = root.optJSONArray("links") ?: return@runCatching emptyList<Rel>()
        val pool = ArrayList<Pair<Int, Rel>>()
        for (i in 0 until arr.length()) {
            val x = arr.optJSONObject(i) ?: continue
            if (x.optString("id") == selfId) continue
            if (x.optString("cat") != cat) continue
            val tagsArr = x.optJSONArray("tags")
            val tags = buildString {
                if (tagsArr != null) for (j in 0 until tagsArr.length()) {
                    if (isNotEmpty()) append("|")
                    append(tagsArr.optString(j))
                }
            }
            pool.add(x.optInt("weight", 0) to Rel(
                x.optString("id"), x.optString("name"), x.optString("url"), x.optString("cat"),
                x.optString("sub"), x.optString("desc"), x.optString("icon"), tags, x.optString("status")
            ))
        }
        pool.sortedByDescending { it.first }.take(n).map { it.second }
    }.getOrDefault(emptyList())

    private fun relRow(r: Rel): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(9), 0, dp(9))
        }
        row.addView(TextView(this).apply {
            text = if (r.name.isNotEmpty()) r.name.substring(0, 1) else "?"
            textSize = 13f; setTextColor(Color.WHITE); gravity = Gravity.CENTER
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat(); setColor(Color.parseColor("#2F6BFF"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { setMargins(0, 0, dp(10), 0) }
        })
        val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(TextView(this).apply {
            text = r.name; textSize = 14f; setTextColor(Color.parseColor("#222222"))
            maxLines = 1; ellipsize = TextUtils.TruncateAt.END
        })
        col.addView(TextView(this).apply {
            text = hostOf(r.url); textSize = 11f; setTextColor(Color.parseColor("#9AA0A6"))
        })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        row.setOnClickListener { openAnother(r) }
        return row
    }

    /** 打开同类的另一个站点：换本 Activity 的页面，返回键回到列表 */
    private fun openAnother(r: Rel) {
        val tagList = if (r.tags.isBlank()) arrayListOf() else ArrayList(r.tags.split("|"))
        val i = Intent(this, WebViewActivity::class.java).apply {
            putExtra(EXTRA_URL, r.url)
            putExtra(EXTRA_NAME, r.name)
            putExtra(EXTRA_CAT, r.cat)
            putExtra(EXTRA_SUB, r.sub)
            putExtra(EXTRA_DESC, r.desc)
            putExtra(EXTRA_ICON, r.icon)
            putExtra(EXTRA_ID, r.id)
            putExtra(EXTRA_TAGS, tagList.joinToString("|"))
            putExtra(EXTRA_STATUS, r.status)
        }
        startActivity(i)
        finish()
    }

    private fun chipView(text: String, fg: String, bg: String): TextView =
        TextView(this).apply {
            this.text = text; textSize = 12f; setTextColor(Color.parseColor(fg))
            background = GradientDrawable().apply {
                cornerRadius = dp(6).toFloat(); setColor(Color.parseColor(bg))
            }
            setPadding(dp(9), dp(4), dp(9), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, dp(6), dp(8), 0) }
        }

    private fun infoRow(k: String, v: String): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, dp(6))
        }
        row.addView(TextView(this).apply {
            text = k; textSize = 13f; setTextColor(Color.parseColor("#9AA0A6"))
            layoutParams = LinearLayout.LayoutParams(dp(52), ViewGroup.LayoutParams.WRAP_CONTENT)
        })
        row.addView(TextView(this).apply {
            text = v; textSize = 13f; setTextColor(Color.parseColor("#333333"))
        })
        return row
    }

    private fun copyText(t: String) {
        runCatching {
            val cm = getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
            cm.setPrimaryClip(android.content.ClipData.newPlainText("xuetong", t))
            Toast.makeText(this, "已复制", Toast.LENGTH_SHORT).show()
        }
    }

    /** 网盘分享链接判断：命中才显示「解析并下载」，避免普通站点误触 */
    private fun isPanLink(u: String): Boolean {
        val h = hostOf(u).lowercase()
        val keys = listOf(
            "pan.quark.cn", "drive.uc.cn", "pan.xunlei.com", "pan.baidu.com", "yun.baidu.com",
            "aliyundrive.com", "alipan.com", "115.com", "115cdn.com", "123pan.com", "123684.com",
            "lanzou", "caiyun.139.com", "jianguoyun.com", "share.weiyun.com", "pan.wo.cn",
            "cloud.189.cn", "mypikpak.com"
        )
        return keys.any { h.contains(it) }
    }

    private fun statusText(s: String): String = when (s) {
        "ok" -> "最近一次巡检正常"
        "blocked" -> "最近一次巡检被目标站拦截"
        "env" -> "最近一次巡检环境不通"
        "server_error" -> "最近一次巡检服务器报错，可试备用入口"
        "other" -> "最近一次巡检状态不明，可试备用入口"
        "dead" -> "最近一次巡检未连通，可试备用入口"
        else -> ""
    }

    private fun setSheetHeight(h: Int) {
        curPx = h
        val p = sheet ?: return
        val lp = p.layoutParams as FrameLayout.LayoutParams
        lp.height = h
        p.layoutParams = lp
        applySheetShape(p, h >= expandPx - dp(4))
    }

    private fun applySheetShape(v: View, expanded: Boolean) {
        val d = GradientDrawable()
        val r = dp(if (expanded) 0 else 18).toFloat()
        d.cornerRadii = floatArrayOf(r, r, r, r, 0f, 0f, 0f, 0f)
        d.setColor(Color.WHITE)
        v.background = d
    }

    /** PDF 下载前的确认：非 Wi-Fi 时先提醒会用移动流量 */
    private fun confirmPdfDownload(url: String, name: String) {
        val open = {
            runCatching {
                startActivity(
                    Intent(this, PdfReaderActivity::class.java)
                        .putExtra(PdfReaderActivity.EXTRA_URL, url)
                        .putExtra(PdfReaderActivity.EXTRA_TITLE, name)
                )
            }
        }
        if (isWifi()) {
            open()
        } else {
            android.app.AlertDialog.Builder(this)
                .setTitle("当前不是 Wi-Fi")
                .setMessage("在软件内查看需要先把整本 PDF 下载到本机，文件可能几 MB 到几十 MB，会消耗移动流量。仍然继续？")
                .setPositiveButton("继续下载") { _, _ -> open() }
                .setNegativeButton("取消", null)
                .show()
        }
    }

    private fun isWifi(): Boolean = runCatching {
        val cm = getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasTransport(android.net.NetworkCapabilities.TRANSPORT_WIFI) == true
    }.getOrDefault(false)

    private fun button(text: String, onClick: () -> Unit): TextView =
        TextView(this).apply {
            this.text = text; textSize = 13f; setTextColor(Color.parseColor("#1A1A1A"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(9).toFloat(); setColor(Color.parseColor("#F0F2F5")) }
            setPadding(dp(16), dp(9), dp(16), dp(9))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                .apply { setMargins(0, 0, dp(10), 0) }
        }

    private fun addFound(url: String, kind: String) {
        if (found.containsKey(url) || found.size >= 40) return
        found[url] = kind
        runOnUiThread {
            findBtn?.let {
                it.visibility = View.VISIBLE
                it.text = "\u2193 ${found.size}"
            }
        }
    }

    private fun showFound() {
        if (found.isEmpty()) return
        val urls = found.keys.toList()
        val labels = urls.map { u ->
            found[u] + "  \u00B7  " + u.substringAfterLast('/').take(56)
        }.toTypedArray()
        android.app.AlertDialog.Builder(this)
            .setTitle("发现 ${urls.size} 个可下载资源")
            .setItems(labels) { _, i ->
                val u = urls[i]
                if (found[u] == "HLS") {
                    Toast.makeText(this, "播放列表交给云析处理", Toast.LENGTH_SHORT).show()
                    sendToResolver(u)
                } else {
                    downloadWithHeaders(u)
                }
            }
            .setMessage("选中后交给云析的解析器处理")
            .setNegativeButton("关闭", null)
            .show()
    }

    /**
     * 带防盗链请求头直接下载。
     * 很多影视站/图床的资源光有 URL 打不开，必须带 Referer 和 Cookie，
     * 这里从当前 WebView 取，交给系统 DownloadManager 落盘。
     */
    private fun downloadWithHeaders(url: String) {
        runCatching {
            val dm = getSystemService(android.content.Context.DOWNLOAD_SERVICE) as DownloadManager
            val req = DownloadManager.Request(Uri.parse(url))
            val wv = web
            val referer = wv?.url ?: url
            req.addRequestHeader("Referer", referer)
            val ua = wv?.settings?.userAgentString
            if (!ua.isNullOrBlank()) req.addRequestHeader("User-Agent", ua)
            val cookie = CookieManager.getInstance().getCookie(url)
            if (!cookie.isNullOrBlank()) req.addRequestHeader("Cookie", cookie)
            req.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, nameFromUrl(url))
            req.setTitle(nameFromUrl(url))
            dm.enqueue(req)
            Toast.makeText(this, "已开始下载：${nameFromUrl(url)}", Toast.LENGTH_SHORT).show()
        }.onFailure {
            Toast.makeText(this, "下载失败：${it.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun nameFromUrl(url: String): String {
        val base = url.substringBefore('?').substringAfterLast('/')
        val name = if (base.isBlank() || !base.contains('.')) "xuetong_${System.currentTimeMillis()}.mp4" else base
        return name.take(120)
    }

    /** 把链接交给云析的解析页（ACTION_SEND + EXTRA_TEXT） */
    private fun sendToResolver(url: String) {
        runCatching {
            startActivity(
                Intent(this, com.yunx.app.MainActivity::class.java).apply {
                    action = Intent.ACTION_SEND
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, url)
                    addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                }
            )
        }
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
        const val EXTRA_ID = "nav_id"
        const val EXTRA_TAGS = "nav_tags"
        const val EXTRA_STATUS = "nav_status"
        const val EXTRA_ALT_NAME = "nav_alt_name"
        const val EXTRA_ALT_URL = "nav_alt_url"
        const val EXTRA_DATA_VER = "nav_data_ver"
        private const val QQ_GROUP_URL = "https://qun.qq.com/universal-share/share?ac=1&busi_data=eyJncm91cENvZGUiOiIxMTMxNjE3Mzg1In0=&svctype=4"
        private const val FEEDBACK_MAIL = "fictional-doodle.percolate882@passinbox.com"
        private const val ICON_BASE = "https://3208259164.github.io/XuetongNavigator/"
        private const val ICON_CDN = "https://cdn.jsdelivr.net/gh/3208259164/XuetongNavigator@main/icons/"
        private const val NAV_UA =
            "Mozilla/5.0 (Linux; Android 13; Mobile) AppleWebKit/537.36 (KHTML, like Gecko) " +
                "Chrome/120.0.0.0 Mobile Safari/537.36"
    }
}
