/*
 * 学通导航 - 自建站点登录（0.1.80 起；0.1.82 改为「云盘账号式」自动抓取 + 多域）
 *
 * 用户在「账号 → 自建站点登录」添加一个网站：点「去登录」打开全屏浏览器（FullWebScreen）进该站，
 * 用户本人完成登录；关闭浏览器回到登录页时自动读取 cookie（不用手点），并记住这次实际登录的域名；
 * 以后同一个站换了域名也能读到（站点记多个已知域）。
 *
 * 自定义书源发搜索请求时按域名自动匹配站点带上 cookie（见 cookieForUrl）。
 * ★ 不保存账号密码、不拦截登录请求、不做登录表单；只保存用户自己登录后 CookieManager 里的 cookie。
 */

package com.yunx.app.data.book

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

data class CustomSite(
    val id: String,
    val name: String,
    /** 站点主页地址 */
    val homeUrl: String,
    /** 登录页地址（可空，空则用 homeUrl） */
    val loginUrl: String = "",
    /** 已知的域名列表（首页域 + 登录后实际停留过的域，轮换域名都能覆盖） */
    val hosts: List<String> = emptyList(),
    val loggedIn: Boolean = false,
    val savedAt: Long = 0L,
    val cookieLen: Int = 0
) {
    val startUrl: String get() = loginUrl.ifBlank { homeUrl }

    /** 该站点的全部已知域名 */
    fun allHosts(): List<String> = (listOf(SiteAuthStore.hostOf(homeUrl), SiteAuthStore.hostOf(loginUrl)) + hosts)
        .filter { it.isNotBlank() }.distinct()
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

    /**
     * 合并多份 cookie 串（同名 cookie 后出现的值覆盖前面的，保持首次出现的位置）。
     * 纯函数：从不同域名读到多份 cookie 时用。
     */
    fun mergeCookies(parts: List<String>): String {
        val m = LinkedHashMap<String, String>()
        parts.forEach { part ->
            part.split(';').forEach { kv ->
                val s = kv.trim()
                if (s.isEmpty()) return@forEach
                val i = s.indexOf('=')
                if (i <= 0) return@forEach
                m[s.substring(0, i).trim()] = s.substring(i + 1).trim()
            }
        }
        return m.entries.joinToString("; ") { it.key + "=" + it.value }
    }

    /** 按 URL 的域名在该站的已知域里找站点（纯函数） */
    fun matchSite(sites: List<CustomSite>, url: String): CustomSite? {
        val h = hostOf(url).lowercase()
        if (h.isBlank()) return null
        return sites.firstOrNull { s -> s.allHosts().any { it.lowercase() == h } }
    }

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
            val ha = o.optJSONArray("hosts")
            val hosts = if (ha == null) emptyList() else (0 until ha.length()).mapNotNull { ha.optString(it).trim().takeIf { h -> h.isNotBlank() } }
            CustomSite(
                id = id,
                name = o.optString("name").trim().ifBlank { hostOf(home).ifBlank { home } },
                homeUrl = home,
                loginUrl = o.optString("loginUrl").trim(),
                hosts = hosts,
                loggedIn = ck.isNotBlank(),
                savedAt = o.optLong("savedAt", 0L),
                cookieLen = ck.length
            )
        }
    }.getOrDefault(emptyList())

    private fun save(ctx: Context, list: List<CustomSite>) {
        val arr = JSONArray()
        list.forEach {
            val ha = JSONArray()
            it.hosts.forEach { h -> ha.put(h) }
            arr.put(
                JSONObject().put("id", it.id).put("name", it.name).put("homeUrl", it.homeUrl)
                    .put("loginUrl", it.loginUrl).put("hosts", ha).put("savedAt", it.savedAt)
            )
        }
        runCatching { prefs(ctx).edit().putString(KEY_SITES, arr.toString()).apply() }
    }

    /** 添加站点；同域已存在（含已知域）则返回 null */
    fun add(ctx: Context, name: String, homeUrl: String, loginUrl: String = ""): CustomSite? {
        val home = normUrl(homeUrl)
        if (home.isBlank() || hostOf(home).isBlank()) return null
        val list = load(ctx).toMutableList()
        val h = hostOf(home).lowercase()
        if (list.any { s -> s.allHosts().any { it.lowercase() == h } }) return null
        val item = CustomSite(
            id = "site" + System.currentTimeMillis().toString(36),
            name = name.trim().ifBlank { hostOf(home) },
            homeUrl = home,
            loginUrl = normUrl(loginUrl),
            hosts = listOf(hostOf(home))
        )
        list.add(item)
        save(ctx, list)
        return item
    }

    fun remove(ctx: Context, id: String) {
        runCatching { prefs(ctx).edit().remove(KEY_CK + id).apply() }
        save(ctx, load(ctx).filter { it.id != id })
    }

    /** 往站点里补记新域名（登录后实际停留的域）；返回更新后的站点 */
    fun addHosts(ctx: Context, id: String, newHosts: Collection<String>): CustomSite? {
        val list = load(ctx).toMutableList()
        val idx = list.indexOfFirst { it.id == id }
        if (idx < 0) return null
        val cur = list[idx]
        val merged = (cur.hosts + newHosts).map { it.trim().lowercase() }.filter { it.isNotBlank() }.distinct()
        if (merged == cur.hosts) return cur
        val updated = cur.copy(hosts = merged)
        list[idx] = updated
        save(ctx, list)
        return updated
    }

    /** 保存抓到的 cookie 串；空串拒绝，返回是否保存成功 */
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

    /**
     * 自定义书源发请求前解析 cookie：优先用书源指定的站点（siteId），
     * 没指定就按搜索地址的域名在该站点的已知域里自动匹配。
     */
    fun cookieForUrl(ctx: Context, url: String, preferredSiteId: String = ""): String {
        if (preferredSiteId.isNotBlank()) {
            val ck = cookieFor(ctx, preferredSiteId)
            if (ck.isNotBlank()) return ck
        }
        val site = matchSite(load(ctx), url) ?: return ""
        return cookieFor(ctx, site.id)
    }

    /** 首次进入是否已看过「登录教程」弹窗（0.1.83） */
    fun tutSeen(ctx: Context): Boolean = runCatching {
        prefs(ctx).getBoolean("tut_seen", false)
    }.getOrDefault(false)

    fun markTutSeen(ctx: Context) {
        runCatching { prefs(ctx).edit().putBoolean("tut_seen", true).apply() }
    }

    fun clearCookies(ctx: Context, id: String) {
        runCatching { prefs(ctx).edit().remove(KEY_CK + id).apply() }
        save(ctx, load(ctx).map { if (id == it.id) it.copy(savedAt = 0L) else it }.toList())
    }
}
