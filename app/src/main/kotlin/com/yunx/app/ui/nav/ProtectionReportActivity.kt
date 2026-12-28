/*
 * 学通导航 - 保护报告（0.1.101）
 *
 * 仿 Edge 的保护报告：累计保护次数 + 四张分类卡（已阻止广告 / 已阻止跟踪器 / 已阻止应用跳转 /
 * 已发出风险 URL 警报）+ 选中分类的站点排行 + 各项开关 + 更新拦截名单 / 清空统计。
 * 数据来自 GuardStats（本机 SharedPreferences）与 GuardLists（域名清单）。
 */
package com.yunx.app.ui.nav

import android.app.Activity
import android.app.AlertDialog
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.yunx.app.data.guard.GuardLists
import com.yunx.app.data.guard.GuardRules
import com.yunx.app.data.guard.GuardSettings
import com.yunx.app.data.guard.GuardStats
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class ProtectionReportActivity : Activity() {

    private var content: LinearLayout? = null
    private var cat = "ad"
    private var listStatus: String = ""
    private var updating = false

    private val handler = Handler(Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GuardStats.ensureLoaded(this)
        GuardLists.ensureLoaded(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.WHITE)
        }
        val top = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(8), dp(6))
        }
        top.addView(TextView(this).apply {
            text = "\u2190"
            textSize = 20f
            setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(dp(12), 0, dp(8), dp(2))
            setOnClickListener { finish() }
        })
        top.addView(TextView(this).apply {
            text = "保护报告"
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1A1A1A"))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        root.addView(top)
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f)
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(24))
        }
        scroll.addView(col, android.widget.FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.addView(scroll)
        content = col
        setContentView(root)
        render()
        // 名单在后台线程加载，加载完刷新一次域名数量与更新时间
        handler.postDelayed({
            if (!isFinishing) {
                if (GuardLists.ready) GuardStats.flush(this)
                render()
            }
        }, 1500)
    }

    override fun onPause() {
        super.onPause()
        GuardStats.flush(this)
    }

    private fun render() {
        val col = content ?: return
        col.removeAllViews()

        // 大数字
        col.addView(TextView(this).apply {
            text = "学通导航 已保护你 " + GuardStats.grandTotal() + " 次"
            textSize = 18f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1A1A1A"))
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(0, dp(10), 0, dp(12))
        })

        // 四张分类卡
        val cards = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        for (c in listOf("ad", "tracker", "jump", "risk")) {
            val selected = c == cat
            val n = GuardStats.total(c)
            val shortLabel = when (c) {
                "ad" -> "已阻止广告"
                "tracker" -> "已阻止跟踪器"
                "jump" -> "已阻止应用跳转"
                else -> "已阻止风险网址"
            }
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(2), dp(10), dp(2), dp(10))
                background = GradientDrawable().apply {
                    cornerRadius = dp(10).toFloat()
                    setColor(Color.parseColor(if (selected) "#EAF2FF" else "#F5F6F8"))
                    setStroke(dp(1), Color.parseColor(if (selected) "#2F6BFF" else "#E0E3E8"))
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
                setOnClickListener {
                    cat = c
                    render()
                }
            }
            card.addView(TextView(this).apply {
                text = if (n > 99999) "99999+" else n.toString()
                textSize = 16f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(Color.parseColor("#1A1A1A"))
            })
            card.addView(TextView(this).apply {
                text = shortLabel
                textSize = 10f
                setTextColor(Color.parseColor("#666666"))
                gravity = Gravity.CENTER
                maxLines = 2
                setPadding(dp(2), dp(2), dp(2), 0)
            })
            cards.addView(card)
        }
        col.addView(cards)

        // 统计说明
        col.addView(TextView(this).apply {
            val label = GuardRules.catLabel(cat)
            val cnt = GuardStats.total(cat)
            val hosts = GuardStats.hostCount(cat)
            text = when (cat) {
                "ad" -> "已阻止 $cnt 个广告，涉及 $hosts 个站点"
                "tracker" -> "已阻止 $cnt 个跟踪器请求，涉及 $hosts 个站点"
                "jump" -> "已阻止 $cnt 次应用跳转，来自 $hosts 个页面"
                else -> "已发出 $cnt 次风险网址警报，涉及 $hosts 个站点"
            } + "（" + label + "）"
            textSize = 12f
            setTextColor(Color.parseColor("#666666"))
            setPadding(0, dp(14), 0, dp(6))
        })

        // 按站点排行
        val ranks = GuardStats.topHosts(cat, 20)
        if (ranks.isEmpty()) {
            col.addView(TextView(this).apply {
                text = "暂无记录"
                textSize = 13f
                setTextColor(Color.parseColor("#888888"))
                setPadding(0, dp(6), 0, dp(6))
            })
        } else {
            val head = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(0, dp(4), 0, dp(4))
            }
            head.addView(TextView(this).apply {
                text = "名称"
                textSize = 12f
                setTextColor(Color.parseColor("#888888"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            head.addView(TextView(this).apply {
                text = "次数"
                textSize = 12f
                setTextColor(Color.parseColor("#888888"))
            })
            col.addView(head)
            for ((host, n) in ranks) {
                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(9), 0, dp(9))
                }
                row.addView(TextView(this).apply {
                    text = host
                    textSize = 13f
                    setTextColor(Color.parseColor("#1A1A1A"))
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.MIDDLE
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                })
                row.addView(TextView(this).apply {
                    text = n.toString()
                    textSize = 13f
                    setTextColor(Color.parseColor("#1A1A1A"))
                })
                col.addView(row)
                col.addView(divider())
            }
        }

        // 设置
        col.addView(TextView(this).apply {
            text = "设置"
            textSize = 14f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.parseColor("#1A1A1A"))
            setPadding(0, dp(18), 0, dp(4))
        })
        val switches = listOf(
            "广告拦截" to GuardSettings.AD,
            "追踪器拦截" to GuardSettings.TRACKER,
            "拦截应用跳转" to GuardSettings.JUMP,
            "风险网址拦截（本地名单）" to GuardSettings.RISK,
            "HTTPS 优先" to GuardSettings.HTTPS,
            "去掉追踪参数（utm_ 等）" to GuardSettings.STRIP
        )
        for ((label, key) in switches) {
            val on = GuardSettings.get(this, key)
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            row.addView(TextView(this).apply {
                text = label
                textSize = 14f
                setTextColor(Color.parseColor("#1A1A1A"))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(TextView(this).apply {
                text = if (on) "开" else "关"
                textSize = 13f
                setTextColor(Color.WHITE)
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(Color.parseColor(if (on) "#2F6BFF" else "#B0B6BE"))
                }
                setPadding(dp(16), dp(4), dp(16), dp(4))
                setOnClickListener {
                    GuardSettings.set(this@ProtectionReportActivity, key, !on)
                    render()
                }
            })
            col.addView(row)
            col.addView(divider())
        }
        col.addView(TextView(this).apply {
            val ts = GuardSettings.listsUpdatedAt(this@ProtectionReportActivity)
            val tsText = if (ts > 0) SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.CHINA).format(Date(ts)) else "内置名单"
            val counts = if (GuardLists.ready) {
                "广告 " + GuardLists.adCount + "、追踪 " + GuardLists.trackerCount + "、风险 " + GuardLists.riskCount + " 个域名"
            } else {
                "名单加载中…"
            }
            text = "拦截名单：$counts（$tsText）" + (if (listStatus.isNotBlank()) "\n$listStatus" else "")
            textSize = 11f
            setTextColor(Color.parseColor("#888888"))
            setPadding(0, dp(10), 0, dp(6))
        })
        val btns = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        btns.addView(TextView(this).apply {
            text = if (updating) "更新中…" else "更新拦截名单"
            textSize = 13f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor(if (updating) "#9DB8F5" else "#2F6BFF"))
            }
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                if (updating) return@setOnClickListener
                updating = true
                listStatus = ""
                render()
                Thread {
                    val msg = kotlinx.coroutines.runBlocking { GuardLists.update(applicationContext) }
                    runOnUiThread {
                        updating = false
                        listStatus = msg
                        Toast.makeText(this@ProtectionReportActivity, msg, Toast.LENGTH_SHORT).show()
                        render()
                    }
                }.start()
            }
        })
        btns.addView(View(this).apply { layoutParams = LinearLayout.LayoutParams(0, 1, 1f) })
        btns.addView(TextView(this).apply {
            text = "清空统计"
            textSize = 13f
            setTextColor(Color.parseColor("#1A1A1A"))
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#F0F2F5"))
            }
            setPadding(dp(12), dp(7), dp(12), dp(7))
            setOnClickListener {
                AlertDialog.Builder(this@ProtectionReportActivity)
                    .setTitle("清空保护统计")
                    .setMessage("只清空计数，不影响各开关与拦截名单。")
                    .setPositiveButton("清空") { _, _ ->
                        GuardStats.clear(this@ProtectionReportActivity)
                        render()
                    }
                    .setNegativeButton("取消", null)
                    .show()
            }
        })
        col.addView(btns)
        col.addView(TextView(this).apply {
            text = "说明：广告与追踪器名单来自 EasyList hosts 与 EasyPrivacy 公开列表，风险网址名单来自 Phishing Army 公开列表，另由系统 WebView 自带的 Google 安全浏览提供实时风险提醒。同站请求不拦截。"
            textSize = 11f
            setTextColor(Color.parseColor("#999999"))
            setPadding(0, dp(12), 0, 0)
        })
    }

    private fun divider(): View = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        setBackgroundColor(Color.parseColor("#EEEEEE"))
    }

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()
}
