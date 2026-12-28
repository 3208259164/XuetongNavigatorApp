/*
 * 学通导航 - 浏览器防护引擎（0.1.101）
 *
 * 三份域名清单（广告 / 追踪器 / 风险）内置在 assets，按需在后台加载成集合；
 * 用户可在保护报告里手动更新（jsdelivr 镜像与 phishing.army 公开名单）。
 * 统计按分类与站点累计，写本机 SharedPreferences；请求线程读内存集合，微秒级匹配。
 */
package com.yunx.app.data.guard

import android.content.Context
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

object GuardSettings {
    private const val P = "nav_guard"
    const val AD = "ad_on"
    const val TRACKER = "tracker_on"
    const val JUMP = "jump_on"
    const val RISK = "risk_on"
    const val HTTPS = "https_first"
    const val STRIP = "strip_params"

    private fun p(ctx: Context) = ctx.getSharedPreferences(P, Context.MODE_PRIVATE)

    fun get(ctx: Context, key: String, def: Boolean = true): Boolean =
        runCatching { p(ctx).getBoolean(key, def) }.getOrDefault(def)

    fun set(ctx: Context, key: String, v: Boolean) {
        runCatching { p(ctx).edit().putBoolean(key, v).apply() }
    }

    fun listsUpdatedAt(ctx: Context): Long = runCatching { p(ctx).getLong("lists_at", 0L) }.getOrDefault(0L)

    fun setListsUpdatedAt(ctx: Context, ms: Long) {
        runCatching { p(ctx).edit().putLong("lists_at", ms).apply() }
    }
}

object GuardStats {
    private const val P = "nav_guard_stats"
    private val lock = Any()
    private var loaded = false
    private val totals = HashMap<String, Long>()
    private val byHost = HashMap<String, HashMap<String, Long>>()
    private var lastFlush = 0L
    private var dirty = false

    fun ensureLoaded(ctx: Context) {
        if (loaded) return
        synchronized(lock) {
            if (loaded) return
            runCatching {
                val raw = ctx.getSharedPreferences(P, Context.MODE_PRIVATE).getString("d", "") ?: ""
                if (raw.isNotBlank()) {
                    val root = JSONObject(raw)
                    for (k in root.keys()) {
                        val o = root.optJSONObject(k) ?: continue
                        totals[k] = o.optLong("total", 0L)
                        val hs = o.optJSONObject("hosts")
                        if (hs != null) {
                            val m = HashMap<String, Long>()
                            for (hk in hs.keys()) m[hk] = hs.optLong(hk, 0L)
                            byHost[k] = m
                        }
                    }
                }
            }
            loaded = true
        }
    }

    fun add(ctx: Context, cat: String, host: String) {
        ensureLoaded(ctx)
        var needFlush = false
        synchronized(lock) {
            totals[cat] = (totals[cat] ?: 0L) + 1L
            val h = host.ifBlank { "(直接输入)" }
            val m = byHost.getOrPut(cat) { HashMap() }
            m[h] = (m[h] ?: 0L) + 1L
            dirty = true
            val now = System.currentTimeMillis()
            if (now - lastFlush > 1500) {
                lastFlush = now
                needFlush = true
            }
        }
        if (needFlush) flush(ctx)
    }

    fun flush(ctx: Context) {
        val raw: String
        synchronized(lock) {
            if (!dirty) return
            dirty = false
            val root = JSONObject()
            val cats = (totals.keys + byHost.keys).toSet()
            for (cat in cats) {
                val o = JSONObject()
                o.put("total", totals[cat] ?: 0L)
                val hs = JSONObject()
                for ((h, n) in byHost[cat] ?: emptyMap()) hs.put(h, n)
                o.put("hosts", hs)
                root.put(cat, o)
            }
            raw = root.toString()
        }
        runCatching { ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString("d", raw).apply() }
    }

    fun clear(ctx: Context) {
        synchronized(lock) {
            totals.clear()
            byHost.clear()
            dirty = false
        }
        runCatching { ctx.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putString("d", "").apply() }
    }

    fun total(cat: String): Long = synchronized(lock) { totals[cat] ?: 0L }

    fun grandTotal(): Long = synchronized(lock) { totals.values.sum() }

    fun hostCount(cat: String): Int = synchronized(lock) { byHost[cat]?.size ?: 0 }

    fun topHosts(cat: String, limit: Int = 20): List<Pair<String, Long>> =
        synchronized(lock) {
            (byHost[cat] ?: emptyMap()).entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
        }
}

object GuardLists {

    private const val DIR = "guard"
    private const val F_AD = "ads.txt"
    private const val F_TRK = "trackers.txt"
    private const val F_RISK = "risk.txt"

    const val URL_AD = "https://cdn.jsdelivr.net/gh/smed79/easylist-hosts@main/hosts"
    const val URL_TRK = "https://cdn.jsdelivr.net/gh/blackmatrix7/ios_rule_script@master/rule/Shadowrocket/EasyPrivacy/EasyPrivacy_Domain.list"
    const val URL_RISK = "https://phishing.army/download/phishing_army_blocklist_extended.txt"

    private val loadStarted = AtomicBoolean(false)

    @Volatile
    private var ad: Set<String> = emptySet()
    @Volatile
    private var trk: Set<String> = emptySet()
    @Volatile
    private var risk: Set<String> = emptySet()

    @Volatile
    var ready: Boolean = false
        private set
    @Volatile
    var adCount: Int = 0
        private set
    @Volatile
    var trackerCount: Int = 0
        private set
    @Volatile
    var riskCount: Int = 0
        private set

    fun ensureLoaded(ctx: Context) {
        if (ready) return
        if (!loadStarted.compareAndSet(false, true)) return
        Thread {
            runCatching { loadBlocking(ctx) }
        }.start()
    }

    private fun readList(ctx: Context, file: String, asset: String): Set<String> {
        val f = File(File(ctx.filesDir, DIR), file)
        val text = if (f.isFile && f.length() > 0) {
            runCatching { f.readText() }.getOrNull()
        } else {
            runCatching { ctx.assets.open(asset).bufferedReader().use { it.readText() } }.getOrNull()
        }
        return if (text.isNullOrEmpty()) emptySet() else GuardRules.parseDomainLines(text)
    }

    private fun loadBlocking(ctx: Context) {
        ad = readList(ctx, F_AD, "guard_ads.txt")
        trk = readList(ctx, F_TRK, "guard_trackers.txt")
        risk = readList(ctx, F_RISK, "guard_risk.txt")
        adCount = ad.size
        trackerCount = trk.size
        riskCount = risk.size
        ready = true
    }

    /** 联网更新三份清单并落盘；返回给界面显示的说明 */
    suspend fun update(ctx: Context): String = withContext(Dispatchers.IO) {
        val client = HttpClients.apiClient()
        val dir = File(ctx.filesDir, DIR).apply { runCatching { mkdirs() } }
        var ok = 0
        var lastErr = ""
        val jobs = listOf(F_AD to URL_AD, F_TRK to URL_TRK, F_RISK to URL_RISK)
        for ((name, url) in jobs) {
            val text = runCatching {
                val req = Request.Builder().url(url).header("User-Agent", "Mozilla/5.0 (Android)").build()
                client.newCall(req).execute().use { r ->
                    if (r.isSuccessful) r.body?.string() else null
                }
            }.onFailure { lastErr = it.message ?: "" }.getOrNull()
            if (!text.isNullOrBlank() && text.length > 1000) {
                runCatching { File(dir, name).writeText(text) }
                ok++
            }
        }
        if (ok == 0) return@withContext "更新失败：网络不可达" + (if (lastErr.isNotBlank()) "（$lastErr）" else "")
        loadBlocking(ctx)
        GuardSettings.setListsUpdatedAt(ctx, System.currentTimeMillis())
        "已更新 $ok/3 份名单：广告 $adCount 个、追踪 $trackerCount 个、风险 $riskCount 个域名"
    }

    /** 主框架 URL 是否命中风险域名（用于跳转前的本地警示）；不区分设置开关 */
    fun isRiskUrl(url: String, pageHost: String?): Boolean {
        if (!ready) return false
        val host = GuardRules.hostOf(url) ?: return false
        if (pageHost != null && GuardRules.sameSite(host, pageHost)) return false
        return GuardRules.matchSuffix(host, risk) != null
    }

    /**
     * 子资源拦截判定：返回 ad / tracker / risk，放行返回 null。
     * 同站（first-party）一律放行；各类开关在保护报告里可关。
     */
    fun check(ctx: Context, url: String, pageHost: String?): String? {
        ensureLoaded(ctx)
        if (!ready) return null
        val host = GuardRules.hostOf(url) ?: return null
        if (pageHost != null && GuardRules.sameSite(host, pageHost)) return null
        if (GuardSettings.get(ctx, GuardSettings.AD) && GuardRules.matchSuffix(host, ad) != null) return "ad"
        if (GuardSettings.get(ctx, GuardSettings.TRACKER) && GuardRules.matchSuffix(host, trk) != null) return "tracker"
        if (GuardSettings.get(ctx, GuardSettings.RISK) && GuardRules.matchSuffix(host, risk) != null) return "risk"
        return null
    }
}
