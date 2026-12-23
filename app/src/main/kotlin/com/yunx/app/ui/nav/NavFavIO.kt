/*
 * 学通导航 - 收藏导出 / 导入
 *
 * 格式与网页版 XuetongNavigator 的收藏导出/导入完全一致（Snug 式），
 * 这里的文件可以在网站与 App 之间互相导入：
 *   导出：浏览器书签 HTML / JSON / CSV / Markdown / OPML / XBEL / 仅 ID 备份
 *   导入：浏览器书签 HTML / JSON / CSV / XBEL（自动识别）
 */

package com.yunx.app.ui.nav

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

object NavFavIO {

    data class Entry(val title: String, val url: String)

    data class Parsed(
        val kind: String,
        val ids: List<String>,
        val entries: List<Entry>,
        val error: String = ""
    )

    data class MatchResult(val add: List<String>, val dup: Int, val unmatched: List<Entry>)

    data class Fmt(val key: String, val label: String, val desc: String, val ext: String, val mime: String)

    val FORMATS = listOf(
        Fmt("html", "浏览器书签 HTML（.html）", "Netscape 标准格式，Snug 与各浏览器都能直接导入", "html", "text/html"),
        Fmt("json", "JSON（.json）", "分类 + 标题 + 网址，可再导回本站或 Snug", "json", "application/json"),
        Fmt("csv", "CSV（.csv）", "一行一条：title,url,folder，表格软件可开", "csv", "text/csv"),
        Fmt("md", "Markdown（.md）", "分类做标题、条目做列表，笔记与 wiki 可用", "md", "text/markdown"),
        Fmt("opml", "OPML（.opml）", "阅读器与大纲工具", "opml", "text/x-opml"),
        Fmt("xbel", "XBEL（.xbel）", "XML 书签格式", "xbel", "application/xml"),
        Fmt("ids", "仅收藏 ID 备份（.json）", "本站专用，换设备精确还原收藏状态", "json", "application/json")
    )

    fun format(key: String): Fmt? = FORMATS.firstOrNull { it.key == key }

    // ---------------------------------------------------------------- 导出

    private fun iso(): String =
        SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date())

    private fun xmlEsc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
        .replace("\"", "&quot;").replace("'", "&apos;")

    private fun htmlEsc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    private fun group(items: List<NavItem>): List<Pair<String, List<NavItem>>> {
        val map = LinkedHashMap<String, MutableList<NavItem>>()
        for (it in items) {
            val k = it.cat.ifBlank { "其他" }
            map.getOrPut(k) { ArrayList() }.add(it)
        }
        return map.entries.map { e -> e.key to e.value.toList() }
    }

    fun exportText(fmt: String, items: List<NavItem>, ids: List<String>): String? = when (fmt) {
        "html" -> exportHtml(items)
        "json" -> exportJson(items, ids)
        "csv" -> exportCsv(items)
        "md" -> exportMarkdown(items)
        "opml" -> exportOpml(items)
        "xbel" -> exportXbel(items)
        "ids" -> exportIds(ids)
        else -> null
    }

    fun exportHtml(items: List<NavItem>): String {
        val now = System.currentTimeMillis() / 1000
        val sb = StringBuilder()
        sb.append("<!DOCTYPE NETSCAPE-Bookmark-file-1>\n")
        sb.append("<META HTTP-EQUIV=\"Content-Type\" CONTENT=\"text/html; charset=UTF-8\">\n")
        sb.append("<TITLE>学通资源导航 · 我的收藏</TITLE>\n")
        sb.append("<H1>学通资源导航 · 我的收藏</H1>\n")
        sb.append("<DL><p>\n")
        for ((name, list) in group(items)) {
            sb.append("  <DT><H3 ADD_DATE=\"$now\" LAST_MODIFIED=\"$now\">").append(htmlEsc(name)).append("</H3>\n")
            sb.append("  <DL><p>\n")
            for (it in list) {
                sb.append("    <DT><A HREF=\"").append(htmlEsc(it.url)).append("\" ADD_DATE=\"$now\">")
                    .append(htmlEsc(it.name)).append("</A>\n")
            }
            sb.append("  </DL><p>\n")
        }
        sb.append("</DL><p>\n")
        return sb.toString()
    }

    private fun csvCell(v: String): String = "\"" + v.replace("\"", "\"\"") + "\""

    fun exportCsv(items: List<NavItem>): String {
        val sb = StringBuilder()
        sb.append('\uFEFF').append("title,url,folder\n")
        for ((name, list) in group(items)) {
            for (it in list) {
                sb.append(csvCell(it.name)).append(',').append(csvCell(it.url)).append(',')
                    .append(csvCell(name)).append('\n')
            }
        }
        return sb.toString()
    }

    fun exportMarkdown(items: List<NavItem>): String {
        val sb = StringBuilder("# 学通资源导航 · 我的收藏\n")
        for ((name, list) in group(items)) {
            sb.append("\n## ").append(name).append("\n\n")
            for (it in list) {
                val nm = it.name.replace("[", "\\[").replace("]", "\\]")
                sb.append("- [").append(nm).append("](").append(it.url).append(")\n")
            }
        }
        return sb.toString()
    }

    fun exportOpml(items: List<NavItem>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<opml version=\"2.0\">\n")
        sb.append("<head><title>学通资源导航 · 我的收藏</title></head>\n<body>\n")
        for ((name, list) in group(items)) {
            val en = xmlEsc(name)
            sb.append("  <outline text=\"").append(en).append("\" title=\"").append(en).append("\">\n")
            for (it in list) {
                val nn = xmlEsc(it.name)
                sb.append("    <outline type=\"link\" text=\"").append(nn).append("\" title=\"").append(nn)
                    .append("\" url=\"").append(xmlEsc(it.url)).append("\"/>\n")
            }
            sb.append("  </outline>\n")
        }
        sb.append("</body>\n</opml>\n")
        return sb.toString()
    }

    fun exportXbel(items: List<NavItem>): String {
        val sb = StringBuilder()
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<!DOCTYPE xbel>\n<xbel version=\"1.0\">\n")
        sb.append("  <title>学通资源导航 · 我的收藏</title>\n")
        for ((name, list) in group(items)) {
            sb.append("  <folder folded=\"no\">\n    <title>").append(xmlEsc(name)).append("</title>\n")
            for (it in list) {
                sb.append("    <bookmark href=\"").append(xmlEsc(it.url)).append("\"><title>")
                    .append(xmlEsc(it.name)).append("</title></bookmark>\n")
            }
            sb.append("  </folder>\n")
        }
        sb.append("</xbel>\n")
        return sb.toString()
    }

    fun exportJson(items: List<NavItem>, ids: List<String>): String {
        val folders = JSONArray()
        for ((name, list) in group(items)) {
            val fo = JSONObject()
            fo.put("title", name)
            val bs = JSONArray()
            for (it in list) {
                val b = JSONObject()
                b.put("id", it.id)
                b.put("title", it.name)
                b.put("url", it.url)
                b.put("folder", name)
                bs.put(b)
            }
            fo.put("bookmarks", bs)
            folders.put(fo)
        }
        val root = JSONObject()
        root.put("format", "snug-bookmarks")
        root.put("version", 1)
        root.put("app", "xuetong-nav")
        root.put("exported", iso())
        root.put("folders", folders)
        root.put("ids", JSONArray(ids))
        return root.toString(2)
    }

    fun exportIds(ids: List<String>): String {
        val root = JSONObject()
        root.put("v", 1)
        root.put("app", "xuetong-nav")
        root.put("exported", iso())
        root.put("ids", JSONArray(ids))
        return root.toString(2)
    }

    // ------------------------------------------------------------ URL 归一化

    private val URL_RE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://([^/?#]*)([^?#]*)(\\?[^#]*)?(#.*)?$")
    private val SHORT_RE = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://([^/?#]*)([^?#]*).*$")

    private fun cleanHost(auth: String): String {
        var h = auth.substringAfterLast('@').lowercase()
        if (h.startsWith("[")) {
            val i = h.indexOf(']')
            if (i > 0) h = h.substring(0, i + 1)
        } else {
            h = h.substringBefore(':')
        }
        return h.replace(Regex("^www\\."), "")
    }

    /** 与网页版 normUrl 同一口径：host（去 www）+ 去尾斜杠 path + query */
    fun normUrl(u: String): String {
        val s = u.trim()
        val m = URL_RE.find(s) ?: return s.lowercase()
        val host = cleanHost(m.groupValues[1])
        val path = m.groupValues[2].trimEnd('/')
        return host + path + m.groupValues[3]
    }

    /** 与网页版 shortUrl 同一口径：host（去 www）+ 去尾斜杠 path */
    fun shortUrl(u: String): String {
        val s = u.trim()
        val m = SHORT_RE.find(s) ?: return normUrl(s)
        val host = cleanHost(m.groupValues[1])
        val path = m.groupValues[2].trimEnd('/')
        return host + path
    }

    // ---------------------------------------------------------------- 导入

    private fun isHttp(u: String) = u.startsWith("http://", true) || u.startsWith("https://", true)

    private fun decodeEntities(s: String): String = s
        .replace("&nbsp;", " ")
        .replace("&#39;", "'")
        .replace("&apos;", "'")
        .replace("&quot;", "\"")
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&amp;", "&")

    private fun stripTags(s: String): String = Regex("<[^>]*>").replace(s, "")

    private fun parseBookmarkHtml(t: String): List<Entry> {
        val out = ArrayList<Entry>()
        val re = Regex(
            "<a\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*>(.*?)</a>",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        for (m in re.findAll(t)) {
            val u = decodeEntities(m.groupValues[1]).trim()
            if (!isHttp(u)) continue
            val title = decodeEntities(stripTags(m.groupValues[2])).trim().ifBlank { u }
            out.add(Entry(title, u))
        }
        return out
    }

    private fun parseXbel(t: String): List<Entry> {
        val out = ArrayList<Entry>()
        val re = Regex(
            "<bookmark\\b[^>]*?href\\s*=\\s*[\"']([^\"']+)[\"'][^>]*?(?:/>|>(.*?)</bookmark>)",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)
        )
        val titleRe = Regex("<title[^>]*>(.*?)</title>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
        for (m in re.findAll(t)) {
            val href = decodeEntities(m.groupValues[1]).trim()
            if (!isHttp(href)) continue
            val inner = m.groupValues.getOrNull(2).orEmpty()
            val tm = titleRe.find(inner)
            val title = decodeEntities(stripTags(tm?.groupValues?.get(1).orEmpty())).trim().ifBlank { href }
            out.add(Entry(title, href))
        }
        return out
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        var row = ArrayList<String>()
        val cur = StringBuilder()
        var q = false
        var i = 0
        while (i < text.length) {
            val ch = text[i]
            if (q) {
                if (ch == '"') {
                    if (i + 1 < text.length && text[i + 1] == '"') {
                        cur.append('"')
                        i++
                    } else q = false
                } else cur.append(ch)
            } else if (ch == '"') q = true
            else if (ch == ',') {
                row.add(cur.toString())
                cur.setLength(0)
            } else if (ch == '\n' || ch == '\r') {
                if (ch == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                row.add(cur.toString())
                cur.setLength(0)
                if (row.size > 1 || row[0].isNotEmpty()) rows.add(row)
                row = ArrayList()
            } else cur.append(ch)
            i++
        }
        if (cur.isNotEmpty() || row.isNotEmpty()) {
            row.add(cur.toString())
            rows.add(row)
        }
        return rows
    }

    private fun parseCsvEntries(text: String): List<Entry> {
        val rows = parseCsvRows(text)
        if (rows.isEmpty()) return emptyList()
        val h = rows[0].map { it.trim().lowercase() }
        fun find(names: List<String>): Int = h.indexOfFirst { names.contains(it) }
        var iu = find(listOf("url", "href", "link", "网址", "链接"))
        var it2 = find(listOf("title", "name", "标题", "名称"))
        val body: List<List<String>>
        if (iu >= 0) {
            body = rows.drop(1)
        } else {
            iu = -1
            for (c in rows[0].indices) {
                if (isHttp(rows[0][c].trim())) {
                    iu = c
                    break
                }
            }
            if (iu < 0) return emptyList()
            it2 = if (iu > 0) 0 else -1
            body = rows
        }
        val out = ArrayList<Entry>()
        for (r in body) {
            val u = r.getOrNull(iu)?.trim().orEmpty()
            if (!isHttp(u)) continue
            val title = if (it2 >= 0) r.getOrNull(it2)?.trim().orEmpty().ifBlank { u } else u
            out.add(Entry(title, u))
        }
        return out
    }

    private fun parseJsonImport(v: Any?): Parsed {
        if (v is JSONArray) {
            var allStr = v.length() > 0
            for (i in 0 until v.length()) if (v.opt(i) !is String) {
                allStr = false
                break
            }
            if (allStr) {
                val ids = ArrayList<String>()
                for (i in 0 until v.length()) {
                    val s = v.optString(i)
                    if (s.isNotBlank()) ids.add(s)
                }
                return Parsed("收藏 ID 列表", ids, emptyList())
            }
        }
        val entries = ArrayList<Entry>()
        fun walk(o: Any?) {
            when (o) {
                is JSONArray -> for (i in 0 until o.length()) walk(o.opt(i))
                is JSONObject -> {
                    val u = if (o.opt("url") is String) o.optString("url").trim() else ""
                    if (isHttp(u)) {
                        val t = o.optString("title").ifBlank { o.optString("name") }.ifBlank { u }
                        entries.add(Entry(t, u))
                    }
                    val keys = o.keys()
                    while (keys.hasNext()) {
                        val c = o.opt(keys.next())
                        if (c is JSONObject || c is JSONArray) walk(c)
                    }
                }
            }
        }
        walk(v)
        val ids = ArrayList<String>()
        if (v is JSONObject) {
            val a = v.optJSONArray("ids")
            if (a != null) {
                for (i in 0 until a.length()) {
                    val s = a.optString(i)
                    if (s.isNotBlank()) ids.add(s)
                }
            }
        }
        if (entries.isEmpty() && ids.isEmpty()) {
            return Parsed("JSON", emptyList(), emptyList(), "没有找到可导入的书签（需要含 url 的条目或 ids）")
        }
        return Parsed("JSON 书签", if (entries.isEmpty()) ids else emptyList(), entries)
    }

    fun parseImportText(text0: String): Parsed {
        val t = text0.trim().removePrefix("\uFEFF").trim()
        if (t.isEmpty()) return Parsed("", emptyList(), emptyList(), "文件是空的")
        if (t.startsWith("<")) {
            if (Regex("<xbel[\\s>]", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                return Parsed("XBEL", emptyList(), parseXbel(t))
            }
            return Parsed("浏览器书签 HTML", emptyList(), parseBookmarkHtml(t))
        }
        if (t.startsWith("{") || t.startsWith("[")) {
            val v: Any? = try {
                JSONTokener(t).nextValue()
            } catch (e: Exception) {
                return Parsed("", emptyList(), emptyList(), "不是有效的 JSON 文件")
            }
            return parseJsonImport(v)
        }
        return Parsed("CSV", emptyList(), parseCsvEntries(t))
    }

    /** 把导入条目按 URL 匹配到站内条目：可加入 / 已收藏跳过 / 站内未收录 */
    fun matchImport(parsed: Parsed, all: List<NavItem>, favs: Set<String>): MatchResult {
        val exact = HashMap<String, String>()
        val short = HashMap<String, String>()
        for (it in all) {
            if (it.url.isBlank()) continue
            exact[normUrl(it.url)] = it.id
            val k = shortUrl(it.url)
            if (!short.containsKey(k)) short[k] = it.id
        }
        val known = HashSet<String>(all.size * 2)
        for (it in all) known.add(it.id)
        val add = ArrayList<String>()
        val addSet = HashSet<String>()
        val seen = HashSet<String>()
        var dup = 0
        val unmatched = ArrayList<Entry>()
        fun pushAdd(id: String) {
            if (addSet.add(id)) add.add(id)
        }
        for (id in parsed.ids) {
            if (id.isBlank() || !seen.add("i:$id")) continue
            if (!known.contains(id)) {
                unmatched.add(Entry(id, ""))
                continue
            }
            if (favs.contains(id)) {
                dup++
                continue
            }
            pushAdd(id)
        }
        for (en in parsed.entries) {
            val key = shortUrl(en.url)
            if (key.isEmpty() || !seen.add("u:$key")) continue
            val id = exact[normUrl(en.url)] ?: short[key]
            if (id == null) {
                unmatched.add(en)
                continue
            }
            if (favs.contains(id)) {
                dup++
                continue
            }
            pushAdd(id)
        }
        return MatchResult(add, dup, unmatched)
    }
}
