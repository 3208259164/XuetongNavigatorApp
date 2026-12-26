/*
 * 学通导航 - 聚合热榜数据源（配置驱动，0.1.75 起）
 *
 * 平台列表与解析规则全部来自一份 JSON 配置（id/name/url/参考头/列表路径/标题字段/链接模板/热度字段）：
 *  - 内置一份默认配置（本文件 DEFAULT_JSON），保证离线可用；
 *  - 远端可改：tools/hot-platforms.json（站点 tools 目录），App 每次进热榜页时按 12 小时一次拉取，
 *    拉到且能解析就覆盖本地配置，拉不到继续用上次成功的或内置默认。
 *
 * 配置字段：
 *   id/name           平台标识与显示名
 *   url/referer       榜单接口地址与 Referer（可选）
 *   list              列表在 JSON 里的路径；段后缀 [] 表示展开数组（如 data.cards[].content[].content[]）
 *   title             标题字段（可带点号路径，如 target.title）
 *   url_field         从该字段取链接或 id（可取则按 url_tpl 拼，取不到走 url_fallback）
 *   url_tpl           链接模板：{id} 字段值，{title} URL 编码后的标题
 *   url_fallback      兜底链接模板（同上占位符）
 *   hot_field/hot_type 热度字段；hot_type=num 时数字按 1.2万/3.4亿 展示，text 原样
 *   hot_suffix        热度后缀（播放/讨论）
 *   hot_alt           hot_field 没有数字时改读这个文本字段
 *   skip_if_true      该字段为 true 时跳过（广告位）
 *   max               最多取多少条
 */

package com.yunx.app.data.hot

import android.content.Context
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class HotItem(val title: String, val hot: String, val url: String)

data class HotPlatform(val id: String, val name: String)

/** 单个平台的解析配置 */
data class HotCfg(
    val id: String,
    val name: String,
    val url: String,
    val referer: String = "",
    val list: String,
    val title: String = "title",
    val urlField: String = "",
    val urlTpl: String = "",
    val urlFallback: String = "",
    val hotField: String = "",
    val hotType: String = "num",
    val hotSuffix: String = "",
    val hotAlt: String = "",
    val skipIfTrue: String = "",
    val max: Int = 40
)

object HotApi {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** 远端配置地址（站点 tools 目录，改这里的内容无需重新发版） */
    const val CONFIG_URL = "https://3208259164.github.io/XuetongNavigator/tools/hot-platforms.json"

    private const val PREFS = "nav_hot"
    private const val KEY_CFG = "cfg"
    private const val KEY_CFG_TS = "cfg_ts"
    private const val CFG_TTL = 12 * 3600 * 1000L

    /** 内置默认配置：与站点 tools/hot-platforms.json 同构，联网拉不到远端时用它 */
    private val DEFAULT_JSON = """
    {
      "version": 1,
      "platforms": [
        {"id":"weibo","name":"微博","url":"https://weibo.com/ajax/side/hotSearch","referer":"https://weibo.com/","list":"data.realtime[]","title":"word","hot_field":"num","hot_type":"num","skip_if_true":"is_ad","url_tpl":"https://s.weibo.com/weibo?q=%23{title}%23","max":40},
        {"id":"zhihu","name":"知乎","url":"https://api.zhihu.com/topstory/hot-list?limit=30","list":"data[]","title":"target.title","url_field":"target.id","url_tpl":"https://www.zhihu.com/question/{id}","url_fallback":"https://www.zhihu.com/search?type=content&q={title}","hot_field":"detail_text","hot_type":"text","max":40},
        {"id":"bili","name":"哔哩哔哩","url":"https://api.bilibili.com/x/web-interface/popular?ps=20&pn=1","referer":"https://www.bilibili.com/","list":"data.list[]","title":"title","url_field":"bvid","url_tpl":"https://www.bilibili.com/video/{id}","url_fallback":"https://www.bilibili.com/","hot_field":"stat.view","hot_type":"num","hot_suffix":"播放","max":40},
        {"id":"baidu","name":"百度","url":"https://top.baidu.com/api/board?platform=wise&tab=realtime","list":"data.cards[].content[].content[]","title":"word","url_field":"url","url_fallback":"https://m.baidu.com/s?word={title}","hot_field":"hotScore","hot_type":"num","hot_alt":"hotTag","max":40},
        {"id":"toutiao","name":"今日头条","url":"https://www.toutiao.com/hot-event/hot-board/?origin=toutiao_pc","referer":"https://www.toutiao.com/","list":"data[]","title":"Title","url_field":"Url","url_fallback":"https://www.toutiao.com/search/?keyword={title}","hot_field":"HotValue","hot_type":"num","max":40},
        {"id":"douyin","name":"抖音","url":"https://www.iesdouyin.com/web/api/v2/hotsearch/billboard/word/","list":"word_list[]","title":"word","url_tpl":"https://www.douyin.com/search/{title}","hot_field":"hot_value","hot_type":"num","max":40},
        {"id":"tieba","name":"贴吧","url":"https://tieba.baidu.com/hottopic/browse/topicList","list":"data.bang_topic.topic_list[]","title":"topic_name","url_field":"topic_url","url_fallback":"https://tieba.baidu.com/f/search/res?qw={title}","hot_field":"discuss_num","hot_type":"num","hot_suffix":"讨论","max":40}
      ]
    }
    """.trimIndent()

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

    private fun parseCfg(raw: String): List<HotCfg>? = runCatching {
        val arr = JSONObject(raw).optJSONArray("platforms") ?: return@runCatching null
        val out = ArrayList<HotCfg>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val id = o.optString("id").trim()
            val url = o.optString("url").trim()
            val list = o.optString("list").trim()
            if (id.isBlank() || url.isBlank() || list.isBlank()) continue
            out.add(
                HotCfg(
                    id = id,
                    name = o.optString("name").trim().ifBlank { id },
                    url = url,
                    referer = o.optString("referer").trim(),
                    list = list,
                    title = o.optString("title").trim().ifBlank { "title" },
                    urlField = o.optString("url_field").trim(),
                    urlTpl = o.optString("url_tpl").trim(),
                    urlFallback = o.optString("url_fallback").trim(),
                    hotField = o.optString("hot_field").trim(),
                    hotType = o.optString("hot_type").trim().ifBlank { "num" },
                    hotSuffix = o.optString("hot_suffix").trim(),
                    hotAlt = o.optString("hot_alt").trim(),
                    skipIfTrue = o.optString("skip_if_true").trim(),
                    max = o.optInt("max", 40).coerceIn(1, 100)
                )
            )
        }
        out.takeIf { it.isNotEmpty() }
    }.getOrNull()

    @Volatile private var cachedRaw: String = "\u0000"
    @Volatile private var cachedCfg: List<HotCfg> = emptyList()

    /** 当前生效的平台配置：远端拉到的（已落盘）优先，其次内置默认 */
    fun loadCfgs(ctx: Context): List<HotCfg> {
        val raw = runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CFG, "") ?: ""
        }.getOrDefault("")
        if (raw == cachedRaw) return cachedCfg
        val list = (if (raw.isNotBlank()) parseCfg(raw) else null)
            ?: parseCfg(DEFAULT_JSON)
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
        val list = parseCfg(raw) ?: return@withContext false
        sp.edit().putString(KEY_CFG, raw).putLong(KEY_CFG_TS, System.currentTimeMillis()).apply()
        cachedRaw = raw
        cachedCfg = list
        true
    }

    // ---------------------------------------------------------------- 拉取 --

    suspend fun fetch(ctx: Context, id: String): List<HotItem>? = withContext(Dispatchers.IO) {
        val cfg = loadCfgs(ctx).firstOrNull { it.id == id } ?: return@withContext null
        val raw = get(cfg.url, cfg.referer.ifBlank { null }) ?: return@withContext null
        runCatching { parseList(cfg, raw) }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    /** 数字热度的展示：1.2万 / 3.4亿 */
    fun fmtHot(n: Long): String = when {
        n >= 100_000_000L -> String.format("%.1f亿", n / 100_000_000.0)
        n >= 10_000L -> String.format("%.1f万", n / 10_000.0)
        n > 0 -> n.toString()
        else -> ""
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun htmlDecode(s: String): String =
        s.replace("&amp;", "&").replace("&quot;", "\"").replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">").trim()

    /** 按点号路径取字符串值（数字/布尔也转成文本，取不到返回空串） */
    private fun pick(o: JSONObject, path: String): String {
        if (path.isBlank()) return ""
        var cur: Any? = o
        for (seg in path.split('.')) {
            val c = cur as? JSONObject ?: return ""
            cur = c.opt(seg)
        }
        return when (cur) {
            null, JSONObject.NULL -> ""
            is String -> cur
            is Number, is Boolean -> cur.toString()
            else -> ""
        }
    }

    private fun pickLong(o: JSONObject, path: String): Long {
        val s = pick(o, path)
        if (s.isBlank()) return 0L
        return s.toLongOrNull() ?: s.toDoubleOrNull()?.toLong() ?: 0L
    }

    /** 按路径收集对象数组；段后缀 [] 表示展开数组（可多级，如 data.cards[].content[].content[]） */
    private fun pickList(root: JSONObject, path: String): List<JSONObject> {
        var cur: List<Any> = listOf(root)
        for (seg in path.split('.')) {
            val expand = seg.endsWith("[]")
            val key = seg.removeSuffix("[]")
            val next = ArrayList<Any>()
            for (n in cur) {
                val v = if (n is JSONObject) {
                    if (key.isEmpty()) n else n.opt(key)
                } else null
                if (expand) {
                    val a = v as? JSONArray ?: continue
                    for (i in 0 until a.length()) a.opt(i)?.let { if (it !== JSONObject.NULL) next.add(it) }
                } else if (v != null && v !== JSONObject.NULL) {
                    next.add(v)
                }
            }
            cur = next
        }
        return cur.mapNotNull { it as? JSONObject }
    }

    private fun fillTpl(tpl: String, title: String, idv: String): String =
        tpl.replace("{title}", enc(title)).replace("{id}", idv).replace("{raw}", title)

    private fun buildUrl(cfg: HotCfg, title: String, idv: String): String {
        if (idv.isNotBlank()) {
            return if (cfg.urlTpl.isNotBlank()) fillTpl(cfg.urlTpl, title, idv) else idv
        }
        // 模板依赖 {id} 但没有取到 id（如 bili 没 bvid）：不用模板，走兜底
        if (cfg.urlField.isBlank() && cfg.urlTpl.isNotBlank()) return fillTpl(cfg.urlTpl, title, idv)
        if (cfg.urlFallback.isNotBlank()) return fillTpl(cfg.urlFallback, title, idv)
        return ""
    }

    private fun buildHot(cfg: HotCfg, o: JSONObject): String {
        if (cfg.hotField.isBlank()) return ""
        if (cfg.hotType == "text") return htmlDecode(pick(o, cfg.hotField))
        val n = pickLong(o, cfg.hotField)
        if (n > 0) return fmtHot(n) + cfg.hotSuffix
        if (cfg.hotAlt.isNotBlank()) return htmlDecode(pick(o, cfg.hotAlt))
        return ""
    }

    private fun parseList(cfg: HotCfg, raw: String): List<HotItem> {
        val root = JSONObject(raw)
        val arr = pickList(root, cfg.list)
        val out = ArrayList<HotItem>()
        for (o in arr) {
            if (cfg.skipIfTrue.isNotBlank() && o.optBoolean(cfg.skipIfTrue, false)) continue
            val title = htmlDecode(pick(o, cfg.title))
            if (title.isBlank()) continue
            val idv = htmlDecode(pick(o, cfg.urlField))
            out.add(HotItem(title, buildHot(cfg, o), buildUrl(cfg, title, idv)))
            if (out.size >= cfg.max) break
        }
        return out
    }
}
