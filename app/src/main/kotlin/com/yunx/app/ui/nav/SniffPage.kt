/*
 * 学通导航 - 网页嗅探资源列表（0.1.96）
 *
 * 交互照 KB 视频工厂 / Via 的资源列表：
 *   - 右下角可拖动圆浮钮，显示已发现数量
 *   - 点开是全屏独立列表：按类型分组（视频/音频/图片/文档/压缩包/其他，带数量）
 *   - 每行：缩略图 + 文件名 + 域名 + 大小 + ⋯ 菜单（下载 / 打开 / 分享 / 复制链接）
 *   - 图片直接加载真实缩略图，点开全屏查看器（双指缩放、左右切换）
 *   - 底栏：排序 / 选择 / 下载（多选批量）
 *
 * 嗅探收集在 SniffEngine，这里只管界面。
 */
package com.yunx.app.ui.nav

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.util.LruCache
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import com.yunx.app.data.network.HttpClients
import com.yunx.app.data.sniff.SniffEngine
import com.yunx.app.data.sniff.SniffItem
import com.yunx.app.data.sniff.SniffProbe
import com.yunx.app.data.sniff.SniffRules
import okhttp3.Request
import java.util.concurrent.Executors

class SniffPageController(
    private val act: Activity,
    private val root: FrameLayout,
    private val engine: SniffEngine,
    private val headersOf: (SniffItem) -> Map<String, String>,
    private val onDownload: (SniffItem) -> Unit,
    private val onBatchDownload: (List<SniffItem>) -> Unit,
    private val onToast: (String) -> Unit
) {

    private var fab: TextView? = null
    private var page: FrameLayout? = null
    private var viewer: FrameLayout? = null
    private var viewerList: List<SniffItem> = emptyList()
    private var viewerIdx: Int = 0
    private var viewerImg: ZoomableImageView? = null
    private var viewerName: TextView? = null
    private var listBox: LinearLayout? = null
    private var tabsRow: LinearLayout? = null
    private var bottomBar: LinearLayout? = null
    private var bottomSelect: TextView? = null
    private var bottomDownload: TextView? = null
    private var titleView: TextView? = null

    private var cat: String = "all"
    private var sort: Int = 0 // 0 发现顺序 1 大小 2 域名 3 名称
    private var selectMode = false
    private val selected = LinkedHashSet<String>()
    private val collapsed = HashSet<String>()

    private val handler = Handler(Looper.getMainLooper())
    private var renderScheduled = false

    // ─────────────── 浮钮 ───────────────

    fun createFab(): TextView {
        val size = dp(48)
        val v = TextView(act).apply {
            textSize = 13f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#2F6BFF"))
            }
            elevation = dp(10).toFloat()
            visibility = View.GONE
            layoutParams = FrameLayout.LayoutParams(size, size).apply {
                gravity = Gravity.BOTTOM or Gravity.END
                rightMargin = dp(12)
                bottomMargin = dp(70)
            }
            setOnClickListener { show() }
            var dx = 0f
            var dy = 0f
            var downRawX = 0f
            var downRawY = 0f
            var moved = false
            setOnTouchListener { vw, e ->
                when (e.actionMasked) {
                    MotionEvent.ACTION_DOWN -> {
                        downRawX = e.rawX
                        downRawY = e.rawY
                        dx = vw.translationX
                        dy = vw.translationY
                        moved = false
                        true
                    }
                    MotionEvent.ACTION_MOVE -> {
                        val mx = e.rawX - downRawX
                        val my = e.rawY - downRawY
                        if (Math.abs(mx) > dp(4) || Math.abs(my) > dp(4)) moved = true
                        val minX = -vw.left.toFloat()
                        val maxX = (root.width - vw.width - vw.left).toFloat()
                        val minY = -vw.top.toFloat()
                        val maxY = (root.height - vw.height - vw.top).toFloat()
                        vw.translationX = (dx + mx).coerceIn(minX, maxX)
                        vw.translationY = (dy + my).coerceIn(minY, maxY)
                        true
                    }
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                        if (!moved) vw.performClick()
                        true
                    }
                    else -> false
                }
            }
        }
        fab = v
        return v
    }

    fun updateFab() {
        val f = fab ?: return
        val n = engine.count()
        f.visibility = if (n > 0 && page == null) View.VISIBLE else if (n > 0) View.GONE else View.GONE
        f.text = if (n > 99) "99+" else n.toString()
    }

    fun setFabBottomMargin(px: Int) {
        val f = fab ?: return
        val lp = f.layoutParams as? FrameLayout.LayoutParams ?: return
        lp.bottomMargin = px
        f.layoutParams = lp
    }

    // ─────────────── 列表页 ───────────────

    fun isOpen(): Boolean = page != null

    fun show() {
        if (page != null) { render(); return }
        if (engine.count() == 0) return
        val pg = FrameLayout(act).apply { setBackgroundColor(Color.WHITE) }
        val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        pg.addView(col, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))

        // 顶栏
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(8), dp(6))
            setBackgroundColor(Color.WHITE)
        }
        top.addView(TextView(act).apply {
            text = "\u2190"
            textSize = 20f
            setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(12), 0, dp(8), dp(2))
            setOnClickListener { close() }
        })
        val tvTitle = TextView(act).apply {
            text = "资源列表"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1A1A1A"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleView = tvTitle
        top.addView(tvTitle)
        top.addView(pill("选择", "#F0F2F5", Color.parseColor("#1A1A1A")) {
            selectMode = !selectMode
            if (!selectMode) selected.clear()
            render()
        })
        top.addView(pill("复制全部", "#F0F2F5", Color.parseColor("#1A1A1A")) {
            val all = engine.list().joinToString("\n") { it.url }
            copyText(all)
        })
        col.addView(top)

        // 类型 chips
        val hs = HorizontalScrollView(act).apply { isHorizontalScrollBarEnabled = false }
        val tr = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(10), 0, dp(10), dp(8))
        }
        hs.addView(tr)
        col.addView(hs)
        tabsRow = tr

        // 列表
        val scroll = ScrollView(act).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
            isFillViewport = true
        }
        val lb = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(8), 0, dp(8), dp(12))
        }
        scroll.addView(lb, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        col.addView(scroll)
        listBox = lb

        // 底栏：排序 / 取消(或选择) / 下载
        val bb = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), dp(8), dp(12), dp(12))
            setBackgroundColor(Color.parseColor("#FAFAFA"))
        }
        bb.addView(pill("排序", "#F0F2F5", Color.parseColor("#1A1A1A")) { showSortMenu(it) })
        bb.addView(View(act).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        val bsel = pill("全选", "#F0F2F5", Color.parseColor("#1A1A1A")) {
            val vis = visibleItems()
            if (selected.size >= vis.size && vis.isNotEmpty()) selected.clear() else {
                selected.clear()
                for (i in vis) selected.add(i.url)
            }
            selectMode = true
            render()
        }
        bb.addView(bsel)
        bottomSelect = bsel
        val bdl = pill("下载全部", "#2F6BFF", Color.WHITE) {
            val targets = if (selected.isNotEmpty()) {
                val l = engine.list().filter { selected.contains(it.url) }
                l
            } else visibleItems()
            if (targets.isEmpty()) { onToast("没有可下载的资源"); return@pill }
            onBatchDownload(targets)
        }
        bb.addView(bdl)
        bottomDownload = bdl
        col.addView(bb)
        bottomBar = bb

        root.addView(pg, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        page = pg
        updateFab()
        render()
        startProbe()
    }

    fun close(): Boolean {
        val p = page ?: return false
        closeViewer()
        page = null
        listBox = null
        tabsRow = null
        bottomBar = null
        titleView = null
        runCatching { root.removeView(p) }
        updateFab()
        return true
    }

    /** Activity onBackPressed 调它：查看器 → 列表页 → false（交回网页后退） */
    fun handleBack(): Boolean {
        if (viewer != null) { closeViewer(); return true }
        if (page != null) { close(); return true }
        return false
    }

    fun release() {
        close()
        handler.removeCallbacksAndMessages(null)
    }

    private fun visibleItems(): List<SniffItem> {
        val all = engine.list()
        val filtered = if (cat == "all") all else all.filter { it.cat == cat }
        return sortItems(filtered)
    }

    private fun sortItems(list: List<SniffItem>): List<SniffItem> = when (sort) {
        1 -> list.sortedWith(compareByDescending<SniffItem> { it.size }.thenBy { it.url })
        2 -> list.sortedWith(compareBy<SniffItem> { SniffRules.hostOf(it.url) }.thenBy { it.url })
        3 -> list.sortedWith(compareBy<SniffItem> { SniffRules.nameFromUrl(it.url).lowercase() })
        else -> list
    }

    private fun scheduleRender() {
        if (renderScheduled) return
        renderScheduled = true
        handler.postDelayed({
            renderScheduled = false
            if (page != null) render()
        }, 350)
    }

    private fun render() {
        if (page == null) return
        val all = engine.list()
        // 顶栏标题带数量
        titleView?.text = "资源列表（" + all.size + "）"

        // chips
        val tr = tabsRow
        if (tr != null) {
            tr.removeAllViews()
            val cats = listOf("all", "video", "audio", "image", "doc", "archive", "other")
            for (c in cats) {
                val cnt = if (c == "all") all.size else all.count { it.cat == c }
                if (c != "all" && cnt == 0) continue
                val label = (if (c == "all") "全部" else SniffRules.catLabel(c)) + " " + cnt
                tr.addView(chip(label, cat == c) { cat = c; render() })
            }
        }

        // 列表
        val lb = listBox ?: return
        lb.removeAllViews()
        val items = visibleItems()
        if (items.isEmpty()) {
            lb.addView(TextView(act).apply {
                text = "这一类还没有发现资源"
                textSize = 13f
                setTextColor(Color.parseColor("#888888"))
                setPadding(dp(6), dp(30), 0, 0)
            })
        } else {
            val groups: List<Pair<String, List<SniffItem>>> = if (cat == "all") {
                items.groupBy { it.cat }.entries.sortedBy { SniffRules.catOrder(it.key) }.map { it.key to it.value }
            } else {
                listOf(cat to items)
            }
            for (g in groups) {
                val c = g.first
                val label = SniffRules.catLabel(c) + "(" + g.second.size + ")"
                val isCollapsed = collapsed.contains(c)
                val head = LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(6), dp(12), dp(6), dp(6))
                    setOnClickListener {
                        if (isCollapsed) collapsed.remove(c) else collapsed.add(c)
                        render()
                    }
                }
                head.addView(TextView(act).apply {
                    text = (if (isCollapsed) "\u02C2 " else "\u02C3 ") + label
                    textSize = 14f
                    typeface = Typeface.DEFAULT_BOLD
                    setTextColor(Color.parseColor("#1A1A1A"))
                })
                lb.addView(head)
                if (!isCollapsed) {
                    for (item in g.second) {
                        lb.addView(buildRow(item))
                        lb.addView(View(act).apply {
                            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
                            setBackgroundColor(Color.parseColor("#EEEEEE"))
                        })
                    }
                }
            }
        }

        // 底栏文案
        bottomSelect?.text = if (selected.isNotEmpty()) "取消(" + selected.size + ")" else (if (selectMode) "全不选" else "全选")
        bottomDownload?.text = if (selected.isNotEmpty()) "下载(" + selected.size + ")" else "下载全部"
    }

    private fun buildRow(item: SniffItem): View {
        val isSel = selected.contains(item.url)
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(10))
            if (isSel) setBackgroundColor(Color.parseColor("#EAF2FF"))
            setOnClickListener {
                if (selectMode) toggleSelect(item.url) else rowTap(item)
            }
            setOnLongClickListener {
                selectMode = true
                toggleSelect(item.url)
                true
            }
        }
        if (selectMode) {
            row.addView(TextView(act).apply {
                text = if (isSel) "\u2611" else "\u2610"
                textSize = 20f
                setTextColor(Color.parseColor(if (isSel) "#2F6BFF" else "#999999"))
                setPadding(dp(4), 0, dp(6), 0)
            })
        }
        val sizePx = dp(54)
        row.addView(thumbFor(item, sizePx))
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), 0, dp(4), 0)
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(TextView(act).apply {
            text = buildString {
                if (item.kind == "HLS") append("HLS · ")
                append(SniffRules.nameFromUrl(item.url))
            }.take(72)
            textSize = 13f
            setTextColor(Color.parseColor("#1A1A1A"))
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        val sub = buildString {
            append(SniffRules.hostOf(item.url))
            if (item.size >= 0) append(" · ").append(SniffRules.formatSize(item.size))
            else append(" · …")
        }
        col.addView(TextView(act).apply {
            text = sub
            textSize = 11f
            setTextColor(Color.parseColor("#888888"))
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.MIDDLE
        })
        row.addView(col)
        val more = TextView(act).apply {
            text = "\u22EF"
            textSize = 20f
            setTextColor(Color.parseColor("#666666"))
            gravity = Gravity.CENTER
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { showItemMenu(this, item) }
        }
        row.addView(more)
        return row
    }

    private fun toggleSelect(url: String) {
        if (selected.contains(url)) selected.remove(url) else selected.add(url)
        render()
    }

    private fun rowTap(item: SniffItem) {
        if (item.cat == "image") openViewer(item)
        else openExternal(item)
    }

    private fun openExternal(item: SniffItem) {
        runCatching { act.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.url))) }
            .onFailure { onToast("没有可打开的应用") }
    }

    private fun showItemMenu(anchor: View, item: SniffItem) {
        val pop = PopupMenu(act, anchor)
        pop.menu.add("下载").setOnMenuItemClickListener { onDownload(item); true }
        pop.menu.add("打开").setOnMenuItemClickListener {
            if (item.cat == "image") openViewer(item) else openExternal(item)
            true
        }
        pop.menu.add("分享").setOnMenuItemClickListener {
            val s = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, item.url) }
            runCatching { act.startActivity(Intent.createChooser(s, "分享链接")) }
            true
        }
        pop.menu.add("复制链接").setOnMenuItemClickListener { copyText(item.url); true }
        pop.show()
    }

    private fun showSortMenu(anchor: View) {
        val pop = PopupMenu(act, anchor)
        val labels = listOf("发现顺序", "按大小(大→小)", "按域名", "按名称")
        for (i in labels.indices) {
            pop.menu.add(labels[i]).setOnMenuItemClickListener { sort = i; render(); true }
        }
        pop.show()
    }

    private fun thumbFor(item: SniffItem, sizePx: Int): FrameLayout {
        val box = FrameLayout(act)
        val lp = LinearLayout.LayoutParams(sizePx, sizePx)
        box.layoutParams = lp
        box.background = GradientDrawable().apply {
            cornerRadius = dp(6).toFloat()
            setColor(Color.parseColor(catColor(item.cat)))
        }
        box.clipToOutline = true
        val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(iv, FrameLayout.LayoutParams(sizePx, sizePx))
        val fb = TextView(act).apply {
            text = when (item.cat) {
                "video" -> "\u25B6"
                "audio" -> "\u266A"
                "image" -> "\u25A1"
                "doc" -> "文"
                "archive" -> "包"
                else -> "\u00B7"
            }
            textSize = 18f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        box.addView(fb, FrameLayout.LayoutParams(sizePx, sizePx))
        if (item.cat == "image") {
            val hs = runCatching { headersOf(item) }.getOrDefault(emptyMap())
            SniffThumbs.load(item.url, hs, sizePx, iv) { ok ->
                if (ok) fb.visibility = View.GONE else iv.visibility = View.GONE
            }
        }
        return box
    }

    // ─────────────── 图片查看器 ───────────────

    private fun openViewer(item: SniffItem) {
        val imgs = visibleItems().filter { it.cat == "image" }
        val list = if (imgs.any { it.url == item.url }) imgs else listOf(item)
        viewerList = list
        viewerIdx = list.indexOfFirst { it.url == item.url }.coerceAtLeast(0)
        if (viewer == null) {
            val v = FrameLayout(act).apply { setBackgroundColor(Color.BLACK) }
            val img = ZoomableImageView(act).apply {
                setBackgroundColor(Color.BLACK)
                layoutParams = FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
            }
            v.addView(img)
            viewerImg = img
            val top = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(6), dp(26), dp(8), dp(8))
                setBackgroundColor(Color.parseColor("#66000000"))
            }
            top.addView(TextView(act).apply {
                text = "\u2190"
                textSize = 20f
                setTextColor(Color.WHITE)
                setPadding(dp(10), dp(4), dp(8), dp(4))
                setOnClickListener { closeViewer() }
            })
            val nm = TextView(act).apply {
                textSize = 13f
                setTextColor(Color.WHITE)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.MIDDLE
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            viewerName = nm
            top.addView(nm)
            top.addView(pill("下载", "#2F6BFF", Color.WHITE) { viewerList.getOrNull(viewerIdx)?.let { onDownload(it) } })
            top.addView(pill("分享", "#444444", Color.WHITE) {
                viewerList.getOrNull(viewerIdx)?.let { it ->
                    val s = Intent(Intent.ACTION_SEND).apply { type = "text/plain"; putExtra(Intent.EXTRA_TEXT, it.url) }
                    runCatching { act.startActivity(Intent.createChooser(s, "分享链接")) }
                }
            })
            v.addView(top, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.TOP
            })
            val bottom = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), dp(8), dp(12), dp(20))
                setBackgroundColor(Color.parseColor("#66000000"))
            }
            bottom.addView(pill("上一张", "#333333", Color.WHITE) { stepViewer(-1) })
            bottom.addView(View(act).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
            bottom.addView(pill("下一张", "#333333", Color.WHITE) { stepViewer(1) })
            v.addView(bottom, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM
            })
            viewer = v
            root.addView(v, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        }
        bindViewer()
    }

    private fun bindViewer() {
        val it = viewerList.getOrNull(viewerIdx) ?: return
        viewerName?.text = SniffRules.nameFromUrl(it.url) + (if (it.size >= 0) "  " + SniffRules.formatSize(it.size) else "") +
            "  (" + (viewerIdx + 1) + "/" + viewerList.size + ")"
        viewerImg?.reset()
        val hs = runCatching { headersOf(it) }.getOrDefault(emptyMap())
        SniffThumbs.loadFull(it.url, hs, viewerImg) { }
    }

    private fun stepViewer(d: Int) {
        if (viewerList.isEmpty()) return
        viewerIdx = (viewerIdx + d + viewerList.size) % viewerList.size
        bindViewer()
    }

    private fun closeViewer() {
        val v = viewer ?: return
        viewer = null
        viewerImg = null
        viewerName = null
        runCatching { root.removeView(v) }
    }

    // ─────────────── 探测大小 ───────────────

    private fun startProbe() {
        val need = engine.list().filter { it.size < 0 || it.mime.isBlank() }
        if (need.isEmpty()) return
        SniffProbe.probe(need, { headersOf(it) }, 40) { url, mime, size ->
            if (engine.updateMeta(url, mime, size)) {
                handler.post { scheduleRender() }
            }
        }
    }

    // ─────────────── 小工具 ───────────────

    private fun pill(text: String, bg: String, fg: Int, onClick: (TextView) -> Unit): TextView =
        TextView(act).apply {
            this.text = text
            textSize = 13f
            setTextColor(fg)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(bg))
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            setOnClickListener { onClick(this) }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(dp(4), 0, dp(4), 0) }
        }

    private fun chip(text: String, selected: Boolean, onClick: () -> Unit): TextView =
        TextView(act).apply {
            this.text = text
            textSize = 13f
            setTextColor(if (selected) Color.WHITE else Color.parseColor("#333333"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor(if (selected) "#2F6BFF" else "#F0F2F5"))
            }
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onClick() }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, dp(8), 0) }
        }

    private fun copyText(s: String) {
        runCatching {
            val cm = act.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            cm.setPrimaryClip(ClipData.newPlainText("text", s))
            onToast("已复制")
        }
    }

    private fun catColor(c: String): String = when (c) {
        "video" -> "#7C4DFF"
        "audio" -> "#00A36C"
        "image" -> "#E91E63"
        "doc" -> "#FF8F00"
        "archive" -> "#00897B"
        else -> "#607D8B"
    }

    private fun dp(v: Int): Int = (v * act.resources.displayMetrics.density).toInt()
}

/** 嗅探资源缩略图：OkHttp 带请求头取图，LruCache + 3 线程，按目标尺寸降采样 */
private object SniffThumbs {

    private val cache = object : LruCache<String, Bitmap>(8 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }
    private val pool = Executors.newFixedThreadPool(3)
    private val client by lazy { HttpClients.apiClient() }

    private fun fetch(url: String, headers: Map<String, String>, maxBytes: Long): ByteArray? {
        val rb = Request.Builder().url(url)
        for ((k, v) in headers) runCatching { rb.header(k, v) }
        val resp = client.newCall(rb.build()).execute()
        return resp.use { r ->
            if (!r.isSuccessful) return@use null
            val body = r.body ?: return@use null
            if (body.contentLength() > maxBytes) return@use null
            val bytes = body.bytes()
            if (bytes.isEmpty() || bytes.size > maxBytes) null else bytes
        }
    }

    private fun decode(bytes: ByteArray, targetPx: Int): Bitmap? {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        if (opts.outWidth <= 0 || opts.outHeight <= 0) return null
        var sample = 1
        val t = targetPx.coerceAtLeast(48)
        while (opts.outWidth / (sample * 2) >= t && opts.outHeight / (sample * 2) >= t) sample *= 2
        val o = BitmapFactory.Options().apply { inSampleSize = sample }
        return runCatching { BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o) }.getOrNull()
    }

    fun load(url: String, headers: Map<String, String>, reqPx: Int, iv: ImageView, onDone: (Boolean) -> Unit) {
        iv.tag = url
        val hit = cache.get(url)
        if (hit != null) {
            iv.setImageBitmap(hit)
            onDone(true)
            return
        }
        pool.execute {
            val bmp = runCatching { fetch(url, headers, 6L * 1024 * 1024)?.let { decode(it, reqPx) } }.getOrNull()
            if (bmp != null) cache.put(url, bmp)
            iv.post {
                if (iv.tag == url) {
                    if (bmp != null) iv.setImageBitmap(bmp)
                    onDone(bmp != null)
                }
            }
        }
    }

    /** 查看器用的大图：目标 1440px，单独 key 避免与缩略图互相挤掉 */
    fun loadFull(url: String, headers: Map<String, String>, iv: ImageView?, onDone: (Boolean) -> Unit) {
        if (iv == null) return
        val key = "full:" + url
        iv.tag = key
        val hit = cache.get(key)
        if (hit != null) {
            (iv as? ZoomableImageView)?.setZoomBitmap(hit) ?: iv.setImageBitmap(hit)
            onDone(true)
            return
        }
        pool.execute {
            val bmp = runCatching { fetch(url, headers, 24L * 1024 * 1024)?.let { decode(it, 1440) } }.getOrNull()
            if (bmp != null) cache.put(key, bmp)
            iv.post {
                if (iv.tag == key) {
                    if (bmp != null) (iv as? ZoomableImageView)?.setZoomBitmap(bmp) ?: iv.setImageBitmap(bmp)
                    onDone(bmp != null)
                }
            }
        }
    }
}

/** 可缩放图片：双指缩放 1~6 倍，放大后可拖动 */
private class ZoomableImageView(c: Context) : ImageView(c) {

    private val mat = Matrix()
    private var scale = 1f
    private var tx = 0f
    private var ty = 0f
    private var lastX = 0f
    private var lastY = 0f
    private var bmp: Bitmap? = null

    private val det = ScaleGestureDetector(c, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            scale = (scale * d.scaleFactor).coerceIn(1f, 6f)
            applyMat()
            return true
        }
    })

    init {
        scaleType = ScaleType.MATRIX
    }

    fun setZoomBitmap(b: Bitmap) {
        bmp = b
        scale = 1f
        tx = 0f
        ty = 0f
        setImageBitmap(b)
        applyMat()
    }

    fun reset() {
        bmp = null
        scale = 1f
        tx = 0f
        ty = 0f
        setImageBitmap(null)
    }

    override fun onSizeChanged(w: Int, h: Int, ow: Int, oh: Int) {
        super.onSizeChanged(w, h, ow, oh)
        applyMat()
    }

    private fun applyMat() {
        val b = bmp ?: return
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f || b.width <= 0 || b.height <= 0) return
        val base = minOf(w / b.width, h / b.height)
        val s = base * scale
        val maxTx = ((b.width * s - w) / 2f).coerceAtLeast(0f)
        val maxTy = ((b.height * s - h) / 2f).coerceAtLeast(0f)
        tx = tx.coerceIn(-maxTx, maxTx)
        ty = ty.coerceIn(-maxTy, maxTy)
        mat.setScale(s, s)
        mat.postTranslate((w - b.width * s) / 2f + tx, (h - b.height * s) / 2f + ty)
        imageMatrix = mat
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        det.onTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { lastX = event.rawX; lastY = event.rawY }
            MotionEvent.ACTION_MOVE -> {
                if (!det.isInProgress && scale > 1f && event.pointerCount == 1) {
                    tx += event.rawX - lastX
                    ty += event.rawY - lastY
                    applyMat()
                }
                lastX = event.rawX
                lastY = event.rawY
            }
            MotionEvent.ACTION_UP -> {
                if (scale <= 1.01f) { tx = 0f; ty = 0f; applyMat() }
            }
        }
        return true
    }
}
