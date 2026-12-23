/*
 * 学通导航 - 收藏与浏览历史（本地存储）
 *
 * 与网页版的 localStorage 不互通：App 里打开的是原站地址，
 * 网页版的收藏按钮不会出现在这里，所以两端各自记一份。
 */

package com.yunx.app.ui.nav

import android.content.Context
import org.json.JSONArray

object NavMarks {

    private const val PREF = "nav_marks"
    private const val KEY_FAV = "fav"
    private const val KEY_HIST = "hist"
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
        return on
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
