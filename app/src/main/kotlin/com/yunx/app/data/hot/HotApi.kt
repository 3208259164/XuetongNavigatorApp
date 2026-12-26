/*
 * 学通导航 - 聚合热榜数据源（配置驱动）
 *
 * 平台列表与解析规则来自一份 JSON 配置（解析实现见 HotConfig）：
 *  - 内置一份默认配置（HotConfig.DEFAULT_JSON），保证离线可用；
 *  - 远端可改：tools/hot-platforms.json（站点 tools 目录），按 12 小时一次拉取，
 *    拉到且能解析就覆盖本地配置，拉不到继续用上次成功的或内置默认。
 * 本文件只负责网络请求与配置落盘（SharedPreferences）。
 */

package com.yunx.app.data.hot

import android.content.Context
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

data class HotItem(val title: String, val hot: String, val url: String)

data class HotPlatform(val id: String, val name: String)

object HotApi {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** 远端配置地址（站点 tools 目录，改这里的内容无需重新发版） */
    const val CONFIG_URL = "https://3208259164.github.io/XuetongNavigator/tools/hot-platforms.json"

    private const val PREFS = "nav_hot"
    private const val KEY_CFG = "cfg"
    private const val KEY_CFG_TS = "cfg_ts"
    private const val CFG_TTL = 12 * 3600 * 1000L

    private val client: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun get(url: String, referer: String? = null): String? {
        return runCatching {
            val b = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
            if (referer != null) b.header("Referer", referer)
            client.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    // ---------------------------------------------------------------- 配置 --

    @Volatile private var cachedRaw: String = "\u0000"
    @Volatile private var cachedCfg: List<HotCfg> = emptyList()

    /** 当前生效的平台配置：远端拉到的（已落盘）优先，其次内置默认 */
    fun loadCfgs(ctx: Context): List<HotCfg> {
        val raw = runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CFG, "") ?: ""
        }.getOrDefault("")
        if (raw == cachedRaw) return cachedCfg
        val list = (if (raw.isNotBlank()) HotConfig.parseCfg(raw) else null)
            ?: HotConfig.parseCfg(HotConfig.DEFAULT_JSON)
            ?: emptyList()
        cachedRaw = raw
        cachedCfg = list
        return list
    }

    fun loadPlatforms(ctx: Context): List<HotPlatform> = loadCfgs(ctx).map { HotPlatform(it.id, it.name) }

    /** 远端配置刷新（12 小时一次；force 强制）。返回 true 表示配置有更新 */
    suspend fun refreshConfig(ctx: Context, force: Boolean = false): Boolean = withContext(Dispatchers.IO) {
        val sp = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val last = sp.getLong(KEY_CFG_TS, 0L)
        if (!force && last > 0 && System.currentTimeMillis() - last < CFG_TTL) return@withContext false
        val raw = get(CONFIG_URL) ?: return@withContext false
        val list = HotConfig.parseCfg(raw) ?: return@withContext false
        sp.edit().putString(KEY_CFG, raw).putLong(KEY_CFG_TS, System.currentTimeMillis()).apply()
        cachedRaw = raw
        cachedCfg = list
        true
    }

    // ---------------------------------------------------------------- 拉取 --

    suspend fun fetch(ctx: Context, id: String): List<HotItem>? = withContext(Dispatchers.IO) {
        val cfg = loadCfgs(ctx).firstOrNull { it.id == id } ?: return@withContext null
        val raw = get(cfg.url, cfg.referer.ifBlank { null }) ?: return@withContext null
        runCatching { HotConfig.parseList(cfg, raw) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** 数字热度的展示：1.2万 / 3.4亿（实现见 HotConfig） */
    fun fmtHot(n: Long): String = HotConfig.fmtHot(n)
}
