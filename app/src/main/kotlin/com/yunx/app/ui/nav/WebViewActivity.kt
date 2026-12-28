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
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.yunx.app.data.plugin.PluginHook
import com.yunx.app.data.guard.GuardLists
import com.yunx.app.data.guard.GuardRules
import com.yunx.app.data.guard.GuardSettings
import com.yunx.app.data.guard.GuardStats
import android.webkit.GeolocationPermissions
import android.webkit.PermissionRequest
import android.webkit.WebResourceError
import androidx.webkit.SafeBrowsingResponseCompat
import androidx.webkit.WebViewClientCompat
import com.yunx.app.data.sniff.SniffEngine
import com.yunx.app.data.sniff.SniffHook
import com.yunx.app.data.sniff.SniffItem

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
    private var rootView: FrameLayout? = null
    private var sniff: SniffEngine? = null
    private var sniffUi: SniffPageController? = null
    private var sniffBridge: com.yunx.app.data.sniff.SniffBridge? = null
    private var fullMode = false
    private var fullBack: TextView? = null
    private var fullToggle: TextView? = null
    private val httpsBypass = HashSet<String>()

    private var peekPx = 0
    private var expandPx = 0
    private var curPx = 0
    private var downRawY = 0f
    private var startPx = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardLists.ensureLoaded(this)
        GuardStats.ensureLoaded(this)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) { finish(); return }
        fullMode = intent?.getBooleanExtra(EXTRA_FULL, false) == true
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
        val eng = SniffEngine()
        sniff = eng
        val wv = WebView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            setBackgroundColor(Color.WHITE)
            settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                databaseEnabled = false
                loadWithOverviewMode = true
                useWideViewPort = true
                builtInZoomControls = true
                displayZoomControls = false
                mixedContentMode = if (GuardSettings.get(this@WebViewActivity, GuardSettings.HTTPS)) WebSettings.MIXED_CONTENT_NEVER_ALLOW else WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                mediaPlaybackRequiresUserGesture = true
                allowFileAccess = false
                allowContentAccess = false
                userAgentString = userAgentString.replace("; wv", "")
            }
            runCatching { settings.setSafeBrowsingEnabled(true) }
            webViewClient = object : WebViewClientCompat() {
                // 0.1.101 浏览器防护：外部应用跳转拦截、本地风险域名警示、HTTPS 优先、清除追踪参数
                override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                    val u = request?.url ?: return false
                    val scheme = u.scheme ?: return false
                    val pageHost = GuardRules.hostOf(view?.url)
                    if (scheme != "http" && scheme != "https") {
                        if (GuardSettings.get(this@WebViewActivity, GuardSettings.JUMP)) {
                            GuardStats.add(this@WebViewActivity, "jump", pageHost ?: "")
                            confirmExternalJump(u, pageHost)
                            return true
                        }
                        runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) }
                        return true
                    }
                    val main = request.isForMainFrame
                    val host = u.host?.lowercase().orEmpty()
                    if (main && GuardSettings.get(this@WebViewActivity, GuardSettings.RISK) &&
                        GuardLists.isRiskUrl(u.toString(), pageHost)
                    ) {
                        GuardStats.add(this@WebViewActivity, "risk", host)
                        confirmRiskSite(u.toString(), view)
                        return true
                    }
                    if (main && scheme == "http" && GuardSettings.get(this@WebViewActivity, GuardSettings.HTTPS) &&
                        host.isNotBlank() && !httpsBypass.contains(host)
                    ) {
                        view?.loadUrl(u.toString().replaceFirst("http://", "https://"))
                        return true
                    }
                    if (main && GuardSettings.get(this@WebViewActivity, GuardSettings.STRIP)) {
                        val stripped = GuardRules.stripTrackingParams(u.toString())
                        if (stripped != u.toString()) {
                            view?.loadUrl(stripped)
                            return true
                        }
                    }
                    return false
                }

                // HTTPS 升级失败（站点不支持 https 或证书不通过）→ 回退一次 http，记入本会话豁免表避免死循环
                override fun onReceivedError(view: WebView?, request: WebResourceRequest?, error: WebResourceError?) {
                    val u = request?.url?.toString() ?: return
                    if (request?.isForMainFrame == true && u.startsWith("https://")) {
                        val host = request.url.host?.lowercase().orEmpty()
                        if (host.isNotBlank() && httpsBypass.add(host)) {
                            runCatching { view?.loadUrl(u.replaceFirst("https://", "http://")) }
                        }
                    }
                }

                // 系统 Safe Browsing 命中：计数并显示自己的警示框（默认返回安全页）
                override fun onSafeBrowsingHit(
                    view: WebView,
                    request: WebResourceRequest,
                    threatType: Int,
                    callback: SafeBrowsingResponseCompat
                ) {
                    val host = request.url.host?.lowercase().orEmpty()
                    GuardStats.add(this@WebViewActivity, "risk", host)
                    runCatching {
                        AlertDialog.Builder(this@WebViewActivity)
                            .setTitle("风险网站警告")
                            .setMessage("安全浏览把这个网址标记为已知威胁（钓鱼、恶意软件或诈骗）。\n\n" + request.url.toString())
                            .setPositiveButton("仍然访问") { _, _ -> runCatching { callback.proceed(true) } }
                            .setNegativeButton("返回安全页面") { _, _ -> runCatching { callback.backToSafety(true) } }
                            .setCancelable(false)
                            .show()
                    }
                }
                override fun onPageStarted(view: WebView?, u: String?, f: Bitmap?) {
                    hostView?.text = hostOf(u ?: "")
                    sniffBridge?.base = u ?: ""
                }

                override fun onPageFinished(view: WebView?, u: String?) {
                    if (view != null && !u.isNullOrBlank()) {
                        sniffBridge?.base = u
                        PluginHook.onPageFinished(view, u, this@WebViewActivity)
                        // 旧内核没有文档开始注入：补注入一次 hook，再触发一次 DOM 扫描
                        if (sniffBridge?.docStart != true) runCatching { view.evaluateJavascript(SniffHook.HOOK_JS, null) }
                        runCatching { view.evaluateJavascript("window.__navSniffScan&&window.__navSniffScan()", null) }
                    }
                }

                // 资源嗅探：记录所有子资源请求（URL + 请求头 + Sec-Fetch-Dest / Accept 分类提示）
                override fun shouldInterceptRequest(view: WebView?, request: WebResourceRequest?): android.webkit.WebResourceResponse? {
                    return try {
                        val u = request?.url?.toString() ?: return null
                        // 浏览器防护：广告 / 追踪器 / 风险域名子资源拦截（同站放行）
                        val pageHost = GuardRules.hostOf(sniffBridge?.base ?: view?.url)
                        val blockedCat = GuardLists.check(this@WebViewActivity, u, pageHost)
                        if (blockedCat != null) {
                            GuardStats.add(this@WebViewActivity, blockedCat, GuardRules.hostOf(u) ?: "")
                            return android.webkit.WebResourceResponse(
                                "text/plain", "utf-8", java.io.ByteArrayInputStream(ByteArray(0))
                            )
                        }
                        val h = request.requestHeaders ?: emptyMap()
                        val dest = h["Sec-Fetch-Dest"] ?: ""
                        val accept = h["Accept"] ?: ""
                        val changed = sniff?.record(
                            u, base = sniffBridge?.base, source = "net", headers = h, dest = dest, accept = accept
                        ) == true
                        if (changed) runOnUiThread { sniffUi?.updateFab() }
                        null
                    } catch (e: Exception) {
                        null
                    }
                }
            }
            webChromeClient = object : WebChromeClient() {
                override fun onProgressChanged(view: WebView?, newProgress: Int) {
                    prog?.progress = newProgress
                    prog?.visibility = if (newProgress >= 100) View.GONE else View.VISIBLE
                }

                // 网页权限请求（摄像头 / 麦克风等）：默认拒绝
                override fun onPermissionRequest(request: PermissionRequest?) {
                    runCatching { request?.deny() }
                    Toast.makeText(this@WebViewActivity, "已拒绝网页的摄像头或麦克风请求", Toast.LENGTH_SHORT).show()
                }

                // 定位请求：默认拒绝，不弹系统授权
                override fun onGeolocationPermissionsShowPrompt(origin: String?, callback: GeolocationPermissions.Callback?) {
                    runCatching { callback?.invoke(origin, false, false) }
                }
            }
            setDownloadListener { dlUrl, _, _, _, _ ->
                runCatching { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(dlUrl))) }
            }
            runCatching { PluginHook.attach(this, this@WebViewActivity) }
            runCatching { sniffBridge = SniffHook.attach(this, eng) { runOnUiThread { sniffUi?.updateFab() } } }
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

        rootView = root
        // 0.1.96：嗅探资源列表（浮钮 + 独立列表页 + 图片查看器），全屏 / 推特式共用同一个 WebView
        val ctrl = SniffPageController(
            this, root, eng,
            { item -> currentHeaders(item.url, item.headers) },
            { item -> enqueueResource(item) },
            { list -> batchDownload(list) },
            { msg -> Toast.makeText(this, msg, Toast.LENGTH_SHORT).show() }
        )
        sniffUi = ctrl
        root.addView(ctrl.createFab())
        ctrl.updateFab()
        // 全屏模式的浮动按钮：返回 / 切回推特式
        val fb = TextView(this).apply {
            text = "\u2190"; textSize = 18f; setTextColor(Color.parseColor("#1A1A1A"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#F2FFFFFF")) }
            elevation = dp(6).toFloat()
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(dp(38), dp(38)).apply {
                gravity = Gravity.TOP or Gravity.START
                leftMargin = dp(10); topMargin = dp(30)
            }
            setOnClickListener { finish() }
        }
        fullBack = fb
        root.addView(fb)
        val ft = TextView(this).apply {
            text = "推特式"; textSize = 13f; setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply { cornerRadius = dp(16).toFloat(); setColor(Color.parseColor("#CC1A1A1A")) }
            elevation = dp(6).toFloat()
            visibility = View.GONE
            setPadding(dp(12), dp(7), dp(12), dp(7))
            layoutParams = FrameLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP or Gravity.END
                rightMargin = dp(10); topMargin = dp(30)
            }
            setOnClickListener { setFullMode(false) }
        }
        fullToggle = ft
        root.addView(ft)

        setContentView(root)
        applyMode()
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
        val more = TextView(this).apply {
            text = "\u22EF"; textSize = 22f; setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(4), 0, dp(12), dp(4)); setOnClickListener { showMenu() }
        }
        toolbar.addView(back); toolbar.addView(hostView); toolbar.addView(more)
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

    // ─────────────── 0.1.94 资源嗅探（所有可下载文件）与独立列表页 ───────────────

    /** 请求头：优先用嗅探时该资源自己带上的 Referer / UA / Cookie，缺的用当前页面补 */
    private fun currentHeaders(url: String, captured: Map<String, String>? = null): Map<String, String> {
        val h = LinkedHashMap<String, String>()
        if (captured != null) {
            for ((k, v) in captured) {
                if (k.equals("Referer", true) || k.equals("User-Agent", true) ||
                    k.equals("Cookie", true) || k.equals("Origin", true) || k.equals("Authorization", true)
                ) {
                    if (v.isNotBlank()) h[k] = v
                }
            }
        }
        val wv = web
        val ref = wv?.url
        if (!h.containsKey("Referer") && !ref.isNullOrBlank()) h["Referer"] = ref
        val ua = wv?.settings?.userAgentString
        if (!h.containsKey("User-Agent") && !ua.isNullOrBlank()) h["User-Agent"] = ua
        if (!h.containsKey("Cookie")) {
            val ck = runCatching { CookieManager.getInstance().getCookie(url) }.getOrNull()
            if (!ck.isNullOrBlank()) h["Cookie"] = ck
        }
        return h
    }

    /** m3u8 先解析清晰度（多个变体时让用户选），其他直接入队 */
    private fun enqueueResource(item: SniffItem) {
        val url = item.url
        if (item.kind == "HLS") {
            val headers = currentHeaders(url, item.headers)
            Toast.makeText(this, "正在解析清晰度…", Toast.LENGTH_SHORT).show()
            Thread {
                val variants = runCatching {
                    kotlinx.coroutines.runBlocking {
                        com.yunx.app.data.download.HlsDownloader.listVariants(url, headers)
                    }
                }.getOrDefault(emptyList())
                runOnUiThread {
                    if (variants.size > 1) {
                        val labels = variants.map { v ->
                            (if (v.resolution.isNotBlank()) v.resolution + "  " else "") +
                                (v.bandwidth / 1000).toString() + " kbps"
                        }.toTypedArray()
                        android.app.AlertDialog.Builder(this)
                            .setTitle("选择清晰度")
                            .setItems(labels) { _, i -> enqueueDownload(variants[i].url, item.headers) }
                            .setNegativeButton("取消", null)
                            .show()
                    } else {
                        enqueueDownload(url, item.headers)
                    }
                }
            }.start()
        } else {
            enqueueDownload(url, item.headers)
        }
    }

    /** 多选批量下载：逐条直接入队（带各自捕获的请求头）；m3u8 自动取最高码率，不逐条弹窗 */
    private fun batchDownload(items: List<SniffItem>) {
        val list = items.take(300)
        Toast.makeText(this, "已加入 " + list.size + " 个下载", Toast.LENGTH_SHORT).show()
        Thread {
            for (it in list) {
                runCatching {
                    var target = it.url
                    if (it.kind == "HLS") {
                        val vs = runCatching {
                            kotlinx.coroutines.runBlocking {
                                com.yunx.app.data.download.HlsDownloader.listVariants(it.url, currentHeaders(it.url, it.headers))
                            }
                        }.getOrDefault(emptyList())
                        val best = vs.maxByOrNull { v -> v.bandwidth }?.url
                        if (!best.isNullOrBlank()) target = best
                    }
                    enqueueDownload(target, it.headers, true)
                }
            }
        }.start()
    }

    /** 入队到 App 的下载中心（内置分片下载器 / 用户选的 Gopeed 引擎都由 DownloadManager 自己路由） */
    private fun enqueueDownload(url: String, captured: Map<String, String>? = null, silent: Boolean = false) {
        val headers = currentHeaders(url, captured)
        val name = nameFromUrl(url)
        Thread {
            runCatching {
                kotlinx.coroutines.runBlocking {
                    com.yunx.app.data.download.DownloadManagerHolder.get(applicationContext)
                        .enqueue(url = url, fileName = name, headers = headers)
                }
            }.onFailure { e ->
                runOnUiThread {
                    Toast.makeText(this, "加入下载失败：" + (e.message ?: e.toString()), Toast.LENGTH_SHORT).show()
                }
            }
        }.start()
        if (!silent) Toast.makeText(this, "已加入下载：" + name, Toast.LENGTH_SHORT).show()
    }

    private fun nameFromUrl(url: String): String {
        val base = url.substringBefore('?').substringAfterLast('/')
        var name = if (base.isBlank() || !base.contains('.')) {
            "xuetong_" + System.currentTimeMillis() + ".mp4"
        } else {
            runCatching { java.net.URLDecoder.decode(base, "UTF-8") }.getOrDefault(base)
        }
        if (name.contains(".m3u8", true) || name.contains(".m3u", true)) {
            name = name.replace(Regex("\\.m3u8?$", RegexOption.IGNORE_CASE), ".mp4")
        }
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

    /** 外部应用跳转确认（0.1.101）：不直接拉起，用户确认后再打开 */
    private fun confirmExternalJump(u: Uri, pageHost: String?) {
        val scheme = (u.scheme ?: "").lowercase()
        AlertDialog.Builder(this)
            .setTitle("是否打开外部应用")
            .setMessage((pageHost ?: "当前网页") + " 想要打开其他应用（" + scheme + "://）\n" + u)
            .setPositiveButton("打开") { _, _ -> runCatching { startActivity(Intent(Intent.ACTION_VIEW, u)) } }
            .setNegativeButton("取消", null)
            .show()
    }

    /** 本地风险名单命中的警示（系统 Safe Browsing 之外的第二道） */
    private fun confirmRiskSite(url: String, view: WebView?) {
        AlertDialog.Builder(this)
            .setTitle("风险网站警告")
            .setMessage("这个网址在钓鱼或恶意网站名单里：\n\n" + url)
            .setPositiveButton("仍然访问") { _, _ -> runCatching { view?.loadUrl(url) } }
            .setNegativeButton("返回安全页面") { _, _ -> runCatching { if (view?.canGoBack() == true) view.goBack() } }
            .setCancelable(false)
            .show()
    }

    /** 0.1.96：全屏 / 推特式 = 同一个 WebView 的两种布局，切换不重载页面，已嗅探资源不丢 */
    private fun setFullMode(full: Boolean) {
        fullMode = full
        applyMode()
    }

    private fun applyMode() {
        bar?.visibility = if (fullMode) View.GONE else View.VISIBLE
        sheet?.visibility = if (fullMode) View.GONE else View.VISIBLE
        fullBack?.visibility = if (fullMode) View.VISIBLE else View.GONE
        fullToggle?.visibility = if (fullMode) View.VISIBLE else View.GONE
        sniffUi?.setFabBottomMargin(if (fullMode) dp(92) else peekPx + dp(18))
    }

    private fun showMenu() {
        val wv = web ?: return
        val anchor = bar ?: return
        val pop = PopupMenu(this, anchor)
        pop.menu.add("保护报告").setOnMenuItemClickListener {
            runCatching { startActivity(Intent(this@WebViewActivity, ProtectionReportActivity::class.java)) }
            true
        }
        pop.menu.add("刷新").setOnMenuItemClickListener { wv.reload(); true }
        pop.menu.add(if (fullMode) "推特式浏览" else "全屏浏览").setOnMenuItemClickListener {
            setFullMode(!fullMode)
            true
        }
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
        if (sniffUi?.handleBack() == true) return
        val wv = web
        if (wv != null && wv.canGoBack()) wv.goBack() else super.onBackPressed()
    }

    override fun onPause() {
        super.onPause()
        runCatching { GuardStats.flush(this) }
    }

    override fun onDestroy() {
        runCatching { GuardStats.flush(this) }
        runCatching { sniffUi?.release() }
        sniffUi = null
        web?.let { it.loadUrl("about:blank"); it.destroy() }
        web = null
        super.onDestroy()
    }

    private fun hostOf(u: String): String = runCatching { Uri.parse(u).host ?: u }.getOrDefault(u)
    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_URL = "nav_url"
        const val EXTRA_FULL = "nav_full"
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
