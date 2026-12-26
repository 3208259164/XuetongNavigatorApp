/*
 * 学通导航 - 公版电子书检索（0.1.79）
 *
 * 两个免费公开接口：
 *  - 古腾堡计划：经 Gutendex（https://gutendex.com/books/?search=…）查古腾堡目录，以英文公版书为主，也有数百本中文；
 *    能拿到纯文本直链（text/plain）时优先用内置文本阅读页打开，否则给网页版地址。
 *  - 中文维基文库：MediaWiki 搜索接口（zh.wikisource.org/w/api.php），收录中文公版古籍与文献，点条目用内置浏览器打开原页。
 *
 * 解析部分是纯函数（BookParsers），可在 JVM 单测里覆盖；本文件只做网络请求。
 */

package com.yunx.app.data.book

import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/** 一条检索结果 */
data class BookHit(
    val source: String,
    val sourceName: String,
    val title: String,
    val meta: String = "",
    val snippet: String = "",
    /** 纯文本直链（可点「阅读纯文本」走内置文本阅读页）；没有则留空 */
    val readUrl: String = "",
    /** 网页地址（点「网页版」走内置浏览器）；没有则留空 */
    val openUrl: String = "",
    val fileName: String = ""
)

object BookApi {
    const val SRC_GUTENBERG = "gutenberg"
    const val SRC_WIKISOURCE = "wikisource"
    const val SRC_SHUGE = "shuge"
    const val SRC_MARXISTS = "marxists"
    const val SRC_CUSTOM = "custom"

    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(22, TimeUnit.SECONDS)
            .build()
    }

    private fun get(url: String, headers: Map<String, String> = emptyMap()): String? = runCatching {
        // 调用方自带的 User-Agent / Accept 优先（覆盖默认头要 header 覆盖同名，先设默认再补）
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
        headers.forEach { (k, v) -> req.header(k, v) }
        client.newCall(req.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.string()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    private fun postForm(url: String, body: String, headers: Map<String, String> = emptyMap()): String? = runCatching {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
            .post(body.toRequestBody("application/x-www-form-urlencoded".toMediaType()))
        headers.forEach { (k, v) -> req.header(k, v) }
        client.newCall(req.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.string()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

    /** 可达性探测：10 秒内拿到任何 2xx/3xx 响应即视为可达（给海外源置灰用） */
    suspend fun probe(url: String): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val probeClient = client.newBuilder().callTimeout(8, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).build()
            val req = Request.Builder().url(url).header("User-Agent", UA).build()
            probeClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /** 书格（shuge.org）：古籍影像/PDF，WordPress 搜索页 ?s=关键词 */
    suspend fun searchShuge(q: String): List<BookHit>? = withContext(Dispatchers.IO) {
        val kw = URLEncoder.encode(q.trim(), "UTF-8")
        val raw = get("https://www.shuge.org/?s=$kw") ?: return@withContext null
        runCatching { BookParsers.parseShuge(raw) }.getOrNull()
    }

    /** 中文马克思主义文库镜像：在文库首页链接里按标题筛选（含 马列/马恩 等别名展开） */
    suspend fun searchMarxists(q: String): List<BookHit>? = withContext(Dispatchers.IO) {
        val raw = get("https://marxists.org.cn.incn.me/chinese/index.html") ?: return@withContext null
        runCatching { BookParsers.parseMarxists(raw, q) }.getOrNull()
    }

    /**
     * 自定义书源：按用户填的搜索地址发请求（GET/POST），可选带某个自建站点登录的 cookie 与自定义请求头。
     * 返回 null 表示请求失败，空列表表示接口通但没解析出条目。
     */
    suspend fun searchCustom(src: CustomBookSource, q: String, page: Int = 1, cookie: String = ""): List<BookHit>? =
        withContext(Dispatchers.IO) {
            val url = CustomBookSourceStore.fillUrl(src.searchUrl, q, page)
            val headers = LinkedHashMap<String, String>()
            headers.putAll(CustomBookSourceStore.parseHeaders(src.headers))
            if (cookie.isNotBlank()) headers["Cookie"] = cookie
            val raw = if (src.method.equals("POST", true)) {
                postForm(url, CustomBookSourceStore.fillUrl(src.postBody.ifBlank { "q={q}" }, q, page), headers)
            } else {
                get(url, headers)
            } ?: return@withContext null
            runCatching { BookParsers.parseCustomList(raw, src) }.getOrNull()
        }

    /** 古腾堡（Gutendex）。返回 null 表示接口不可达/解析失败；空列表表示查无此书 */
    suspend fun searchGutendex(q: String, page: Int = 1): List<BookHit>? = withContext(Dispatchers.IO) {
        val kw = URLEncoder.encode(q.trim(), "UTF-8")
        val raw = get("https://gutendex.com/books/?search=$kw&page=${page.coerceAtLeast(1)}") ?: return@withContext null
        BookParsers.parseGutendex(raw)
    }

    /** 中文维基文库。返回 null 表示接口不可达/解析失败；空列表表示查无此书 */
    suspend fun searchWikisource(q: String): List<BookHit>? = withContext(Dispatchers.IO) {
        val kw = URLEncoder.encode(q.trim(), "UTF-8")
        val raw = get(
            "https://zh.wikisource.org/w/api.php?action=query&list=search&srsearch=$kw&srlimit=20&format=json&utf8=1"
        ) ?: return@withContext null
        BookParsers.parseWikisource(raw)
    }
}
