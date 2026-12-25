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

object BlogApi {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
    private const val PREFS = "nav_blog"
    private const val KEY = "custom"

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

    private fun httpGet(url: String): String? {
        return runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/rss+xml, application/xml, text/xml, text/html, */*")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string()
                // 有些源限制字数或返回非 UTF-8，交给解码器兜底
                body?.takeIf { it.isNotBlank() }
            }
        }.getOrNull()
    }

    suspend fun fetch(source: BlogSource): List<BlogItem>? = withContext(Dispatchers.IO) {
        val raw = httpGet(source.url) ?: return@withContext null
        runCatching {
            when (source.kind) {
                "gndown" -> parseGndown(raw)
                else -> parseRss(raw)
            }
        }.getOrNull()?.takeIf { it.isNotEmpty() }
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
