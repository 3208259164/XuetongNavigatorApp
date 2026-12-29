/*
 * 学通导航 - 影视聚合：MacCMS 接口源存储与解析
 *
 * 接口遵循果果/MacCMS 标准 JSON（?ac=videolist&wd=关键词 搜索；?ac=videolist&ids=编号 详情）。
 * 源由用户自行添加，或从「订阅地址」拉取一份清单批量导入；App 包内不写死任何站点。
 */

package com.yunx.app.data.video

import android.content.Context
import androidx.room.withTransaction
import com.yunx.app.data.db.AppDatabase
import com.yunx.app.data.db.VideoSourceEntity
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

data class VideoSource(val id: String, val name: String, val api: String, val on: Boolean = true)

/** 订阅/批量导入里的一条：on=false 表示导入后默认关闭（备用源） */
data class SubEntry(val name: String, val api: String, val on: Boolean = true)

data class Episode(val index: Int, val name: String, val url: String)

data class PlayLine(val name: String, val episodes: List<Episode>)

data class VodPage(val items: List<VideoItem>, val page: Int, val pageCount: Int)

data class VodClass(val id: String, val name: String)

data class VideoItem(
    val sourceId: String,
    val sourceName: String,
    val id: String,
    val name: String,
    val pic: String,
    val remarks: String,
    val year: String,
    val typeName: String,
    val score: String,
    val content: String,
    val actor: String,
    val lines: List<PlayLine>
) {
    val episodes: List<Episode> get() = lines.firstOrNull()?.episodes ?: emptyList()
}

object VideoSourceStore {
    private const val PREFS = "nav_video"
    private const val KEY = "sources"
    private const val KEY_SUB = "sub_url"
    const val DEFAULT_SUB_URL = "https://3208259164.github.io/XuetongNavigator/tools/video-sources.json"
    const val MAX_CONCURRENCY = 6
    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    /** 带短超时的客户端：单源卡住不能拖死整个搜索 */
    private val shortClient: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 搜索专用：连接 8s / 读 20s / 总 25s。
     * 0.1.67 曾压到 12s，但艾旦这类源实测要 18 秒才返回，等于永远被判定失败；
     * 渐进式搜索已经做到「先返回先显示」，慢源不需要靠砍超时来让路。25s 仍比列表页的 30s 短一些。
     */
    private val searchClient: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    /** 搜索结果的 5 分钟内存缓存：同一个词重复搜秒出 */
    private val searchCache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, List<VideoItem>>>()
    private const val SEARCH_CACHE_MS = 5 * 60 * 1000L

    /** 探测播放地址用：连接 5s / 读 6s / 总 7s，只取前 2KB，探完即断 */
    private val probeClient: OkHttpClient by lazy {
        HttpClients.apiClient().newBuilder()
            .connectTimeout(5, TimeUnit.SECONDS)
            .readTimeout(6, TimeUnit.SECONDS)
            .callTimeout(7, TimeUnit.SECONDS)
            .build()
    }

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** 读包内 assets/video-sources.json 的种子清单 */
    fun seedFromAssets(ctx: Context): List<SubEntry> {
        return runCatching {
            val raw = ctx.assets.open("video-sources.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
            parseSubscriptionJson(raw) ?: emptyList()
        }.getOrDefault(emptyList())
    }

    /** 把包内种子清单并入当前列表（按接口地址去重），供「恢复内置源」用 */
    fun restoreSeed(ctx: Context, existing: List<VideoSource>): Pair<List<VideoSource>, Int> =
        mergeInto(existing, seedFromAssets(ctx))

    /**
     * 读取源列表（0.1.104 起存 Room 的 video_sources 表，读写都在 IO 线程）：
     *   - 首次升级（表为空）：先把 0.1.103 及以前存在 SharedPreferences 里的大 JSON 迁过来；
     *   - 全新安装（两边都空且没种过）：把包内种子清单写进表里，装上就有源可用。
     */
    suspend fun load(ctx: Context): List<VideoSource> = withContext(Dispatchers.IO) {
        val result = runCatching { loadFromRoom(ctx) }.getOrNull()
        if (result != null) return@withContext result
        // Room 打不开（极少见）：退回旧的 prefs 解析，至少能读到源
        loadLegacyPrefs(ctx)
    }

    private suspend fun loadFromRoom(ctx: Context): List<VideoSource> {
        val db = AppDatabase.get(ctx)
        val dao = db.videoSourceDao()
        val rows = dao.loadAll()
        if (rows.isNotEmpty()) {
            // 0.1.108：旧版把整份视频清单当成「源」导进来了（每行一条视频的播放页地址）。
            // 这些不是接口源，启动时挪回视频清单表（video_links）并从源表移除，不再当源显示。
            val (play, keep) = rows.partition { VideoLinkParser.isPlayPageUrl(it.api) }
            if (play.isNotEmpty()) {
                runCatching { VideoLinkStore.moveFromSources(ctx, play, keep) }
                return keep.map { VideoSource(it.id, it.name, it.api, it.on) }
            }
            return rows.map { VideoSource(it.id, it.name, it.api, it.on) }
        }
        // 从旧版 SharedPreferences 迁移
        val legacy = loadLegacyPrefs(ctx)
        if (legacy.isNotEmpty()) {
            writeRoom(ctx, legacy)
            runCatching { prefs(ctx).edit().remove(KEY).apply() }
            return legacy
        }
        // 全新安装：种内置源
        if (!prefs(ctx).getBoolean("seeded", false)) {
            prefs(ctx).edit().putBoolean("seeded", true).apply()
            val seed = seedFromAssets(ctx)
            if (seed.isNotEmpty()) {
                val (merged, _) = mergeInto(emptyList(), seed)
                writeRoom(ctx, merged)
                return merged
            }
        }
        return emptyList()
    }

    private suspend fun writeRoom(ctx: Context, list: List<VideoSource>) {
        val db = AppDatabase.get(ctx)
        val dao = db.videoSourceDao()
        val rows = list.mapIndexed { i, it -> VideoSourceEntity(it.id, it.name, it.api, it.on, i) }
        db.withTransaction {
            dao.clear()
            rows.chunked(500).forEach { dao.insertAll(it) }
        }
    }

    /** 保存源列表（Room，事务内分批写；调用方放在协程里，本函数自己切到 IO） */
    suspend fun save(ctx: Context, list: List<VideoSource>) {
        withContext(Dispatchers.IO) {
            runCatching { writeRoom(ctx, list) }
        }
    }

    /** 旧版（0.1.103 及以前）存在 SharedPreferences 里的大 JSON，迁移用 */
    private fun loadLegacyPrefs(ctx: Context): List<VideoSource> {
        val raw = prefs(ctx).getString(KEY, "") ?: ""
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val api = o.optString("api").trim()
                if (api.isBlank()) return@mapNotNull null
                val name = o.optString("name").trim().ifBlank { hostOf(api) }
                VideoSource(
                    id = o.optString("id").ifBlank { api.hashCode().toString() },
                    name = name,
                    api = api,
                    on = o.optBoolean("on", true)
                )
            }
        }.getOrDefault(emptyList())
    }

    fun loadSubUrl(ctx: Context): String = prefs(ctx).getString(KEY_SUB, DEFAULT_SUB_URL)?.ifBlank { DEFAULT_SUB_URL } ?: DEFAULT_SUB_URL

    fun saveSubUrl(ctx: Context, url: String) {
        runCatching { prefs(ctx).edit().putString(KEY_SUB, url.trim().ifBlank { DEFAULT_SUB_URL }).apply() }
    }

    fun hostOf(api: String): String = runCatching {
        val u = java.net.URI(api.trim())
        u.host ?: api
    }.getOrDefault(api)

    /** 把接口地址与参数拼起来，兼容已经带 ? 的地址 */
    fun buildUrl(api: String, params: String): String = VideoParsers.buildUrl(api, params)

    /** 接口返回统一转成 JSONObject：XML 接口（at=xml 或老站默认 XML）走 xmlToJson 转换 */
    private fun jsonOf(raw: String): JSONObject? {
        val t = raw.trimStart()
        if (t.startsWith("<")) return VideoParsers.xmlToJson(raw)
        return runCatching { JSONObject(raw) }.getOrNull()
    }

    private fun httpGet(url: String): String? = httpGet(url, shortClient)

    private fun httpGet(url: String, client: OkHttpClient): String? {
        return runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 归一化接口地址用于查重 */
    fun keyOf(api: String): String = VideoParsers.keyOf(api)

    /** 关键词搜索：返回结果列表；请求失败或解析失败返回 null */
    suspend fun search(source: VideoSource, keyword: String, page: Int = 1): List<VideoItem>? = withContext(Dispatchers.IO) {
        val pg = page.coerceAtLeast(1)
        val cacheKey = source.id + "|" + keyword.trim().lowercase() + (if (pg > 1) "|p$pg" else "")
        val hit = searchCache[cacheKey]
        if (hit != null && System.currentTimeMillis() - hit.first < SEARCH_CACHE_MS) return@withContext hit.second
        val enc = URLEncoder.encode(keyword, "UTF-8")
        val raw = httpGet(buildUrl(source.api, "ac=videolist&wd=$enc&pg=$pg"), searchClient) ?: return@withContext null
        val items = runCatching {
            val root = jsonOf(raw) ?: return@runCatching null
            val list = root.optJSONArray("list") ?: JSONArray()
            (0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                parseItem(source, o)
            }
        }.getOrNull() ?: return@withContext null
        searchCache[cacheKey] = System.currentTimeMillis() to items
        items
    }

    /** 多源并发搜索：最多同时 MAX_CONCURRENCY 个请求，每个源各自成败 */
    suspend fun searchAll(sources: List<VideoSource>, keyword: String): List<Pair<VideoSource, List<VideoItem>?>> =
        coroutineScope {
            val sem = Semaphore(MAX_CONCURRENCY)
            sources.map { src ->
                async { sem.withPermit { src to search(src, keyword) } }
            }.awaitAll()
        }

    /** 详情：按编号再取一次，用于搜索结果里没有播放地址的情况 */
    suspend fun detail(source: VideoSource, id: String): VideoItem? = withContext(Dispatchers.IO) {
        val enc = URLEncoder.encode(id, "UTF-8")
        val raw = httpGet(buildUrl(source.api, "ac=videolist&ids=$enc&pg=1")) ?: return@withContext null
        runCatching {
            val root = jsonOf(raw) ?: return@runCatching null
            val list = root.optJSONArray("list") ?: return@runCatching null
            val o = list.optJSONObject(0) ?: return@runCatching null
            parseItem(source, o)
        }.getOrNull()
    }

    /** 最新/分类列表：?ac=videolist&pg=N（可带 t=分类编号） */
    suspend fun listPage(source: VideoSource, page: Int, typeId: String = ""): VodPage? = withContext(Dispatchers.IO) {
        val t = if (typeId.isBlank()) "" else "&t=$typeId"
        val raw = httpGet(buildUrl(source.api, "ac=videolist&pg=$page$t")) ?: return@withContext null
        runCatching {
            val root = jsonOf(raw) ?: return@runCatching null
            val list = root.optJSONArray("list") ?: JSONArray()
            val items = (0 until list.length()).mapNotNull { i ->
                val o = list.optJSONObject(i) ?: return@mapNotNull null
                parseItem(source, o)
            }
            VodPage(items, root.optInt("page", page), root.optInt("pagecount", 1).coerceAtLeast(page))
        }.getOrNull()
    }

    /** 分类：?ac=list 返回的 class 数组（只取一级分类） */
    suspend fun classes(source: VideoSource): List<VodClass>? = withContext(Dispatchers.IO) {
        val raw = httpGet(buildUrl(source.api, "ac=list")) ?: return@withContext null
        runCatching {
            val arr = JSONObject(raw).optJSONArray("class") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                if (o.optInt("type_pid", 0) != 0) return@mapNotNull null
                val nm = o.optString("type_name").trim()
                if (nm.isBlank()) return@mapNotNull null
                VodClass(o.optString("type_id"), nm)
            }
        }.getOrNull()
    }

    /** 探测一个播放地址能不能连上（线路首集探测用）；能连上返回 true */
    suspend fun probe(url: String): Boolean = withContext(Dispatchers.IO) {
        if (url.isBlank()) return@withContext false
        runCatching {
            val req = Request.Builder().url(url)
                .header("User-Agent", UA)
                .header("Range", "bytes=0-2047")
                .get()
                .build()
            probeClient.newCall(req).execute().use { it.isSuccessful }
        }.getOrDefault(false)
    }

    /** 可用性检测：拿着普通关键词请求一次，能解析出 list 即认为可用 */
    suspend fun check(source: VideoSource): Triple<Boolean, Long, String> = withContext(Dispatchers.IO) {
        val t0 = System.currentTimeMillis()
        val enc = URLEncoder.encode("测试", "UTF-8")
        val raw = httpGet(buildUrl(source.api, "ac=videolist&wd=$enc&pg=1"))
        val ms = System.currentTimeMillis() - t0
        if (raw == null) return@withContext Triple(false, ms, "连不上或超时")
        val j = runCatching { jsonOf(raw) }.getOrNull()
        val ok = j != null && (j.has("list") || j.has("code"))
        if (ok) Triple(true, ms, "可用 ${ms}ms") else Triple(false, ms, "返回的不是接口数据（可能被拦截）")
    }

    /** 去掉 HTML 标签与常见实体，压成一行文字 */
    private fun plainText(raw: String, max: Int): String = VideoParsers.plainText(raw, max)

    private fun parseItem(source: VideoSource, o: JSONObject): VideoItem = VideoParsers.parseItem(source, o)

    /** 单组播放串形如 "第1集$https://x/a.m3u8#第2集$https://x/b.m3u8" */
    fun parseEpisodes(group: String): List<Episode> = VideoParsers.parseEpisodes(group)

    /** 批量粘贴解析：支持每行「名称,地址」「名称 地址」「地址」，也支持整段 JSON（实现见 VideoParsers） */
    fun parseSourceLines(text: String): List<SubEntry> = VideoParsers.parseSourceLines(text)

    /** 解析订阅 JSON（实现见 VideoParsers） */
    private fun parseSubscriptionJson(raw: String): List<SubEntry>? = VideoParsers.parseSubscriptionJson(raw)

    /** 统一订阅解析（CSV / JSON 数组 / sources / urls / TVBox sites / 每行一个地址），实现见 VideoParsers */
    fun parseSubscription(text: String): SubParseResult = VideoParsers.parseSubscription(text)

    /** 拉取订阅原文（供界面先预览、测活，再决定导入哪些） */
    suspend fun fetchSubscriptionText(url: String): String? = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return@withContext null
        httpGet(url)
    }

    /** 拉取订阅清单；拉取或解析失败返回 null，清单本身为空时返回空列表 */
    suspend fun fetchSubscription(url: String): List<SubEntry>? = withContext(Dispatchers.IO) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return@withContext null
        val raw = httpGet(url) ?: return@withContext null
        val parsed = VideoParsers.parseSubscription(raw)
        if (parsed.entries.isNotEmpty()) return@withContext parsed.entries
        // 填的是单个 MacCMS 接口本身的地址（返回 {code,list,...}）：直接当成一条源
        if (raw.trimStart().startsWith("{") && (raw.contains("\"list\"") || raw.contains("\"code\""))) {
            return@withContext listOf(SubEntry(hostOf(url), url.trim(), true))
        }
        parseSubscriptionJson(raw)
    }

    /** 把一批「名称-地址」并进现有列表（按接口地址去重），返回合并后的列表与新增条数 */
    fun mergeInto(existing: List<VideoSource>, incoming: List<SubEntry>): Pair<List<VideoSource>, Int> {
        val result = existing.toMutableList()
        val seen = existing.map { keyOf(it.api) }.toMutableSet()
        var added = 0
        val stamp = System.currentTimeMillis()
        incoming.forEachIndexed { i, e ->
            val k = keyOf(e.api)
            if (seen.contains(k)) return@forEachIndexed
            seen.add(k)
            val nm = e.name.ifBlank { hostOf(e.api) }
            result.add(VideoSource("v" + (stamp + i).toString(36), nm, e.api.trim(), e.on))
            added++
        }
        return result to added
    }

    // ------------------------------------------------------------ 源健康度 --
    // 记录每个源最近一次搜索的耗时与成败（prefs nav_video / health），
    // 用于按历史速度排序（快的排前）与管理页显示「平均 xx 秒」。
    private const val KEY_HEALTH = "health"

    /** id -> 平均耗时（毫秒）；没有记录的视为 6000 */
    fun loadHealth(ctx: Context): Map<String, Long> {
        val raw = prefs(ctx).getString(KEY_HEALTH, "") ?: ""
        if (raw.isBlank()) return emptyMap()
        return runCatching {
            val o = JSONObject(raw)
            o.keys().asSequence().mapNotNull { k ->
                val ms = o.optJSONObject(k)?.optLong("ms", -1L) ?: return@mapNotNull null
                if (ms > 0) k to ms else null
            }.toMap()
        }.getOrDefault(emptyMap())
    }

    /** 记一次搜索的结果：ok 时更新平均耗时，失败时不改耗时 */
    fun recordHealth(ctx: Context, sourceId: String, ms: Long, ok: Boolean) {
        if (!ok || ms <= 0) return
        runCatching {
            val cur = prefs(ctx).getString(KEY_HEALTH, "") ?: ""
            val o = if (cur.isBlank()) JSONObject() else JSONObject(cur)
            val old = o.optJSONObject(sourceId)?.optLong("ms", 0L) ?: 0L
            val nv = if (old <= 0) ms else (old * 2 + ms) / 3
            o.put(sourceId, JSONObject().put("ms", nv).put("at", System.currentTimeMillis()))
            prefs(ctx).edit().putString(KEY_HEALTH, o.toString()).apply()
        }
    }

    /** 按历史耗时排序：快源在前，没记录的按 6000ms 算；原顺序保持不变（sortedWith 稳定） */
    fun sortByHealth(sources: List<VideoSource>, health: Map<String, Long>): List<VideoSource> =
        VideoParsers.sortByHealth(sources, health)


    // -------------------------------------------------------- 观看记忆 --
    // 按片名记「上次看到第几条线路第几集」，下次打开同一部片给出「接着看」入口。
    private const val KEY_HIST = "history"

    private fun nameKey(name: String): String = VideoParsers.nameKey(name)

    fun loadHistory(ctx: Context, name: String): HashMap<String, Int>? {
        val k = nameKey(name)
        if (k.isEmpty()) return null
        val raw = prefs(ctx).getString(KEY_HIST, "") ?: ""
        if (raw.isBlank()) return null
        return runCatching {
            val o = JSONObject(raw).optJSONObject(k) ?: return@runCatching null
            val h = HashMap<String, Int>()
            h["line"] = o.optInt("line", 0)
            h["ep"] = o.optInt("ep", 0)
            h["ms"] = o.optLong("ms", 0L).toInt()
            h
        }.getOrNull()
    }

    /**
     * 写观看记忆。ms < 0 表示不指定进度：同一线路同一集则沿用原进度（避免点「接着上次看」把秒进度清零），
     * 换集则进度归零。ms >= 0 表示明确写入（0 即从头）。
     */
    fun saveHistory(ctx: Context, name: String, line: Int, ep: Int, ms: Long = -1) {
        val k = nameKey(name)
        if (k.isEmpty()) return
        runCatching {
            val cur = prefs(ctx).getString(KEY_HIST, "") ?: ""
            val o = if (cur.isBlank()) JSONObject() else JSONObject(cur)
            val prev = o.optJSONObject(k)
            val keepMs = when {
                ms >= 0 -> ms
                prev != null && prev.optInt("line", -1) == line && prev.optInt("ep", -1) == ep -> prev.optLong("ms", 0L)
                else -> 0L
            }
            // 最多留 200 条，超出按时间淘汰最旧的
            if (o.length() >= 200) {
                val entries = o.keys().asSequence().mapNotNull { key ->
                    val t = o.optJSONObject(key)?.optLong("t", 0L) ?: 0L
                    key to t
                }.toList().sortedBy { it.second }
                entries.take(entries.size - 180).forEach { o.remove(it.first) }
            }
            o.put(k, JSONObject().put("line", line).put("ep", ep).put("ms", keepMs).put("t", System.currentTimeMillis()))
            prefs(ctx).edit().putString(KEY_HIST, o.toString()).apply()
        }
    }

    /** 单独更新「看到第几秒」（毫秒）：只在已有记忆条目上改，不新增条目 */
    fun savePosition(ctx: Context, name: String, ms: Long) {
        val k = nameKey(name)
        if (k.isEmpty() || ms < 0) return
        runCatching {
            val cur = prefs(ctx).getString(KEY_HIST, "") ?: ""
            if (cur.isBlank()) return@runCatching
            val o = JSONObject(cur)
            val e = o.optJSONObject(k) ?: return@runCatching
            if (e.optLong("ms", 0L) == ms) return@runCatching
            e.put("ms", ms)
            prefs(ctx).edit().putString(KEY_HIST, o.toString()).apply()
        }
    }

    // ---------- 搜索历史（最近 15 条，最新在前） ----------
    private const val KEY_SH = "search_hist"
    private const val SH_MAX = 15

    fun loadSearchHistory(ctx: Context): List<String> = runCatching {
        val raw = prefs(ctx).getString(KEY_SH, "") ?: ""
        if (raw.isBlank()) return@runCatching emptyList()
        val a = JSONArray(raw)
        (0 until a.length()).mapNotNull { a.optString(it).takeIf { s -> s.isNotBlank() } }
    }.getOrDefault(emptyList())

    fun addSearchHistory(ctx: Context, kw: String): List<String> {
        val w = kw.trim()
        if (w.isEmpty()) return loadSearchHistory(ctx)
        val list = loadSearchHistory(ctx).filter { it != w }.toMutableList()
        list.add(0, w)
        while (list.size > SH_MAX) list.removeAt(list.size - 1)
        runCatching { prefs(ctx).edit().putString(KEY_SH, JSONArray(list).toString()).apply() }
        return list
    }

    fun clearSearchHistory(ctx: Context): List<String> {
        runCatching { prefs(ctx).edit().remove(KEY_SH).apply() }
        return emptyList()
    }

}
