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
}
