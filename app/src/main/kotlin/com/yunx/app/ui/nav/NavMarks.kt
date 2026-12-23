/*
 * 学通导航 - 收藏与浏览历史（本地存储）
 *
 * 与网页版的 localStorage 不互通：App 里打开的是原站地址，
 * 网页版的收藏按钮不会出现在这里，所以两端各自记一份。
 */

package com.yunx.app.ui.nav

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/** 自定义链接（站外收藏）：id 以 u_ 开头 */
data class CustomLink(val id: String, val name: String, val url: String, val cat: String)

/** 自定义链接转成导航条目，收藏列表直接复用 NavRow 渲染 */
fun CustomLink.toNavItem(): NavItem = NavItem(
    id = id,
    name = name,
    url = url,
    cat = cat.ifBlank { "自定义" },
    sub = "自定义链接",
    desc = "",
    icon = "",
    tags = emptyList(),
    status = "ok",
    iconLocal = false,
    altName = "",
    altUrl = "",
    dataVer = "",
    weight = 0
)

object NavMarks {

    private const val PREF = "nav_marks"
    private const val KEY_FAV = "fav"
    private const val KEY_HIST = "hist"
    private const val KEY_CUSTOM = "custom"
    private const val HIST_MAX = 60

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREF, Context.MODE_PRIVATE)

    private fun readList(ctx: Context, key: String): List<String> = runCatching {
        val a = JSONArray(prefs(ctx).getString(key, "[]"))
        (0 until a.length()).mapNotNull { i -> a.optString(i).takeIf { it.isNotBlank() } }
    }.getOrDefault(emptyList())

    fun favIds(ctx: Context): List<String> = readList(ctx, KEY_FAV)

    fun isFav(ctx: Context, id: String): Boolean = id.isNotBlank() && favIds(ctx).contains(id)

    /** 切换收藏，返回切换后的状态：true 已收藏 */
    fun toggleFav(ctx: Context, id: String): Boolean {
        if (id.isBlank()) return false
        val cur = favIds(ctx).toMutableList()
        val on = !cur.contains(id)
        if (on) cur.add(0, id) else cur.remove(id)
        prefs(ctx).edit().putString(KEY_FAV, JSONArray(cur).toString()).apply()
        // 取消收藏自定义链接时，连同自定义条目本身一起删掉，避免留下孤儿
        if (!on && isCustomId(id)) saveCustom(ctx, customLinks(ctx).filter { it.id != id })
        return on
    }

    fun isCustomId(id: String): Boolean = id.startsWith("u_")

    /** 本机自定义链接（站外收藏） */
    fun customLinks(ctx: Context): List<CustomLink> = runCatching {
        val a = JSONArray(prefs(ctx).getString(KEY_CUSTOM, "[]"))
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val url = o.optString("url")
            if (url.isBlank()) null else CustomLink(
                id = o.optString("id").ifBlank { "u_" + (url.hashCode().toLong() and 0xffffffffL).toString(16) },
                name = o.optString("name").ifBlank { url },
                url = url,
                cat = o.optString("cat").ifBlank { "自定义" }
            )
        }
    }.getOrDefault(emptyList())

    private fun saveCustom(ctx: Context, list: List<CustomLink>) {
        val a = JSONArray()
        for (c in list) {
            val o = JSONObject()
            o.put("id", c.id)
            o.put("name", c.name)
            o.put("url", c.url)
            o.put("cat", c.cat)
            a.put(o)
        }
        prefs(ctx).edit().putString(KEY_CUSTOM, a.toString()).apply()
    }

    /** 加一条自定义链接并加入收藏；同网址已存在则复用旧条目，返回 id */
    fun addCustom(ctx: Context, name: String, url: String, cat: String = "自定义"): String {
        val u = url.trim()
        if (u.isBlank()) return ""
        val cur = customLinks(ctx).toMutableList()
        val key = NavFavIO.shortUrl(u)
        val exist = cur.firstOrNull { NavFavIO.shortUrl(it.url) == key }
        if (exist != null) {
            addFav(ctx, exist.id)
            return exist.id
        }
        val base = "u_" + (u.hashCode().toLong() and 0xffffffffL).toString(16)
        var id = base
        var n = 1
        while (cur.any { it.id == id }) {
            id = base + "_" + n
            n++
        }
        cur.add(0, CustomLink(id, name.trim().ifBlank { u }, u, cat.trim().ifBlank { "自定义" }))
        saveCustom(ctx, cur)
        addFav(ctx, id)
        return id
    }

    /** 删除自定义链接（同时取消收藏） */
    fun removeCustom(ctx: Context, id: String) {
        saveCustom(ctx, customLinks(ctx).filter { it.id != id })
        val favs = favIds(ctx).filter { it != id }
        prefs(ctx).edit().putString(KEY_FAV, JSONArray(favs).toString()).apply()
    }

    /** 加入收藏（已在收藏里则不动），导入时用 */
    fun addFav(ctx: Context, id: String) {
        if (id.isBlank()) return
        val cur = favIds(ctx).toMutableList()
        if (cur.contains(id)) return
        cur.add(0, id)
        prefs(ctx).edit().putString(KEY_FAV, JSONArray(cur).toString()).apply()
    }

    fun historyIds(ctx: Context): List<String> = readList(ctx, KEY_HIST)

    /** 记一次浏览：同一站点不重复，最近的在最前 */
    fun addHistory(ctx: Context, id: String) {
        if (id.isBlank()) return
        val cur = historyIds(ctx).toMutableList()
        cur.remove(id)
        cur.add(0, id)
        prefs(ctx).edit().putString(KEY_HIST, JSONArray(cur.take(HIST_MAX)).toString()).apply()
    }

    fun clearHistory(ctx: Context) {
        prefs(ctx).edit().remove(KEY_HIST).apply()
    }
}
