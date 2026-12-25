/*
 * 学通导航 - Komi Store 公开接口（GitHub 发布聚合商店的目录/搜索）
 *
 * 后端：https://api.github-store.org/v1（Komi Store 的公开后端，实测可用）
 * 目录里只保留带 Android 安装包的仓库；APK 下载链接再走 GitHub Releases 接口取。
 */

package com.yunx.app.data.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

object KomiStoreApi {

    private const val BASE = "https://api.github-store.org/v1"

    data class StoreApp(
        val fullName: String,
        val name: String,
        val owner: String,
        val desc: String,
        val stars: Int,
        val downloads: Long,
        val tag: String,
        val updated: String,
        val license: String,
        val avatar: String,
        val branch: String
    )

    private fun parse(o: JSONObject): StoreApp {
        val ownerObj = o.optJSONObject("owner")
        val full = o.optString("fullName")
        return StoreApp(
            fullName = full,
            name = o.optString("name").ifBlank { full.substringAfter('/') },
            owner = ownerObj?.optString("login").orEmpty().ifBlank { full.substringBefore('/') },
            desc = o.optString("description"),
            stars = o.optInt("stargazersCount"),
            downloads = o.optLong("downloadCount"),
            tag = o.optString("latestReleaseTag"),
            updated = o.optString("latestReleaseDate").take(10),
            license = o.optString("licenseSpdxId"),
            avatar = ownerObj?.optString("avatarUrl").orEmpty(),
            branch = o.optString("defaultBranch").ifBlank { "main" }
        )
    }

    private fun parseList(arr: JSONArray): List<StoreApp> {
        val out = ArrayList<StoreApp>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (!o.optBoolean("hasInstallersAndroid", false)) continue
            val app = parse(o)
            if (app.fullName.isNotBlank() && app.name.isNotBlank()) out.add(app)
        }
        return out
    }

    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "XuetongNavigator")
                .header("Accept", "application/json")
                .build()
            HttpClients.apiClient().newCall(req).execute().use { r ->
                if (r.isSuccessful) r.body?.string() else null
            }
        }.getOrNull()
    }

    /** 榜单：trending（热门）/ new-releases（新发布）/ most-popular（最多下载） */
    suspend fun category(cat: String): List<StoreApp>? {
        val raw = get("$BASE/categories/$cat/android") ?: return null
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return parseList(arr)
    }

    /** 搜索：关键词命中的仓库（本地索引 + GitHub 兜底） */
    suspend fun search(q: String): List<StoreApp>? {
        val qq = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q)
        val raw = get("$BASE/search?q=$qq") ?: return null
        val arr = runCatching { JSONObject(raw).optJSONArray("items") }.getOrNull() ?: return emptyList()
        return parseList(arr)
    }

    data class SearchPage(val items: List<StoreApp>, val hasMore: Boolean, val page: Int)

    /** 搜索分页：/search/explore 带 page，返回 hasMore 供「加载更多」 */
    suspend fun searchPage(q: String, page: Int): SearchPage? {
        val qq = runCatching { URLEncoder.encode(q, "UTF-8") }.getOrDefault(q)
        val raw = get("$BASE/search/explore?q=$qq&page=$page") ?: return null
        return runCatching {
            val o = JSONObject(raw)
            val arr = o.optJSONArray("items") ?: JSONArray()
            SearchPage(parseList(arr), o.optBoolean("hasMore", false), o.optInt("page", page))
        }.getOrNull()
    }

    /** 分类桶：privacy / media / productivity / networking / dev-tools */
    suspend fun topic(bucket: String): List<StoreApp>? {
        val raw = get("$BASE/topics/$bucket/android") ?: return null
        val arr = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return parseList(arr)
    }
}
