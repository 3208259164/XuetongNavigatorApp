/*
 * 学通导航 - 影视聚合：MacCMS 接口源存储与解析
 *
 * 接口遵循果果/MacCMS 标准 JSON（?ac=videolist&wd=关键词 搜索；?ac=videolist&ids=编号 详情）。
 * 本 App 不内置任何源，用户自行添加接口地址。
 */

package com.yunx.app.data.video

import android.content.Context
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder

data class VideoSource(val id: String, val name: String, val api: String)

data class Episode(val index: Int, val name: String, val url: String)

data class VideoItem(
    val sourceId: String,
    val sourceName: String,
    val id: String,
    val name: String,
    val pic: String,
    val remarks: String,
    val year: String,
    val typeName: String,
    val episodes: List<Episode>
)

object VideoSourceStore {
    private const val PREFS = "nav_video"
    private const val KEY = "sources"
    private const val UA = "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    fun load(ctx: Context): List<VideoSource> {
        val raw = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val api = o.optString("api").trim()
                if (api.isBlank()) return@mapNotNull null
                val name = o.optString("name").trim().ifBlank { hostOf(api) }
                VideoSource(o.optString("id").ifBlank { api.hashCode().toString() }, name, api)
            }
        }.getOrDefault(emptyList())
    }

    fun save(ctx: Context, list: List<VideoSource>) {
        val arr = JSONArray()
        list.forEach { s ->
            arr.put(JSONObject().put("id", s.id).put("name", s.name).put("api", s.api))
        }
        runCatching { ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, arr.toString()).apply() }
    }

    fun hostOf(api: String): String = runCatching {
        val u = java.net.URI(api.trim())
        u.host ?: api
    }.getOrDefault(api)

    /** 把接口地址与参数拼起来，兼容已经带 ? 的地址 */
    fun buildUrl(api: String, params: String): String {
        val base = api.trim()
        val sep = if (base.contains("?")) "&" else "?"
        return base + sep + params
    }

    private fun httpGet(url: String): String? {
        return runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            HttpClients.apiClient().newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 关键词搜索：返回结果列表；请求失败或解析失败返回 null */
    suspend fun search(source: VideoSource, keyword: String): List<VideoItem>? = withContext(Dispatchers.IO) {
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val raw = httpGet(buildUrl(source.api, "ac=videolist&wd=$enc&pg=1")) ?: return@withContext null
        runCatching {
            val root = JSONObject(raw)
            val list = root.optJSONArray("list") ?: JSONArray()
            (0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                parseItem(source, o)
            }
        }.getOrNull()
    }

    /** 详情：按编号再取一次，用于搜索结果里没有播放地址的情况 */
    suspend fun detail(source: VideoSource, id: String): VideoItem? = withContext(Dispatchers.IO) {
        val enc = URLEncoder.encode(id, "UTF-8")
        val raw = httpGet(buildUrl(source.api, "ac=videolist&ids=$enc&pg=1")) ?: return@withContext null
        runCatching {
            val root = JSONObject(raw)
            val list = root.optJSONArray("list") ?: return@runCatching null
            val o = list.optJSONObject(0) ?: return@runCatching null
            parseItem(source, o)
        }.getOrNull()
    }

    private fun parseItem(source: VideoSource, o: JSONObject): VideoItem {
        val id = o.optString("vod_id").ifBlank { o.optString("id") }
        val playUrl = o.optString("vod_play_url").ifBlank { o.optString("vod_play_url", "") }
        return VideoItem(
            sourceId = source.id,
            sourceName = source.name,
            id = id,
            name = o.optString("vod_name"),
            pic = o.optString("vod_pic"),
            remarks = o.optString("vod_remarks"),
            year = o.optString("vod_year"),
            typeName = o.optString("type_name"),
            episodes = parseEpisodes(playUrl)
        )
    }

    /** 播放串形如 "第1集$https://x/a.m3u8#第2集$https://x/b.m3u8$$$备用线路$https://..."，取第一组 */
    fun parseEpisodes(playUrl: String): List<Episode> {
        if (playUrl.isBlank()) return emptyList()
        val group = playUrl.split("$$$").firstOrNull().orEmpty()
        val out = ArrayList<Episode>()
        group.split("#").forEach { part ->
            val p = part.trim()
            if (p.isEmpty()) return@forEach
            val dollar = p.indexOf('$')
            val name: String
            val url: String
            if (dollar > 0) {
                name = p.substring(0, dollar).trim()
                url = p.substring(dollar + 1).trim()
            } else {
                name = ""
                url = p
            }
            if (url.startsWith("http://") || url.startsWith("https://")) {
                out.add(Episode(out.size, name.ifBlank { "第 ${out.size + 1} 集" }, url))
            }
        }
        return out
    }
}
