/*
 * 学通导航 - 自建站点登录（0.1.80）
 *
 * 用户在「账号 → 自建站点登录」里自己添加一个网站（例如某个图书馆的读者入口）：
 * 点「去登录」用内置浏览器打开该站官方登录页，用户自己在页面里完成登录；
 * 回来点「读取登录态」，App 用系统 CookieManager 读出该域名的 cookie 存到本机私有 prefs，
 * 之后自定义书源的请求带上它，内置浏览器打开时也自然是登录态。
 *
 * ★ 不保存账号密码、不拦截登录请求、不做登录表单；只保存用户主动点「读取登录态」时拿到的 cookie 串。
 */

package com.yunx.app.data.book

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class CustomSite(
    val id: String,
    val name: String,
    /** 站点主页 / 登录页地址（读 cookie 用主页的域名） */
    val homeUrl: String,
    /** 登录页地址（可空，空则用 homeUrl） */
    val loginUrl: String = "",
    val loggedIn: Boolean = false,
    val savedAt: Long = 0L,
    val cookieLen: Int = 0
) {
    val startUrl: String get() = loginUrl.ifBlank { homeUrl }
}

object SiteAuthStore {
    private const val PREFS = "nav_sites"
    private const val KEY_SITES = "sites"
    private const val KEY_CK = "ck_"

    /** 补全协议：没写 http(s) 的按 https 处理 */
    fun normUrl(url: String): String {
        val u = url.trim()
        if (u.isBlank()) return ""
        return if (u.startsWith("http://") || u.startsWith("https://")) u else "https://" + u
    }

    /** 取域名（纯函数，供单测）；解析不了返回空串 */
    fun hostOf(url: String): String = runCatching {
        val u = URI(normUrl(url))
        u.host.orEmpty()
    }.getOrDefault("")

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): List<CustomSite> = runCatching {
        val raw = prefs(ctx).getString(KEY_SITES, "") ?: ""
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val home = o.optString("homeUrl").trim()
            if (id.isBlank() || home.isBlank()) return@mapNotNull null
            val ck = prefs(ctx).getString(KEY_CK + id, "") ?: ""
            CustomSite(
                id = id,
                name = o.optString("name").trim().ifBlank { hostOf(home).ifBlank { home } },
                homeUrl = home,
                loginUrl = o.optString("loginUrl").trim(),
                loggedIn = ck.isNotBlank(),
                savedAt = o.optLong("savedAt", 0L),
                cookieLen = ck.length
            )
        }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, list: List<CustomSite>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("homeUrl", it.homeUrl)
                    .put("loginUrl", it.loginUrl).put("savedAt", it.savedAt)
            )
        }
        runCatching { prefs(ctx).edit().putString(KEY_SITES, arr.toString()).apply() }
    }

    /** 添加站点；同域已存在则返回 null */
    fun add(ctx: Context, name: String, homeUrl: String, loginUrl: String = ""): CustomSite? {
        val home = normUrl(homeUrl)
        if (home.isBlank() || hostOf(home).isBlank()) return null
        val list = load(ctx).toMutableList()
        if (list.any { hostOf(it.homeUrl) == hostOf(home) }) return null
        val item = CustomSite(
            id = "site" + System.currentTimeMillis().toString(36),
            name = name.trim().ifBlank { hostOf(home) },
            homeUrl = home,
            loginUrl = normUrl(loginUrl)
        )
        list.add(item)
        save(ctx, list)
        return item
    }

    fun remove(ctx: Context, id: String) {
        runCatching { prefs(ctx).edit().remove(KEY_CK + id).apply() }
        save(ctx, load(ctx).filter { it.id != id })
    }

    /** 保存「读取登录态」拿到的 cookie 串；空串拒绝，返回是否保存成功 */
    fun saveCookies(ctx: Context, id: String, cookie: String): Boolean {
        val ck = cookie.trim()
        if (id.isBlank() || ck.isBlank()) return false
        val list = load(ctx).map { if (it.id == id) it.copy(savedAt = System.currentTimeMillis()) else it }.toList()
        save(ctx, list)
        return runCatching {
            prefs(ctx).edit().putString(KEY_CK + id, ck).apply()
            true
        }.getOrDefault(false)
    }

    /** 取该站点的 cookie 串（未登录返回空串） */
    fun cookieFor(ctx: Context, id: String): String {
        if (id.isBlank()) return ""
        return runCatching { prefs(ctx).getString(KEY_CK + id, "") ?: "" }.getOrDefault("")
    }

    fun clearCookies(ctx: Context, id: String) {
        runCatching { prefs(ctx).edit().remove(KEY_CK + id).apply() }
        save(ctx, load(ctx).map { if (id == it.id) it.copy(savedAt = 0L) else it }.toList())
    }
}
