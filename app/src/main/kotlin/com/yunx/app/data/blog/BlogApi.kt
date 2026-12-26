/*
 * 学通导航 - 玩机博客：软件资讯站列表聚合
 *
 * 内置两个 RSS 源（果核剥壳、异星软件空间）+ 一个网页列表源（绿软小站，站点 RSS 已停用，改读首页文章链接），
 * 用户还可以自加任意 RSS 地址。本页只展示标题/摘要/日期，点条目用内置浏览器打开原文，不代下任何安装包。
 */

package com.yunx.app.data.blog

import android.content.Context
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class BlogSource(
    val id: String,
    val name: String,
    /** "rss"：按 RSS 解析；"gndown"：按绿软小站首页文章链接解析 */
    val kind: String,
    val url: String,
    val builtin: Boolean = false
)

data class BlogItem(val title: String, val link: String, val date: String, val desc: String)

/**
 * 一次拉取的结果（0.1.75）。
 * fromCache=true 表示列表来自本地缓存（没到刷新时间、服务器回 304，或联网/解析失败时的兜底）；
 * ts 是这份列表的落盘时间（毫秒）。
 */
data class BlogFetch(val items: List<BlogItem>, val fromCache: Boolean, val ts: Long)

object BlogApi {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val PREFS = "nav_blog"
    private const val KEY = "custom"
    private const val KEY_CACHE = "cache_"
    private const val KEY_READ = "read"
    private const val READ_MAX = 800
    /** 本地缓存有效期：10 分钟内再进页面直接用缓存，不联网 */
    private const val CACHE_TTL = 10 * 60 * 1000L

    /** 内置源：均为实测能取到列表的地址 */
    val builtins: List<BlogSource> = listOf(
        BlogSource("ghxi", "果核剥壳", "rss", "https://www.ghxi.com/feed", true),
        BlogSource("yxssp", "异星软件空间", "rss", "https://www.yxssp.com/feed", true),
        BlogSource("gndown", "绿软小站", "gndown", "https://www.gndown.com/", true)
    )

    private val client: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    /** 全部源 = 内置源 + 用户自加的 RSS */
    fun loadSources(ctx: Context): List<BlogSource> {
        val custom = runCatching {
            val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
            if (raw.isBlank()) emptyList() else (0 until JSONArray(raw).length()).mapNotNull { i ->
                val o = JSONArray(raw).optJSONObject(i) ?: return@mapNotNull null
                val url = o.optString("url").trim()
                if (url.isBlank()) return@mapNotNull null
                BlogSource(o.optString("id"), o.optString("name").trim().ifBlank { url }, "rss", url, false)
            }
        }.getOrDefault(emptyList())
        return builtins + custom
    }

    fun addCustom(ctx: Context, name: String, url: String): Boolean {
        val list = loadSources(ctx).filter { !it.builtin }.toMutableList()
        if (list.any { it.url.trimEnd('/') == url.trimEnd('/') }) return false
        val id = "c" + System.currentTimeMillis().toString(36)
        list.add(BlogSource(id, name.trim().ifBlank { url }, "rss", url.trim(), false))
        saveCustom(ctx, list)
        return true
    }

    fun removeCustom(ctx: Context, id: String) {
        val list = loadSources(ctx).filter { !it.builtin && it.id != id }
        saveCustom(ctx, list)
    }

    private fun saveCustom(ctx: Context, list: List<BlogSource>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply() }
    }

    private data class HttpRes(val code: Int, val body: String?, val etag: String, val lm: String)

    /** 带条件请求头的 GET：304 时 body 为 null、code=304；网络失败/非 2xx 返回 null */
    private fun httpGetFull(url: String, etag: String, lastMod: String): HttpRes? {
        return runCatching {
            val b = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/rss+xml, application/xml, text/xml, text/html, */*")
            if (etag.isNotBlank()) b.header("If-None-Match", etag)
            if (lastMod.isNotBlank()) b.header("If-Modified-Since", lastMod)
            client.newCall(b.build()).execute().use { resp ->
                val e = resp.header("ETag").orEmpty()
                val l = resp.header("Last-Modified").orEmpty()
                if (resp.code == 304) return@use HttpRes(304, null, e, l)
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string()?.takeIf { it.isNotBlank() } ?: return@use null
                HttpRes(resp.code, body, e, l)
            }
        }.getOrNull()
    }

    // ---------------------------------------------------------------- 缓存 --

    private fun loadCache(ctx: Context, id: String): JSONObject? = runCatching {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_CACHE + id, "") ?: ""
        if (raw.isBlank()) null else JSONObject(raw)
    }.getOrNull()

    private fun parseItems(arr: JSONArray?): List<BlogItem>? {
        if (arr == null) return null
        val out = ArrayList<BlogItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val link = o.optString("l")
            if (link.isBlank()) continue
            out.add(BlogItem(o.optString("t"), link, o.optString("d"), o.optString("s")))
        }
        return out
    }

    private fun saveCache(ctx: Context, id: String, items: List<BlogItem>, etag: String, lm: String, ts: Long = System.currentTimeMillis()) {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("t", it.title).put("l", it.link).put("d", it.date).put("s", it.desc))
        }
        val o = JSONObject().put("items", arr).put("etag", etag).put("lm", lm).put("ts", ts)
        runCatching {
            ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_CACHE + id, o.toString()).apply()
        }
    }

    /** 本地缓存里的列表（没有返回 null），供进页面先秒显示 */
    fun cachedItems(ctx: Context, id: String): List<BlogItem>? =
        parseItems(loadCache(ctx, id)?.optJSONArray("items"))?.takeIf { it.isNotEmpty() }

    fun cachedTs(ctx: Context, id: String): Long = loadCache(ctx, id)?.optLong("ts", 0L) ?: 0L

    /** 清掉某个源的缓存（点「刷新」时用，强制重新联网） */
    fun clearCache(ctx: Context, id: String) {
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(KEY_CACHE + id).apply() }
    }

    // ---------------------------------------------------------------- 已读 --

    fun loadRead(ctx: Context): Set<String> = runCatching {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_READ, "") ?: ""
        if (raw.isBlank()) return@runCatching emptySet()
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { a.optString(it).takeIf { x -> x.isNotBlank() } }.toSet()
    }.getOrDefault(emptySet())

    /** 标为已读（保留最近 800 条），返回更新后的已读集合 */
    fun markRead(ctx: Context, links: Collection<String>): Set<String> {
        val list = loadRead(ctx).toMutableList()
        var changed = false
        for (l in links) {
            if (l.isBlank()) continue
            list.remove(l)
            list.add(l)
            changed = true
        }
        if (!changed) return list.toSet()
        while (list.size > READ_MAX) list.removeAt(0)
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY_READ, arr.toString()).apply() }
        return list.toSet()
    }

    // ---------------------------------------------------------------- 拉取 --

    /**
     * 拉取某个源：先看本地缓存（未满 10 分钟直接用），否则带 ETag / Last-Modified 发条件请求；
     * 304 说明没更新，直接用缓存并刷新时间戳；联网或解析失败时若有旧缓存就先用旧缓存。
     */
    suspend fun fetch(ctx: Context, source: BlogSource, force: Boolean = false): BlogFetch? = withContext(Dispatchers.IO) {
        val c = loadCache(ctx, source.id)
        val cached = parseItems(c?.optJSONArray("items"))?.takeIf { it.isNotEmpty() }
        val oldTs = c?.optLong("ts", 0L) ?: 0L
        if (!force && cached != null && System.currentTimeMillis() - oldTs < CACHE_TTL) {
            return@withContext BlogFetch(cached, true, oldTs)
        }
        val res = httpGetFull(source.url, c?.optString("etag").orEmpty(), c?.optString("lm").orEmpty())
        if (res == null) {
            return@withContext if (cached != null) BlogFetch(cached, true, oldTs) else null
        }
        if (res.code == 304 && cached != null) {
            val etag = res.etag.ifBlank { c?.optString("etag").orEmpty() }
            val lm = res.lm.ifBlank { c?.optString("lm").orEmpty() }
            saveCache(ctx, source.id, cached, etag, lm)
            return@withContext BlogFetch(cached, true, System.currentTimeMillis())
        }
        val raw = res.body ?: return@withContext if (cached != null) BlogFetch(cached, true, oldTs) else null
        val items = runCatching {
            when (source.kind) {
                "gndown" -> parseGndown(raw)
                else -> parseRss(raw)
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
        if (items == null) {
            return@withContext if (cached != null) BlogFetch(cached, true, oldTs) else null
        }
        saveCache(ctx, source.id, items, res.etag, res.lm)
        BlogFetch(items, false, System.currentTimeMillis())
    }

    // ------------------------------------------------------------------ RSS --

    private fun xmlText(block: String, tag: String): String {
        val c = Regex("<$tag[^>]*>\\s*<!\\[CDATA\\[(.*?)]]>\\s*</$tag>", RegexOption.DOT_MATCHES_ALL)
        c.find(block)?.let { return it.groupValues[1].trim() }
        val p = Regex("<$tag[^>]*>(.*?)</$tag>", RegexOption.DOT_MATCHES_ALL)
        return p.find(block)?.groupValues?.get(1)?.trim().orEmpty()
    }

    private fun stripHtml(s: String): String =
        s.replace(Regex("<[^>]+>"), " ").replace("&#8230;", "…").replace("&#8211;", "–")
            .replace("&#8212;", "—").replace("&amp;", "&").replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ").trim()

    private fun normalizeDate(s: String): String {
        val d = Regex("(\\d{4}-\\d{2}-\\d{2})").find(s)
        if (d != null) return d.groupValues[1]
        // RSS：Fri, 25 Dec 2026 03:51:52 +0000 -> 2026-12-25
        val m = Regex("(\\d{1,2})\\s+([A-Za-z]{3})\\s+(\\d{4})").find(s)
        if (m != null) {
            val mon = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                .indexOf(m.groupValues[2].replaceFirstChar { it.uppercase() }) + 1
            val mm = if (mon in 1..12) String.format("%02d", mon) else "01"
            val dd = String.format("%02d", m.groupValues[1].toIntOrNull() ?: 1)
            return "${m.groupValues[3]}-$mm-$dd"
        }
        return ""
    }

    /** 用 XmlPullParser 解析 RSS 2.0 的 <item> 与 Atom 的 <entry>：比正则稳，换行与属性顺序变化都不影响 */
    fun parseRss(xml: String): List<BlogItem> {
        val out = ArrayList<BlogItem>()
        runCatching {
            val p = android.util.Xml.newPullParser()
            p.setFeature(org.xmlpull.v1.XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            p.setInput(java.io.StringReader(xml))
            var ev = p.eventType
            var inItem = false
            var title = ""
            var link = ""
            var date = ""
            var desc = ""
            while (ev != org.xmlpull.v1.XmlPullParser.END_DOCUMENT) {
                when (ev) {
                    org.xmlpull.v1.XmlPullParser.START_TAG -> {
                        when (p.name.lowercase()) {
                            "item", "entry" -> {
                                inItem = true
                                title = ""
                                link = ""
                                date = ""
                                desc = ""
                            }
                            "title" -> if (inItem) title = p.nextText()
                            "link" -> if (inItem) {
                                val href = p.getAttributeValue(null, "href")
                                if (!href.isNullOrBlank()) {
                                    if (link.isBlank()) link = href
                                } else {
                                    val t = p.nextText()
                                    if (link.isBlank()) link = t
                                }
                            }
                            "pubdate", "published", "updated" -> if (inItem) date = p.nextText()
                            "description", "summary" -> if (inItem) desc = p.nextText()
                        }
                    }
                    org.xmlpull.v1.XmlPullParser.END_TAG -> {
                        val nm = p.name.lowercase()
                        if (inItem && (nm == "item" || nm == "entry")) {
                            inItem = false
                            val t = stripHtml(title)
                            if (t.isNotBlank() && link.isNotBlank()) {
                                out.add(BlogItem(t, link.trim(), normalizeDate(date), stripHtml(desc).take(80)))
                            }
                            if (out.size >= 40) return out
                        }
                    }
                }
                ev = p.next()
            }
        }
        return out
    }

    // -------------------------------------------------------------- 绿软小站 --

    private fun decodeEntities(s: String): String = s
        .replace("&#038;", "&").replace("&amp;", "&").replace("&#8211;", "–").replace("&#8212;", "—")
        .replace("&#8230;", "…").replace("&quot;", "\"").replace("&#039;", "'")

    /** 绿软小站没开 RSS（/feed 返回 410），改从首页文章链接里取 */
    fun parseGndown(html: String): List<BlogItem> {
        val out = ArrayList<BlogItem>()
        val seen = HashSet<String>()
        val re = Regex("<a[^>]+href=\"(https?://www\\.gndown\\.com/(\\d+)\\.html)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        for (m in re.findAll(html)) {
            val link = m.groupValues[1]
            if (!seen.add(link)) continue
            var title = stripHtml(decodeEntities(m.groupValues[3]))
            if (title.length < 6) continue
            val dateMatch = Regex("(20\\d{2}-\\d{2}-\\d{2})\\s*$").find(title)
            val date = dateMatch?.groupValues?.get(1).orEmpty()
            if (dateMatch != null) title = title.removeRange(dateMatch.range).trim()
            out.add(BlogItem(title, link, date, ""))
            if (out.size >= 40) break
        }
        return out
    }
}
