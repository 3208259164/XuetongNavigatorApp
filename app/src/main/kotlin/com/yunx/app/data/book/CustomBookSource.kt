/*
 * 学通导航 - 自定义书源（0.1.80）
 *
 * 公版电子书页的「自定义书源」：用户自己填搜索接口与字段路径，解析复用热榜那套路径语法
 * （listPath 如 data.list[]，字段名支持点号路径）。不预置任何站点，用户自己选择填什么。
 * 解析部分是纯函数（在 BookParsers.parseCustomList / parseHeaders / fillUrl 里），可进 JVM 单测。
 */

package com.yunx.app.data.book

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class CustomBookSource(
    val id: String,
    val name: String,
    /** 搜索地址：{q}=关键词（自动 URL 编码），{page}=页码 */
    val searchUrl: String,
    /** GET 或 POST */
    val method: String = "GET",
    /** POST 时的表单体模板，默认 q={q} */
    val postBody: String = "q={q}",
    /** 关联的自建站点登录 id（用它的 cookie 发请求）；空=不带登录态 */
    val siteId: String = "",
    /** 额外请求头，每行一个「名: 值」 */
    val headers: String = "",
    /** 列表路径（同热榜配置：段后缀 [] 展开数组，可多级） */
    val listPath: String = "data[]",
    val titleField: String = "title",
    val authorField: String = "",
    val snippetField: String = "",
    val linkField: String = "",
    /** 链接模板：{id}=linkField 取到的值，{title}=书名 */
    val linkTpl: String = ""
)

object CustomBookSourceStore {
    private const val PREFS = "nav_book_src"
    private const val KEY = "sources"

    fun load(ctx: Context): List<CustomBookSource> = runCatching {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) emptyList() else fromJson(raw)
    }.getOrDefault(emptyList())

    /** 纯解析（供单测与存储共用） */
    fun fromJson(raw: String): List<CustomBookSource> = runCatching {
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let { toSource(it) } }
    }.getOrDefault(emptyList())

    private fun toSource(o: JSONObject): CustomBookSource? {
        val name = o.optString("name").trim()
        val url = o.optString("searchUrl").trim()
        if (name.isBlank() || url.isBlank()) return null
        return CustomBookSource(
            id = o.optString("id").trim().ifBlank { "s" + (url.hashCode().toLong() and 0xffffffffL).toString(36) },
            name = name,
            searchUrl = url,
            method = o.optString("method").trim().ifBlank { "GET" }.uppercase(),
            postBody = o.optString("postBody").ifBlank { "q={q}" },
            siteId = o.optString("siteId").trim(),
            headers = o.optString("headers"),
            listPath = o.optString("listPath").trim().ifBlank { "data[]" },
            titleField = o.optString("titleField").trim().ifBlank { "title" },
            authorField = o.optString("authorField").trim(),
            snippetField = o.optString("snippetField").trim(),
            linkField = o.optString("linkField").trim(),
            linkTpl = o.optString("linkTpl").trim()
        )
    }

    private fun toJson(list: List<CustomBookSource>): String {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject()
                    .put("id", it.id).put("name", it.name).put("searchUrl", it.searchUrl)
                    .put("method", it.method).put("postBody", it.postBody).put("siteId", it.siteId)
                    .put("headers", it.headers).put("listPath", it.listPath).put("titleField", it.titleField)
                    .put("authorField", it.authorField).put("snippetField", it.snippetField)
                    .put("linkField", it.linkField).put("linkTpl", it.linkTpl)
            )
        }
        return arr.toString()
    }

    private fun save(ctx: Context, list: List<CustomBookSource>) {
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, toJson(list)).apply() }
    }

    /** 添加：搜索地址重复则拒绝；id 为空时生成，返回带 id 的新条目（成功）或 null（重复/非法） */
    fun add(ctx: Context, src: CustomBookSource): CustomBookSource? {
        val name = src.name.trim()
        val url = src.searchUrl.trim()
        if (name.isBlank() || url.isBlank()) return null
        if (!url.startsWith("http://") && !url.startsWith("https://")) return null
        val list = load(ctx).toMutableList()
        if (list.any { it.searchUrl.trim() == url }) return null
        val item = src.copy(
            id = src.id.ifBlank { "s" + System.currentTimeMillis().toString(36) },
            name = name, searchUrl = url,
            method = if (src.method.equals("POST", true)) "POST" else "GET"
        )
        list.add(item)
        save(ctx, list)
        return item
    }

    fun remove(ctx: Context, id: String) {
        save(ctx, load(ctx).filter { it.id != id })
    }

    /** 把请求头文本（每行「名: 值」，也接受分号分隔）解析成 Map；纯函数 */
    fun parseHeaders(raw: String): Map<String, String> {
        if (raw.isBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.split('\n', ';').forEach { line ->
            val i = line.indexOf(':')
            if (i <= 0) return@forEach
            val k = line.substring(0, i).trim()
            val v = line.substring(i + 1).trim()
            if (k.isNotEmpty() && v.isNotEmpty()) out[k] = v
        }
        return out
    }

    /** 占位符替换：{q} 关键词（URL 编码）、{page} 页码 */
    fun fillUrl(tpl: String, q: String, page: Int = 1): String =
        tpl.replace("{q}", URLEncoder.encode(q, "UTF-8")).replace("{page}", page.coerceAtLeast(1).toString())
}
