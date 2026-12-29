/*
 * 学通导航 - 视频清单条目的播放地址解析（0.1.108）
 *
 * 清单里存的通常是「播放页 / 嵌入页」地址，不是能直接喂给播放器的直链（直链是页面 JS 运行时才解析出来的，
 * 还带时效 token）。这里按成熟的分层做法实现第一级：
 *   1. 直链（.mp4/.m3u8 等）→ 直接返回；
 *   2. 常见 embed 播放页（页面里有 NONCE / VIDEO_ID / SOURCES，如 Plyr+hls.js 的 /player/embed/<id>/）：
 *        GET 播放页 → 取 NONCE、VIDEO_ID、第一个源 source_id →
 *        POST {origin}/player/resolve/<video_id>/ （body {"n":NONCE,"source_id":id}，带同站 Cookie 与 Referer）→
 *        JSON 里的 r（/player/r/<token>/）→ GET 且不自动跟随 → 302 Location 拿 CDN 直链；
 *   3. 兜底：页面里直接写着的 m3u8/mp4 或 <video src>。
 * 返回 null 表示解析不出来，调用方降级到内置 WebView 打开播放页（页面自带播放器 + 嗅探）。
 * 解析结果不落库（token 一次性/有时效），每次点播放现解析。
 */
package com.yunx.app.data.video

import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URI

/** 解析出来的可播媒体 */
data class ResolvedMedia(
    val url: String,
    val headers: Map<String, String>,
    val isHls: Boolean
)

object VideoLinkResolver {

    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private class MemCookieJar : CookieJar {
        private val store = HashMap<String, MutableList<Cookie>>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
            val list = store.getOrPut(url.host) { ArrayList() }
            for (c in cookies) {
                list.removeAll { it.name == c.name && it.path == c.path }
                list.add(c)
            }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            val list = store[url.host] ?: return emptyList()
            val now = System.currentTimeMillis()
            return list.filter { it.expiresAt > now }
        }
    }

    /** 解析一条清单地址：直链直接返回；播放页按站点解析器 + 页面兜底；失败返回 null */
    suspend fun resolve(url: String): ResolvedMedia? = withContext(Dispatchers.IO) {
        val u = url.trim()
        if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return@withContext null
        if (VideoLinkParser.isDirectMediaUrl(u)) {
            val isHls = u.lowercase().substringBefore('?').endsWith(".m3u8")
            return@withContext ResolvedMedia(u, mapOf("User-Agent" to UA), isHls)
        }
        runCatching { resolvePage(u) }.getOrNull()
    }

    private fun resolvePage(pageUrl: String): ResolvedMedia? {
        val jar = MemCookieJar()
        val client = HttpClients.apiClient().newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(jar)
            .build()
        val pageResp = client.newCall(
            Request.Builder().url(pageUrl)
                .header("User-Agent", UA)
                .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "zh-CN,zh;q=0.9,en;q=0.8")
                .build()
        ).execute()
        val html = pageResp.use { it.body?.string() }.orEmpty()
        val finalPage = pageResp.request.url.toString()
        val origin = runCatching {
            val uri = URI(finalPage)
            uri.scheme + "://" + uri.rawAuthority
        }.getOrNull()
        val headers = mapOf("User-Agent" to UA, "Referer" to finalPage)

        // 站点解析器：embed 页的 resolve 接口（0.1.111：多个播放服务器逐个试，前一个 embed 类拿不到直链就换下一个）
        val infos = VideoLinkParser.embedResolveInfos(html, finalPage).take(4)
        if (infos.isNotEmpty() && origin != null) {
            for (info in infos) {
                val media = runCatching { resolveEmbed(client, jar, origin, finalPage, info, headers) }.getOrNull()
                if (media != null) return media
            }
        }

        // 兜底：页面源码里直接写着的媒体地址 / <video src>
        val direct = VideoLinkParser.extractMediaUrl(html, finalPage)
        if (direct != null) {
            val isHls = direct.lowercase().substringBefore('?').endsWith(".m3u8")
            return ResolvedMedia(direct, headers, isHls)
        }
        return null
    }

    private fun resolveEmbed(
        client: OkHttpClient,
        jar: MemCookieJar,
        origin: String,
        pageUrl: String,
        info: VideoLinkParser.EmbedResolveInfo,
        headers: Map<String, String>
    ): ResolvedMedia? {
        val body = JSONObject().put("n", info.nonce).put("source_id", info.sourceId.toLongOrNull() ?: info.sourceId).toString()
        val post = Request.Builder()
            .url(origin + "/player/resolve/" + info.videoId + "/")
            .header("User-Agent", UA)
            .header("Referer", pageUrl)
            .header("Origin", origin)
            .header("Accept", "application/json")
            .header("Content-Type", "application/json")
            .post(body.toRequestBody("application/json".toMediaType()))
            .build()
        val respText = client.newCall(post).execute().use { r ->
            if (!r.isSuccessful) return null
            r.body?.string().orEmpty()
        }
        val json = runCatching { JSONObject(respText) }.getOrNull() ?: return null
        val type = json.optString("type")
        // 0.1.110：embed 类（外链播放页，例如 Doodstream）拿不到 CDN 直链，直接交给内置浏览器
        if (type.equals("embed", true)) return null
        val r = json.optString("r").ifBlank { json.optString("url") }.ifBlank { json.optString("src") }
        if (r.isBlank()) return null
        val isHlsType = type.equals("hls", true)
        // r 可能就是最终媒体地址
        if (r.startsWith("http", true) && VideoLinkParser.isDirectMediaUrl(r)) {
            return ResolvedMedia(r, headers, isHlsType || r.lowercase().contains(".m3u8"))
        }
        val hop = if (r.startsWith("/")) origin + r else r
        val hopResp = client.newCall(
            Request.Builder().url(hop)
                .header("User-Agent", UA)
                .header("Referer", pageUrl)
                .header("Accept", "*/*")
                .build()
        ).execute()
        hopResp.use { hr ->
            val loc = hr.header("Location")
            if (hr.isSuccessful && loc == null) {
                // 200 直接是媒体（少见）
                val ct = hr.header("Content-Type")
                if (contentTypeMedia(ct)) {
                    return ResolvedMedia(hop, headers, isHlsType || ct.orEmpty().contains("mpegurl"))
                }
                return null
            }
            if (loc.isNullOrBlank()) return null
            val finalUrl = if (loc.startsWith("http", true)) loc else {
                runCatching { URI(hop).resolve(loc).toString() }.getOrNull() ?: return null
            }
            // 0.1.110：302 的目标不一定是视频（Doodstream 等给的是 HTML 播放页），必须确认是媒体
            if (VideoLinkParser.looksLikeEmbedPage(finalUrl)) return null
            if (!isPlayableTarget(finalUrl)) return null
            val isHls = isHlsType || finalUrl.lowercase().substringBefore('?').endsWith(".m3u8")
            return ResolvedMedia(finalUrl, headers, isHls)
        }
    }

    /** 响应头里的 Content-Type 是不是媒体 */
    private fun contentTypeMedia(ct: String?): Boolean {
        val c = ct?.lowercase().orEmpty()
        return c.startsWith("video/") || c.contains("mpegurl")
    }

    /**
     * 目标地址是不是真媒体：按后缀能认出来最好；认不出来就带 Range: bytes=0-0 探一次
     * （只取 1 字节）看 Content-Type，HTML 页面一律不算。
     */
    private fun isPlayableTarget(url: String): Boolean {
        if (VideoLinkParser.isDirectMediaUrl(url)) return true
        return runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Range", "bytes=0-0")
                .header("Accept", "*/*")
                .build()
            HttpClients.apiClient().newCall(req).execute().use { r -> contentTypeMedia(r.header("Content-Type")) }
        }.getOrDefault(false)
    }
}
