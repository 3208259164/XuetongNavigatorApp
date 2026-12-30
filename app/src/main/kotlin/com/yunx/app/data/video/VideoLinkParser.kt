/*
 * 学通导航 - 视频清单解析（0.1.108）
 *
 * 视频清单里「一行 = 一条视频」（标题 + 播放页/直链 + 封面 + 时长 + 分组），不是「源」。
 * 这里只做纯文本解析，不碰 Android API / Room / OkHttp，方便直接进 JVM 单测：
 *   - CSV / TSV：按表头把列映射到 标题 / 地址 / 封面 / 时长 / 分组（兼容常见的英文与中文列名）；
 *     地址列优先取 embed_url / url，其次才是 embed / iframe（从 iframe HTML 里抠 src）；
 *     没有表头时：拿每行第一个 URL 当地址、同排非 URL 单元格当标题；
 *   - M3U / M3U8：#EXTINF 的标题、tvg-logo、group-title 与下一行地址配成一条；
 *   - 流式分批：VideoLinkStream.nextBatch(max) 一批一批读，200MB 的 CSV 也不整份进内存。
 */
package com.yunx.app.data.video

import java.io.BufferedReader
import java.io.Reader

/** 视频清单里的一条（一条视频 = 一个条目） */
data class VideoLinkRow(
    val title: String,
    val url: String,
    val thumb: String = "",
    val duration: String = "",
    val group: String = ""
)

/** 一批解析结果：rows 为本批新增，total / skipped 为累计，done 表示读完 */
class VideoLinkBatch(
    val rows: List<VideoLinkRow>,
    val total: Int,
    val skipped: Int,
    val done: Boolean,
    val error: String? = null
)

object VideoLinkParser {

    private val URL_RE = Regex("https?://[^\\s\"',;<>]+")
    private val IFRAME_SRC_RE = Regex("src\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
    private val TAG_RE = Regex("<[^>]+>")

    /** 从一段文本里取第一个 http(s) 地址 */
    fun urlIn(text: String): String? =
        URL_RE.find(text)?.groupValues?.get(0)?.trim()?.trimEnd('.', ')', '）', '，', ',', ';')?.takeIf { it.length > 8 }

    /** 从 iframe HTML 片段里抠出 src */
    fun iframeSrc(cell: String): String? {
        val m = IFRAME_SRC_RE.find(cell) ?: return null
        val s = m.groupValues[1].trim()
        return if (s.startsWith("http://") || s.startsWith("https://") || s.startsWith("//")) s else null
    }

    /** 去掉 HTML 标签、常见实体与多余空白 */
    fun cleanText(raw: String): String {
        if (raw.isEmpty()) return ""
        val t = TAG_RE.replace(raw, " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("\\s+"), " ").trim()
        return t
    }

    fun hostOf(url: String): String = runCatching {
        val u = java.net.URI(url.trim())
        u.host ?: url
    }.getOrDefault(url)

    fun isDirectMediaUrl(url: String): Boolean {
        val path = runCatching { java.net.URI(url.trim()).path ?: "" }.getOrDefault("").lowercase()
        return path.endsWith(".m3u8") || path.endsWith(".mp4") || path.endsWith(".m4v") ||
            path.endsWith(".webm") || path.endsWith(".mkv") || path.endsWith(".flv") ||
            path.endsWith(".mov") || path.endsWith(".ts") || path.endsWith(".mp3")
    }

    /** 像封面图的地址：按后缀认，或路径里含常见封面目录名（无表头 CSV 靠它认封面列） */
    fun looksLikeImageUrl(url: String): Boolean {
        val path = runCatching { java.net.URI(url.trim()).path ?: "" }.getOrDefault("").lowercase()
        if (path.endsWith(".jpg") || path.endsWith(".jpeg") || path.endsWith(".png") || path.endsWith(".webp") ||
            path.endsWith(".gif") || path.endsWith(".bmp") || path.endsWith(".avif")
        ) return true
        return path.contains("/thumb/") || path.contains("thumbnails") || path.contains("/snaps/") || path.contains("/cover/")
    }

    /**
     * 判断一个地址是不是「视频/播放页」而不是影视接口（MacCMS 的 /api.php/provide/vod/ 这类）。
     * 用来把误导入成源的视频行清理回清单，也用来拦住「把视频清单当源导入」。
     */
    fun isPlayPageUrl(url: String): Boolean {
        val u = url.trim()
        if (!u.startsWith("http://", true) && !u.startsWith("https://", true)) return false
        val path = runCatching { java.net.URI(u).path ?: "" }.getOrDefault("").lowercase()
        if (path.contains("/api.php") || path.contains("provide/vod") || path.contains("/api/")) {
            // 常见 MacCMS 接口路径不当作播放页（除非它本身是直链媒体后缀）
            return isDirectMediaUrl(u) || path.contains("/embed/") || path.contains("/player/")
        }
        return isDirectMediaUrl(u) || path.contains("/embed/") || path.contains("/player/") ||
            path.contains("/iframe/") || path.contains("/play/") || path.contains("/video/") ||
            path.endsWith(".html") && isDirectMediaUrl(u)
    }

    /**
     * 外链播放页（Doodstream 家族域名，或形如 /e/<id> 的地址）：返回的是 HTML 播放器页，不是能播的视频直链。
     * 0.1.110：解析器拿到这种 302 目标时直接判失败，交给内置浏览器打开，不再把它当 mp4 交给 ExoPlayer。
     */
    fun looksLikeEmbedPage(url: String): Boolean {
        val u = url.trim()
        val host = hostOf(u).lowercase()
        if (host.contains("doodstream") || host.contains("my3cloud") || host.contains("dood.") ||
            host.contains("ds2play") || host.contains("d0000d") || host.contains("doodcdn") ||
            host.contains("doodwatch") || host.contains("dood.pm")
        ) return true
        val path = runCatching { java.net.URI(u).path ?: "" }.getOrDefault("").lowercase()
        return Regex("^/e/[a-z0-9]+/?$").matches(path)
    }

    /** embed 播放页的解析参数：页面里的 NONCE、VIDEO_ID 与第一个播放服务器 SOURCES[0].id */
    class EmbedResolveInfo(val nonce: String, val videoId: String, val sourceId: String)

    fun embedResolveInfo(html: String, pageUrl: String): EmbedResolveInfo? {
        val nonce = Regex("NONCE\\s*=\\s*[\"']([^\"']+)[\"']").find(html)?.groupValues?.get(1) ?: return null
        val vid = Regex("VIDEO_ID\\s*=\\s*[\"']?(\\d+)").find(html)?.groupValues?.get(1)
            ?: Regex("/(\\d+)/?(?:\\?.*)?$").find(pageUrl)?.groupValues?.get(1) ?: return null
        var sid: String? = null
        val si = html.indexOf("SOURCES")
        if (si >= 0) {
            val seg = html.substring(si, minOf(html.length, si + 800))
            sid = Regex("[\"']?id[\"']?\\s*:\\s*[\"']?(\\d+)").find(seg)?.groupValues?.get(1)
        }
        if (sid == null) sid = Regex("SOURCE_ID\\s*=\\s*[\"']?(\\d+)").find(html)?.groupValues?.get(1)
        if (sid == null) return null
        return EmbedResolveInfo(nonce, vid, sid)
    }

    /** 0.1.111：页面里的全部播放服务器（SOURCES 数组可能有多个，旧实现只取第一个） */
    fun embedResolveInfos(html: String, pageUrl: String): List<EmbedResolveInfo> {
        val nonce = Regex("NONCE\\s*=\\s*[\"']([^\"']+)[\"']").find(html)?.groupValues?.get(1) ?: return emptyList()
        val vid = Regex("VIDEO_ID\\s*=\\s*[\"']?(\\d+)").find(html)?.groupValues?.get(1)
            ?: Regex("/(\\d+)/?(?:\\?.*)?$").find(pageUrl)?.groupValues?.get(1) ?: return emptyList()
        val out = ArrayList<EmbedResolveInfo>()
        val si = html.indexOf("SOURCES")
        if (si >= 0) {
            val end = html.indexOf("];", si)
            val seg = if (end > si) html.substring(si, end + 2) else html.substring(si, minOf(html.length, si + 4000))
            Regex("[\"']?id[\"']?\\s*:\\s*[\"']?(\\d+)").findAll(seg).forEach { m ->
                val id = m.groupValues[1]
                if (out.none { it.sourceId == id }) out.add(EmbedResolveInfo(nonce, vid, id))
            }
        }
        if (out.isEmpty()) {
            val sid = Regex("SOURCE_ID\\s*=\\s*[\"']?(\\d+)").find(html)?.groupValues?.get(1) ?: return emptyList()
            out.add(EmbedResolveInfo(nonce, vid, sid))
        }
        return out
    }

    /** 页面源码里直接写着的媒体地址（<video>/<source> src 或裸链），没有返回 null */
    fun extractMediaUrl(html: String, pageUrl: String): String? {
        val norm = html.replace("\\/", "/")
        val bare = Regex("https?://[^\"'<>\\s\\\\]+?\\.(?:m3u8|mp4|webm|mkv)(?:\\?[^\"'<>\\s]*)?").find(norm)
        if (bare != null) return bare.value
        val v = Regex("<(?:video|source)[^>]+src\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE)
            .find(norm)?.groupValues?.get(1)
        if (v != null && v.isNotBlank()) {
            return runCatching { java.net.URI(pageUrl).resolve(v).toString() }.getOrNull()
        }
        return null
    }

    internal fun normalizeHeader(h: String): String =
        h.trim().removePrefix("\uFEFF").lowercase().replace('-', '_').replace(' ', '_')

    internal class Columns {
        var titleIdx = -1
        var urlIdx = -1
        var urlRank = 0
        var thumbIdx = -1
        var durIdx = -1
        val groupIdx = ArrayList<Int>()
        val urlOnly = ArrayList<Int>()   // 只像地址列的兜底（如 embed 列）

        fun recognized(): Boolean = titleIdx >= 0 || urlIdx >= 0
    }

    internal fun mapHeader(cells: List<String>): Columns {
        val c = Columns()
        cells.forEachIndexed { i, raw ->
            val h = normalizeHeader(raw)
            if (h.isEmpty()) return@forEachIndexed
            // 地址列：embed_url 优先，其次 url/link/地址，最后 embed/iframe
            val urlRank = when {
                h == "embed_url" || h == "embedurl" || h == "embed_src" -> 3
                h == "url" || h == "link" || h == "href" || h == "play_url" || h == "playurl" || h == "video_url" ||
                    h == "vod_play_url" || h.contains("play_url") || h.contains("播放地址") || h == "地址" || h == "链接" ||
                    h.contains("url") -> 2
                h == "embed" || h == "embed_code" || h == "iframe" || h == "iframe_code" || h.contains("iframe") -> 1
                else -> 0
            }
            if (urlRank > 0) {
                if (urlRank > c.urlRank) {
                    c.urlRank = urlRank
                    c.urlIdx = i
                }
                return@forEachIndexed
            }
            if (c.titleIdx < 0 && (h == "title" || h == "name" || h == "vod_name" || h == "标题" || h == "名称" ||
                    h == "名字" || h.contains("title") || h.contains("name"))
            ) {
                c.titleIdx = i
                return@forEachIndexed
            }
            if (c.thumbIdx < 0 && (h == "thumb" || h == "thumb_url" || h == "thumbnail" || h == "pic" || h == "pic_url" ||
                    h == "cover" || h == "image" || h == "img" || h == "poster" || h == "封面" || h == "图片" ||
                    h.contains("thumb") || h.contains("cover"))
            ) {
                c.thumbIdx = i
                return@forEachIndexed
            }
            if (c.durIdx < 0 && (h == "duration" || h == "length" || h == "runtime" || h == "time" || h == "时长" ||
                    h.contains("duration"))
            ) {
                c.durIdx = i
                return@forEachIndexed
            }
            if (c.groupIdx.size < 3 && (h == "categories" || h == "category" || h == "tags" || h == "tag" ||
                    h == "group" || h == "group_title" || h == "grp" || h == "分类" || h == "分组" || h == "标签")
            ) {
                c.groupIdx.add(i)
            }
        }
        return c
    }

    /** CSV 一行拆列：支持双引号包裹与引号内分隔符（同 VideoParsers.splitCsvLine） */
    fun splitCsvLine(line: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            if (ch == '"') {
                if (quoted && i + 1 < line.length && line[i + 1] == '"') {
                    sb.append('"')
                    i++
                } else quoted = !quoted
            } else if (ch == sep && !quoted) {
                out.add(sb.toString().trim())
                sb.setLength(0)
            } else sb.append(ch)
            i++
        }
        out.add(sb.toString().trim())
        return out
    }

    internal fun pickSep(head: List<String>): Char {
        val cands = listOf('\u0009', ',', ';', '|')
        return cands.maxByOrNull { c -> head.sumOf { l -> l.count { it == c } } }
            ?.takeIf { c -> head.any { it.contains(c) } } ?: ','
    }

    /** 从一行单元格里解析出标题 / 地址 / 封面 / 时长 / 分组（按表头映射；无表头时按通用规则） */
    internal fun rowFromCells(cells: List<String>, cols: Columns?): VideoLinkRow? {
        val urlRaw: String
        if (cols != null && cols.urlIdx >= 0) {
            urlRaw = cells.getOrNull(cols.urlIdx) ?: ""
        } else if (cols != null && cols.urlOnly.isNotEmpty()) {
            urlRaw = cells.getOrNull(cols.urlOnly[0]) ?: ""
        } else urlRaw = ""

        var url = iframeSrc(urlRaw) ?: urlIn(urlRaw)
        if (url == null && cols == null) {
            // 无表头：先找 iframe，再找任意 http 地址
            for (cellText in cells) {
                val s = iframeSrc(cellText)
                if (s != null) {
                    url = s
                    break
                }
            }
            if (url == null) {
                for (cellText in cells) {
                    val u = urlIn(cellText)
                    if (u != null) {
                        url = u
                        break
                    }
                }
            }
        }
        if (url == null) return null

        var title = ""
        if (cols != null && cols.titleIdx >= 0) {
            title = cleanText(cells.getOrNull(cols.titleIdx) ?: "")
        }
        if (title.isBlank()) {
            for (cellText in cells) {
                if (urlIn(cellText) != null || iframeSrc(cellText) != null) continue
                val t = cleanText(cellText)
                if (t.isNotBlank()) {
                    title = t
                    break
                }
            }
        }
        if (title.isBlank()) title = hostOf(url)

        var thumb = (if (cols != null && cols.thumbIdx >= 0) cells.getOrNull(cols.thumbIdx) else null)
            ?.let { urlIn(it) } ?: ""
        if (thumb.isEmpty() && cols == null) {
            // 无表头（adultembed 这类导出）：封面列没有列名，从同一行里挑第一个像图片的地址
            for (cellText in cells) {
                val u = urlIn(cellText) ?: continue
                if (u != url && looksLikeImageUrl(u)) {
                    thumb = u
                    break
                }
            }
        }
        val dur = (if (cols != null && cols.durIdx >= 0) cells.getOrNull(cols.durIdx) else null)?.trim().orEmpty()
        val groups = if (cols != null) cols.groupIdx.flatMap { i ->
            cleanText(cells.getOrNull(i) ?: "").split('|', ',', '，', ';').map { it.trim() }
        }.filter { it.isNotBlank() }.distinct() else emptyList()
        val group = groups.joinToString(" / ").take(60)
        return VideoLinkRow(title.take(160), url, thumb, dur, group)
    }
}

/**
 * 视频清单流式读取（0.1.108）：CSV / 任意分隔文本（带或不带表头）与 M3U / M3U8。
 * nextBatch(max) 每次最多返回 max 条，内存只看一批 + 去重窗口。
 */
class VideoLinkStream(reader: Reader) {

    private val br: BufferedReader = if (reader is BufferedReader) reader else BufferedReader(reader, 64 * 1024)
    private val m3u: Boolean
    private var sep: Char = ','
    private var cols: VideoLinkParser.Columns? = null
    private var headerChecked = false
    private val pending = ArrayDeque<String>()
    private val seen = HashSet<String>()
    private var total = 0
    private var skipped = 0
    private var done = false
    private var error: String? = null
    // M3U 状态：上一行 #EXTINF 的元数据留给下一行地址
    private var mTitle = ""
    private var mThumb = ""
    private var mGroup = ""

    init {
        val first = readNextLine()
        if (first == null) {
            done = true
            m3u = false
        } else {
            pending.addLast(first)
            m3u = first.startsWith("#EXTM3U", true) || first.startsWith("#EXTINF", true)
        }
    }

    fun close() {
        runCatching { br.close() }
    }

    private fun readNextLine(): String? {
        while (true) {
            val line = if (pending.isNotEmpty()) pending.removeFirst() else (br.readLine() ?: return null)
            val t = line.trim().trimStart('\uFEFF')
            if (t.isNotEmpty()) return t
        }
    }

    fun nextBatch(max: Int): VideoLinkBatch {
        if (done) return VideoLinkBatch(emptyList(), total, skipped, true, error)
        val out = ArrayList<VideoLinkRow>(minOf(max.coerceAtLeast(1), 256))
        try {
            var scanned = 0
            val cap = max.coerceAtLeast(1)
            while (out.size < cap && scanned < 20000) {
                val line = readNextLine()
                if (line == null) {
                    done = true
                    break
                }
                scanned++
                if (m3u) handleM3u(line, out) else handleCsvLine(line, out)
            }
            // 刚好读满一批时探一行判断是否到底（有就放回 pending 下一批先处理）
            if (!done) {
                val nxt = readNextLine()
                if (nxt == null) done = true else pending.addFirst(nxt)
            }
        } catch (e: Exception) {
            error = "读取失败：" + (e.message ?: e.javaClass.simpleName)
            done = true
        }
        return VideoLinkBatch(out, total, skipped, done, error)
    }

    private fun addRow(out: MutableList<VideoLinkRow>, row: VideoLinkRow?) {
        if (row == null) {
            skipped++
            return
        }
        if (seen.size > 100000) seen.clear()
        if (seen.add(row.url.trim())) out.add(row) else skipped++
    }

    private fun handleM3u(line: String, out: MutableList<VideoLinkRow>) {
        if (line.startsWith("#")) {
            if (line.startsWith("#EXTINF", true)) {
                val comma = line.lastIndexOf(',')
                val meta = if (comma >= 0) line.substring(0, comma) else line
                val title = if (comma >= 0) VideoLinkParser.cleanText(line.substring(comma + 1)) else ""
                mTitle = title
                mThumb = Regex("tvg-logo=\"([^\"]+)\"").find(meta)?.groupValues?.get(1).orEmpty()
                mGroup = Regex("group-title=\"([^\"]+)\"").find(meta)?.groupValues?.get(1).orEmpty()
            }
            return
        }
        val url = VideoLinkParser.urlIn(line) ?: return
        total++
        addRow(out, VideoLinkRow(mTitle.ifBlank { VideoLinkParser.hostOf(url) }.take(160), url, mThumb, "", mGroup.take(60)))
        mTitle = ""
        mThumb = ""
        mGroup = ""
    }

    private fun handleCsvLine(line: String, out: MutableList<VideoLinkRow>) {
        if (!headerChecked) {
            headerChecked = true
            sep = VideoLinkParser.pickSep(listOf(line))
            val firstCells = VideoLinkParser.splitCsvLine(line, sep)
            val map = VideoLinkParser.mapHeader(firstCells)
            // 首行有可识别表头且本身不像数据行（没有 URL / iframe）：当表头，不产生条目
            val looksData = firstCells.any { VideoLinkParser.urlIn(it) != null || VideoLinkParser.iframeSrc(it) != null }
            if (map.recognized() && !looksData) {
                cols = map
                return
            }
            cols = null
        }
        val cells = if (line.contains(sep)) VideoLinkParser.splitCsvLine(line, sep) else listOf(line)
        total++
        addRow(out, VideoLinkParser.rowFromCells(cells, cols))
    }
}
