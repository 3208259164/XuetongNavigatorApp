/*
 * 学通导航 - 公版电子书接口的纯解析函数（0.1.79，可进 JVM 单测）
 */

package com.yunx.app.data.book

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

object BookParsers {

    private val LANG: Map<String, String> = mapOf(
        "en" to "英", "zh" to "中", "fr" to "法", "de" to "德", "es" to "西", "it" to "意",
        "pt" to "葡", "ru" to "俄", "ja" to "日", "la" to "拉丁", "el" to "希腊", "nl" to "荷",
        "ar" to "阿", "ko" to "韩"
    )

    fun stripHtml(s: String): String = s.replace(Regex("<[^>]+>"), " ")
        .replace("&quot;", "\"").replace("&#039;", "'").replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&nbsp;", " ").replace(Regex("\\s+"), " ").trim()

    fun langName(code: String): String = LANG[code.lowercase()] ?: code

    fun safeFileName(title: String): String = title.replace(Regex("[\\\\/:*?\"<>|\\r\\n]"), " ")
        .replace(Regex("\\s+"), " ").trim().take(60).ifBlank { "book" }

    /** 古腾堡（Gutendex）：取 results[]，挑纯文本直链（优先 utf-8），没有文本就退到网页版 */
    fun parseGutendex(raw: String): List<BookHit>? = runCatching {
        val arr = JSONObject(raw).optJSONArray("results") ?: return@runCatching null
        val out = ArrayList<BookHit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            if (title.isBlank()) continue
            val id = o.optString("id").trim()
            val authors = o.optJSONArray("authors") ?: JSONArray()
            val author = (0 until authors.length())
                .mapNotNull { authors.optJSONObject(it)?.optString("name")?.trim()?.takeIf { s -> s.isNotBlank() } }
                .joinToString("、")
            val langs = o.optJSONArray("languages") ?: JSONArray()
            val lang = (0 until langs.length()).map { langName(langs.optString(it)) }.filter { it.isNotBlank() }.joinToString("/")
            val formats = o.optJSONObject("formats") ?: JSONObject()
            var plain = formats.optString("text/plain; charset=utf-8").trim()
            if (plain.isBlank()) {
                val keys = formats.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k.startsWith("text/plain")) {
                        val v = formats.optString(k).trim()
                        if (v.isNotBlank()) {
                            plain = v
                            break
                        }
                    }
                }
            }
            val html = formats.optString("text/html").trim()
            val page = "https://www.gutenberg.org/ebooks/$id"
            val meta = listOf(if (author.isBlank()) "佚名" else author, lang).filter { it.isNotBlank() }.joinToString(" · ")
            out.add(
                BookHit(
                    source = BookApi.SRC_GUTENBERG,
                    sourceName = "古腾堡",
                    title = title,
                    meta = meta,
                    snippet = "",
                    readUrl = plain,
                    openUrl = if (html.isNotBlank()) html else if (id.isNotBlank()) page else "",
                    fileName = safeFileName(title) + ".txt"
                )
            )
        }
        out
    }.getOrNull()

    /** 中文维基文库条目标题转网页地址：空格按 MediaWiki 习惯换成下划线再编码 */
    fun wikiPageUrl(title: String): String =
        "https://zh.wikisource.org/wiki/" + URLEncoder.encode(title.trim().replace(' ', '_'), "UTF-8")

    /** 维基文库搜索接口：取 query.search[]，摘要去掉 <span class="searchmatch"> 等高亮标签 */
    fun parseWikisource(raw: String): List<BookHit>? = runCatching {
        val query = JSONObject(raw).optJSONObject("query") ?: return@runCatching null
        val arr = query.optJSONArray("search") ?: return@runCatching null
        val out = ArrayList<BookHit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            if (title.isBlank()) continue
            out.add(
                BookHit(
                    source = BookApi.SRC_WIKISOURCE,
                    sourceName = "维基文库",
                    title = title,
                    meta = "中文维基文库",
                    snippet = stripHtml(o.optString("snippet")).take(120),
                    readUrl = "",
                    openUrl = wikiPageUrl(title),
                    fileName = ""
                )
            )
        }
        out
    }.getOrNull()

    // ---------------------------------------------------------------- 书格 --

    /** 书格（shuge.org）古籍影像站：WordPress 搜索页 ?s=关键词，按 <article> 切块取标题/链接/摘要 */
    fun parseShuge(html: String): List<BookHit> {
        val out = ArrayList<BookHit>()
        val titleRe = Regex("portfolio-grid-title[^>]*>\\s*<a href='([^']+)'[^>]*>([\\s\\S]*?)</a>")
        val excerptRe = Regex("grid-entry-excerpt[^>]*>([\\s\\S]*?)</div>")
        for (chunk in html.split("<article").drop(1)) {
            val m = titleRe.find(chunk) ?: continue
            val link = m.groupValues[1].trim()
            val title = stripHtml(m.groupValues[2])
            if (title.isBlank() || link.isBlank()) continue
            val snip = excerptRe.find(chunk)?.groupValues?.get(1)?.let { stripHtml(it) }.orEmpty()
            out.add(
                BookHit(
                    source = BookApi.SRC_SHUGE,
                    sourceName = "书格",
                    title = title,
                    meta = "书格 · 古籍影像",
                    snippet = snip.take(120),
                    readUrl = "",
                    openUrl = link,
                    fileName = ""
                )
            )
            if (out.size >= 30) break
        }
        return out
    }

    // -------------------------------------------------------- 中文马克思主义文库 --

    /** 搜索词展开：搜「马列」等价于搜马克思/列宁/斯大林/毛泽东，「马恩」= 马克思/恩格斯 */
    private val MARX_ALIAS: Map<String, List<String>> = mapOf(
        "马列" to listOf("马克思", "列宁", "斯大林", "毛泽东"),
        "马恩" to listOf("马克思", "恩格斯"),
        "马恩列" to listOf("马克思", "恩格斯", "列宁"),
        "马恩列斯" to listOf("马克思", "恩格斯", "列宁", "斯大林")
    )

    fun expandMarxQuery(q: String): List<String> {
        val k = q.trim()
        if (k.isEmpty()) return emptyList()
        return MARX_ALIAS[k] ?: listOf(k)
    }

    /**
     * 中文马克思主义文库镜像（marxists.org.cn.incn.me）：没有全文检索接口，
     * 这里在文库首页的全部链接里按标题包含关键词筛选（含别名展开），点开是镜像站的栏目/篇目页。
     */
    fun parseMarxists(html: String, query: String): List<BookHit> {
        val keys = expandMarxQuery(query)
        if (keys.isEmpty()) return emptyList()
        val out = ArrayList<BookHit>()
        val seen = HashSet<String>()
        val base = "https://marxists.org.cn.incn.me/chinese/"
        val tagRe = Regex("(?is)<a[^>]+href=[\"']([^\"']+)[\"'][^>]*>([\\s\\S]*?)</a>")
        for (m in tagRe.findAll(html)) {
            val href = m.groupValues[1].trim()
            val text = stripHtml(m.groupValues[2])
            if (text.isBlank() || text.length < 2) continue
            if (href.startsWith("#") || href.startsWith("javascript", true) || href.startsWith("mailto", true)) continue
            if (keys.none { text.contains(it) }) continue
            val abs = when {
                href.startsWith("http") -> href
                href.startsWith("/") -> "https://marxists.org.cn.incn.me$href"
                else -> base + href
            }
            if (!seen.add(abs)) continue
            out.add(
                BookHit(
                    source = BookApi.SRC_MARXISTS,
                    sourceName = "马列文库",
                    title = text,
                    meta = "中文马克思主义文库（镜像）",
                    snippet = "",
                    readUrl = "",
                    openUrl = abs,
                    fileName = ""
                )
            )
            if (out.size >= 30) break
        }
        return out
    }
}
