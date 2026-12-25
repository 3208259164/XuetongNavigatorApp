/*
 * 学通导航 - 聚合热榜数据源
 *
 * 直连各平台的公开榜单接口（不带登录态、只读），每个平台的解析都各自兜底：
 * 某个平台接口改版或抽风只影响它自己，其余平台照常显示。
 */

package com.yunx.app.data.hot

import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class HotItem(val title: String, val hot: String, val url: String)

data class HotPlatform(val id: String, val name: String)

object HotApi {
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    val platforms: List<HotPlatform> = listOf(
        HotPlatform("weibo", "微博"),
        HotPlatform("zhihu", "知乎"),
        HotPlatform("bili", "哔哩哔哩"),
        HotPlatform("baidu", "百度"),
        HotPlatform("toutiao", "今日头条"),
        HotPlatform("douyin", "抖音"),
        HotPlatform("tieba", "贴吧")
    )

    private val client: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private fun get(url: String, referer: String? = null): String? {
        return runCatching {
            val b = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
            if (referer != null) b.header("Referer", referer)
            client.newCall(b.build()).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    suspend fun fetch(id: String): List<HotItem>? = withContext(Dispatchers.IO) {
        when (id) {
            "weibo" -> weibo()
            "zhihu" -> zhihu()
            "bili" -> bili()
            "baidu" -> baidu()
            "toutiao" -> toutiao()
            "douyin" -> douyin()
            "tieba" -> tieba()
            else -> null
        }
    }

    /** 数字热度的展示：1.2万 / 3.4亿 */
    fun fmtHot(n: Long): String = when {
        n >= 100_000_000L -> String.format("%.1f亿", n / 100_000_000.0)
        n >= 10_000L -> String.format("%.1f万", n / 10_000.0)
        n > 0 -> n.toString()
        else -> ""
    }

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    private fun weibo(): List<HotItem>? {
        val raw = get("https://weibo.com/ajax/side/hotSearch", "https://weibo.com/") ?: return null
        return runCatching {
            val arr = JSONObject(raw).optJSONObject("data")?.optJSONArray("realtime") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val word = o.optString("word").trim()
                if (word.isBlank()) continue
                if (o.optBoolean("is_ad", false)) continue
                val num = o.optLong("num", 0L)
                out.add(
                    HotItem(
                        title = word,
                        hot = fmtHot(num),
                        url = "https://s.weibo.com/weibo?q=" + enc("#$word#")
                    )
                )
                if (out.size >= 40) break
            }
            out
        }.getOrNull()
    }

    private fun zhihu(): List<HotItem>? {
        val raw = get("https://api.zhihu.com/topstory/hot-list?limit=30") ?: return null
        return runCatching {
            val arr = JSONObject(raw).optJSONArray("data") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val t = o.optJSONObject("target") ?: continue
                val title = t.optString("title").trim()
                if (title.isBlank()) continue
                val qid = t.optString("id")
                val url = if (qid.isNotBlank()) "https://www.zhihu.com/question/$qid" else "https://www.zhihu.com/search?type=content&q=" + enc(title)
                out.add(HotItem(title, o.optString("detail_text").trim(), url))
            }
            out
        }.getOrNull()
    }

    private fun bili(): List<HotItem>? {
        val raw = get("https://api.bilibili.com/x/web-interface/popular?ps=20&pn=1", "https://www.bilibili.com/") ?: return null
        return runCatching {
            val arr = JSONObject(raw).optJSONObject("data")?.optJSONArray("list") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("title").trim()
                if (title.isBlank()) continue
                val bvid = o.optString("bvid")
                val view = o.optJSONObject("stat")?.optLong("view", 0L) ?: 0L
                out.add(
                    HotItem(
                        title = title,
                        hot = if (view > 0) fmtHot(view) + "播放" else "",
                        url = if (bvid.isNotBlank()) "https://www.bilibili.com/video/$bvid" else "https://www.bilibili.com/"
                    )
                )
            }
            out
        }.getOrNull()
    }

    private fun baidu(): List<HotItem>? {
        val raw = get("https://top.baidu.com/api/board?platform=wise&tab=realtime") ?: return null
        return runCatching {
            val cards = JSONObject(raw).optJSONObject("data")?.optJSONArray("cards") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (c in 0 until cards.length()) {
                val card = cards.optJSONObject(c) ?: continue
                val groups = card.optJSONArray("content") ?: continue
                for (g in 0 until groups.length()) {
                    val gObj = groups.optJSONObject(g) ?: continue
                    val items = gObj.optJSONArray("content") ?: continue
                    for (i in 0 until items.length()) {
                        val o = items.optJSONObject(i) ?: continue
                        val word = o.optString("word").trim()
                        if (word.isBlank()) continue
                        val hotScore = o.optString("hotScore").trim()
                        val hotTag = o.optString("hotTag").trim()
                        out.add(
                            HotItem(
                                title = word,
                                hot = if (hotScore.isNotBlank()) fmtHot(hotScore.toLongOrNull() ?: 0L) else hotTag,
                                url = o.optString("url").ifBlank { "https://m.baidu.com/s?word=" + enc(word) }
                            )
                        )
                        if (out.size >= 40) return@runCatching out
                    }
                }
            }
            out
        }.getOrNull()
    }

    private fun toutiao(): List<HotItem>? {
        val raw = get("https://www.toutiao.com/hot-event/hot-board/?origin=toutiao_pc", "https://www.toutiao.com/") ?: return null
        return runCatching {
            val arr = JSONObject(raw).optJSONArray("data") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val title = o.optString("Title").trim()
                if (title.isBlank()) continue
                val hv = o.optString("HotValue").toLongOrNull() ?: 0L
                out.add(
                    HotItem(
                        title = title,
                        hot = fmtHot(hv),
                        url = o.optString("Url").ifBlank { "https://www.toutiao.com/search/?keyword=" + enc(title) }
                    )
                )
            }
            out
        }.getOrNull()
    }

    private fun douyin(): List<HotItem>? {
        val raw = get("https://www.iesdouyin.com/web/api/v2/hotsearch/billboard/word/") ?: return null
        return runCatching {
            val arr = JSONObject(raw).optJSONArray("word_list") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val word = o.optString("word").trim()
                if (word.isBlank()) continue
                val hv = o.optLong("hot_value", 0L)
                out.add(
                    HotItem(
                        title = word,
                        hot = fmtHot(hv),
                        url = "https://www.douyin.com/search/" + enc(word)
                    )
                )
                if (out.size >= 40) break
            }
            out
        }.getOrNull()
    }

    private fun tieba(): List<HotItem>? {
        val raw = get("https://tieba.baidu.com/hottopic/browse/topicList") ?: return null
        return runCatching {
            val arr = JSONObject(raw).optJSONObject("data")?.optJSONObject("bang_topic")?.optJSONArray("topic_list") ?: JSONArray()
            val out = ArrayList<HotItem>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val name = o.optString("topic_name").trim()
                if (name.isBlank()) continue
                val dn = o.optLong("discuss_num", 0L)
                out.add(
                    HotItem(
                        title = name,
                        hot = if (dn > 0) fmtHot(dn) + "讨论" else "",
                        url = o.optString("topic_url").replace("&amp;", "&")
                            .ifBlank { "https://tieba.baidu.com/f/search/res?qw=" + enc(name) }
                    )
                )
            }
            out
        }.getOrNull()
    }
}
