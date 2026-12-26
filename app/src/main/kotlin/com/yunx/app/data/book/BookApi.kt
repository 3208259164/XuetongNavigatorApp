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
import okhttp3.OkHttpClient
import okhttp3.Request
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

    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private val client: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(22, TimeUnit.SECONDS)
            .build()
    }

    private fun get(url: String): String? = runCatching {
        val req = Request.Builder().url(url)
            .header("User-Agent", UA)
            .header("Accept", "application/json, text/plain, */*")
            .build()
        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            resp.body?.string()?.takeIf { it.isNotBlank() }
        }
    }.getOrNull()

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
