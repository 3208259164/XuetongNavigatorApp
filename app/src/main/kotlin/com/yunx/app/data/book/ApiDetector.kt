/*
 * 学通导航 - 从网页请求记录里探测搜索接口（0.1.83，纯函数，可进 JVM 单测）
 *
 * 输入 NetRecorder 记录的一批请求 + 用户刚才输入的搜索关键词，找出「带着关键词、返回带列表的 JSON」那条：
 *  - 方法：GET / POST
 *  - 搜索地址：把 URL 里的关键词替换成 {q}（POST 时 URL 去掉查询串，关键词所在表单字段写成 postBody）
 *  - 列表路径：data.list[] 这种（同热榜路径语法，支持嵌套）
 *  - 标题/作者/链接字段：优先取「值里含关键词」的字符串字段，其次常见字段名
 * 探不到返回 null。这里不针对任何站点，纯按数据特征猜。
 */

package com.yunx.app.data.book

import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class DetectedSearch(
    val method: String,
    val searchUrl: String,
    val postBody: String = "",
    val listPath: String,
    val titleField: String,
    val authorField: String = "",
    val linkField: String = "",
    /** 从关键词所在位置识别出的参数名（给界面展示用） */
    val keywordParam: String = ""
)

object ApiDetector {

    private val AUTHOR_KEYS = listOf("author", "authors", "writer", "author_name", "authorname", "writername", "authorName")
    private val LINK_KEYS = listOf("url", "link", "href", "book_url", "bookUrl", "read_url", "book_link", "id", "book_id", "bookid", "bookId")
    private val TITLE_KEYS = listOf("title", "name", "book_name", "bookname", "bookName", "vod_name", "subject", "caption")

    fun detect(logs: List<NetEntry>, keyword: String): DetectedSearch? {
        val kw = keyword.trim()
        if (logs.isEmpty()) return null
        val ordered = logs.asReversed()
        if (kw.isNotBlank()) {
            ordered.forEach { e -> detectOne(e, kw)?.let { return it } }
        }
        // 关键词没命中时退一步：只看最近一条「返回对象数组」的 JSON 请求
        ordered.forEach { e -> detectOne(e, "")?.let { return it } }
        return null
    }

    private fun detectOne(e: NetEntry, kw: String): DetectedSearch? {
        val resp = e.resp.trim()
        if (resp.isEmpty()) return null
        if (!resp.startsWith("{") && !resp.startsWith("[")) return null
        val root: Any = runCatching { if (resp.startsWith("[")) JSONArray(resp) else JSONObject(resp) }.getOrNull() ?: return null
        val (listPath, arr) = findList(root) ?: return null
        val sample = arr.optJSONObject(0) ?: return null
        val paramName = paramNameIn(e.url, kw).ifBlank { paramNameIn(e.body, kw) }
        val inReq = kw.isNotBlank() && (containsKw(e.url, kw) || containsKw(e.body, kw))
        if (kw.isNotBlank() && !inReq) return null
        val titleField = pickTitleField(sample, kw) ?: return null
        val authorField = firstKeyOf(sample, AUTHOR_KEYS)
        val linkField = firstKeyOf(sample, LINK_KEYS)
        return if (e.method.equals("POST", true)) {
            val body = if (kw.isNotBlank()) replaceKw(e.body, kw) else ""
            DetectedSearch(
                method = "POST",
                searchUrl = stripQuery(e.url),
                postBody = body.ifBlank { "q={q}" },
                listPath = listPath,
                titleField = titleField,
                authorField = authorField,
                linkField = linkField,
                keywordParam = paramName
            )
        } else {
            DetectedSearch(
                method = "GET",
                searchUrl = if (kw.isNotBlank()) replaceKw(e.url, kw) else e.url,
                listPath = listPath,
                titleField = titleField,
                authorField = authorField,
                linkField = linkField,
                keywordParam = paramName
            )
        }
    }

    fun containsKw(s: String, kw: String): Boolean {
        if (s.isBlank() || kw.isBlank()) return false
        val enc = URLEncoder.encode(kw, "UTF-8")
        return s.contains(kw) || s.contains(enc) || s.contains(enc.replace("+", "%20"))
    }

    /** 把文本里的关键词（原文/URL 编码/大写十六进制编码）替换成 {q} */
    fun replaceKw(s: String, kw: String): String {
        if (s.isBlank() || kw.isBlank()) return s
        val enc = URLEncoder.encode(kw, "UTF-8")
        var out = s.replace(enc, "{q}")
        out = out.replace(enc.replace("+", "%20"), "{q}")
        out = out.replace(enc.lowercase(), "{q}")
        out = out.replace(kw, "{q}")
        return out
    }

    /** 在 url 或表单体里找参数名：`name=value` 中 value 含关键词的那个 name */
    fun paramNameIn(source: String, kw: String): String {
        if (source.isBlank() || kw.isBlank()) return ""
        val re = Regex("(?:^|[?&;])([A-Za-z0-9_\\-\\[\\].]+)=")
        for (m in re.findAll(source)) {
            val start = m.range.last + 1
            val valPart = source.substring(start, nextRangeStart(source, start))
            if (containsKw(valPart, kw)) return m.groupValues[1]
        }
        return ""
    }

    private fun nextRangeStart(source: String, from: Int): Int {
        val cand = listOf(source.indexOf('&', from), source.indexOf(';', from)).filter { it >= 0 }
        return cand.minOrNull() ?: source.length
    }

    /** 递归找「对象数组」：返回路径（给 HotConfig.pickList 用）与该数组 */
    fun findList(root: Any): Pair<String, JSONArray>? {
        fun walk(node: Any?, path: String, depth: Int): Pair<String, JSONArray>? {
            if (depth > 6) return null
            when (node) {
                is JSONArray -> {
                    if (node.length() > 0 && node.opt(0) is JSONObject) {
                        return (if (path.isEmpty()) "__root[]" else path) to node
                    }
                    if (node.length() > 0) {
                        walk(node.opt(0), if (path.isEmpty()) "__root[]" else path, depth + 1)?.let { return it }
                    }
                }
                is JSONObject -> {
                    val keys = node.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = node.opt(k)
                        val childPath = if (path.isEmpty()) k else "$path.$k"
                        if (v is JSONArray) {
                            if (v.length() > 0 && v.opt(0) is JSONObject) return "$childPath[]" to v
                            walk(v, "$childPath[]", depth + 1)?.let { return it }
                        } else if (v is JSONObject) {
                            walk(v, childPath, depth + 1)?.let { return it }
                        }
                    }
                }
            }
            return null
        }
        return walk(root, "", 0)
    }

    private fun pickTitleField(sample: JSONObject, kw: String): String? {
        if (kw.isNotBlank()) {
            val keys = sample.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val v = sample.opt(k) as? String ?: continue
                if (v.contains(kw, ignoreCase = true)) return k
            }
        }
        firstKeyOf(sample, TITLE_KEYS).takeIf { it.isNotBlank() }?.let { return it }
        val keys = sample.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = sample.opt(k) as? String ?: continue
            if (v.length >= 2) return k
        }
        return null
    }

    private fun firstKeyOf(sample: JSONObject, keys: List<String>): String {
        keys.forEach { k -> if (sample.has(k) && sample.opt(k) is String) return k }
        keys.forEach { k -> if (sample.has(k)) return k }
        return ""
    }

    private fun stripQuery(url: String): String {
        val i = url.indexOf('?')
        return if (i < 0) url else url.substring(0, i)
    }

    /** 用探测结果拼出临时书源，给界面预览用（同一套解析，保证「预览能出、真搜就能出」） */
    fun toSource(d: DetectedSearch, name: String, siteId: String = ""): CustomBookSource = CustomBookSource(
        id = "",
        name = name,
        searchUrl = d.searchUrl,
        method = d.method,
        postBody = d.postBody.ifBlank { "q={q}" },
        siteId = siteId,
        listPath = d.listPath,
        titleField = d.titleField.ifBlank { "title" },
        authorField = d.authorField,
        linkField = d.linkField
    )
}
