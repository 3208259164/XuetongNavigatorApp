/*
 * 学通导航 - 影视聚合的纯解析函数（0.1.76）
 *
 * 从 VideoSourceStore 抽出来的「字符串/JSON 进、数据类出」逻辑：
 * 不碰 Android API、不碰 OkHttp、不读写 SharedPreferences，所以可以直接进 JVM 单测
 * （app/src/test/.../VideoParsersTest.kt）。VideoSourceStore 里同名方法都改成转调这里，
 * 行为与之前完全一致。
 */

package com.yunx.app.data.video

import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.Reader
import java.io.StringReader

/** 订阅文本解析结果：entries 为去重后的源；skipped 是跳过条数（爬虫源、非 http、重复等）；total 为原始条数；
 *  kind 为 warehouse 表示这是 TVBox 多仓（entries 里每条是仓库地址，需要再展开一层），sites 表示已经是采集接口 */
data class SubParseResult(
    val entries: List<SubEntry>,
    val skipped: Int,
    val total: Int,
    val kind: String = "sites",
    /** 条目数超过 MAX_SUB_ENTRIES，只保留了前 2 万条 */
    val truncated: Boolean = false,
    /** 解析中断原因（文件截断或 JSON 语法错误），没出错为 null */
    val error: String? = null
)

object VideoParsers {

    /** 去 HTML 标签与常见实体，按字数截断 */
    fun plainText(raw: String, max: Int): String {
        if (raw.isBlank()) return ""
        val t = raw.replace(Regex("<[^>]+>"), " ")
            .replace("&nbsp;", " ").replace("&amp;", "&").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&lt;", "<").replace("&gt;", ">")
            .replace(Regex("\\s+"), " ").trim()
        return if (t.length > max) t.take(max) + "…" else t
    }

    /** 把 MacCMS 的 vod 条目（search/list/detail 返回都是同一形态）转成 VideoItem */
    fun parseItem(source: VideoSource, o: JSONObject): VideoItem {
        val id = o.optString("vod_id").ifBlank { o.optString("id") }
        val playUrl = o.optString("vod_play_url")
        val froms = o.optString("vod_play_from").split("$$$")
        val groups = if (playUrl.isBlank()) emptyList() else playUrl.split("$$$")
        val lines = groups.mapIndexed { i, g ->
            val nm = froms.getOrNull(i)?.trim().orEmpty().ifBlank { "线路${i + 1}" }
            PlayLine(nm, parseEpisodes(g))
        }.filter { it.episodes.isNotEmpty() }
        return VideoItem(
            sourceId = source.id,
            sourceName = source.name,
            id = id,
            name = o.optString("vod_name"),
            pic = o.optString("vod_pic"),
            remarks = o.optString("vod_remarks"),
            year = o.optString("vod_year"),
            typeName = o.optString("type_name"),
            score = o.optString("vod_score").let { v -> if (v == "0.0" || v == "0") "" else v },
            content = plainText(o.optString("vod_content"), 400),
            actor = plainText(o.optString("vod_actor"), 80),
            lines = lines
        )
    }

    /** 单组播放串形如 "第1集$https://x/a.m3u8#第2集$https://x/b.m3u8" */
    fun parseEpisodes(group: String): List<Episode> {
        if (group.isBlank()) return emptyList()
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

    fun findApiInText(text: String): String? {
        val m = Regex("https?://[^\\s，,、;；\"'<>\\\\]+").find(text) ?: return null
        return m.groupValues[0].trim().trimEnd(')', '）', '.', '。')
    }

    /** 批量粘贴解析：支持每行「名称,地址」「名称 地址」「地址」，也支持整段 JSON */
    fun parseSourceLines(text: String): List<SubEntry> {
        val t = text.trim()
        if (t.isEmpty()) return emptyList()
        if (t.startsWith("[") || t.startsWith("{")) {
            val fromJson = parseSubscriptionJson(t) ?: emptyList()
            if (fromJson.isNotEmpty()) return fromJson
        }
        val out = ArrayList<SubEntry>()
        t.split('\n', '；', ';').forEach { rawLine ->
            val line = rawLine.trim().trimStart('-', '·', '*', ' ', '\t')
            if (line.isEmpty() || line.startsWith("#")) return@forEach
            val api = findApiInText(line) ?: return@forEach
            val name = line.replace(api, "").trim().trim('|', ':', '：', '-', ' ', '，', ',', '、').trim()
            out.add(SubEntry(name, api, true))
        }
        return out
    }

    /** 解析订阅 JSON：{"sources":[{"name":"x","api":"https://..."}]} 或直接数组（元素可为对象或字符串） */
    fun parseSubscriptionJson(raw: String): List<SubEntry>? {
        return runCatching {
            val arr = if (raw.trimStart().startsWith("[")) JSONArray(raw) else JSONObject(raw).optJSONArray("sources") ?: JSONArray()
            (0 until arr.length()).mapNotNull { i ->
                val item = arr.opt(i)
                val name: String
                val api: String
                var on = true
                when (item) {
                    is JSONObject -> {
                        name = item.optString("name").trim()
                        api = item.optString("api").ifBlank { item.optString("url") }.trim()
                        on = if (item.has("on")) item.optBoolean("on", true) else item.optBoolean("enabled", true)
                    }
                    is String -> {
                        name = ""
                        api = item.trim()
                    }
                    else -> return@mapNotNull null
                }
                if (api.isBlank()) return@mapNotNull null
                val m = Regex("https?://[^\\s\"']+").find(api)?.groupValues?.get(0) ?: return@mapNotNull null
                SubEntry(name, m, on)
            }
        }.getOrNull()
    }

    /** 归一化接口地址用于查重 */
    fun keyOf(api: String): String = api.trim().trimEnd('/').lowercase()

    /** 把接口地址与参数拼起来，兼容已经带 ? 的地址 */
    fun buildUrl(api: String, params: String): String {
        val base = api.trim()
        val sep = if (base.contains("?")) "&" else "?"
        return base + sep + params
    }

    /** 观看记忆的键：片名去掉标点空白后小写 */
    fun nameKey(name: String): String = name.filter { it.isLetterOrDigit() }.lowercase()

    /** 按历史耗时排序：快源在前，没记录的按 6000ms 算；原顺序保持不变（sortedWith 稳定） */
    fun sortByHealth(sources: List<VideoSource>, health: Map<String, Long>): List<VideoSource> =
        sources.sortedBy { health[it.id] ?: 6000L }

    // ------------------------------------------------------------ 0.1.98 统一订阅解析 --

    private val URL_RE = Regex("https?://[^\\s\"',;]+")

    private fun urlIn(text: String): String? =
        URL_RE.find(text)?.groupValues?.get(0)?.trim()?.trimEnd('.', ')', '）', '，', ',')?.takeIf { it.length > 8 }

    /** 拆一行 CSV：支持双引号包裹与引号内分隔符 */
    fun splitCsvLine(line: String, sep: Char): List<String> {
        val out = ArrayList<String>()
        val sb = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val c = line[i]
            if (c == '"') {
                if (quoted && i + 1 < line.length && line[i + 1] == '"') {
                    sb.append('"')
                    i++
                } else {
                    quoted = !quoted
                }
            } else if (c == sep && !quoted) {
                out.add(sb.toString().trim())
                sb.setLength(0)
            } else {
                sb.append(c)
            }
            i++
        }
        out.add(sb.toString().trim())
        return out
    }

    /** 逐行版 CSV/地址清单（内存只和结果条数有关）：表头识别、分隔符探测、引号拆分规则与原实现一致 */
    private fun parseCsvOrLinesSeq(lines: Sequence<String>): SubParseResult {
        val it = lines.iterator()
        val head = ArrayList<String>()
        while (it.hasNext() && head.size < 5) head.add(it.next())
        if (head.isEmpty()) return SubParseResult(emptyList(), 0, 0)
        val sep: Char = listOf('\t', ';', ',').maxByOrNull { c -> head.sumOf { l -> l.count { ch -> ch == c } } }
            ?.takeIf { c -> head.any { it.contains(c) } } ?: ','
        var nameIdx = -1
        var urlIdx = -1
        var headerChecked = false
        val out = ArrayList<SubEntry>()
        val seen = HashSet<String>()
        var skipped = 0
        var total = 0
        var truncated = false
        fun handle(line: String) {
            val cells = if (line.contains(sep)) splitCsvLine(line, sep) else listOf(line)
            if (!headerChecked) {
                headerChecked = true
                if (urlIn(cells.joinToString(" ")) == null) {
                    cells.forEachIndexed { i, h ->
                        val lh = h.lowercase()
                        if (urlIdx < 0 && (lh.contains("url") || lh.contains("api") || lh.contains("地址") ||
                                lh.contains("接口") || lh.contains("link") || lh.contains("链接") || lh.contains("address"))
                        ) urlIdx = i
                        if (nameIdx < 0 && (lh.contains("name") || lh.contains("名称") || lh.contains("标题") ||
                                lh.contains("title") || lh.contains("名字"))
                        ) nameIdx = i
                    }
                    return
                }
            }
            total++
            val url = cells.firstNotNullOfOrNull { urlIn(it) }
            if (url == null) {
                skipped++
                return
            }
            var nm = (if (nameIdx >= 0) cells.getOrNull(nameIdx)?.takeIf { urlIn(it) == null } else null)
                ?: cells.firstOrNull { urlIn(it) == null && it.isNotBlank() }
                ?: ""
            if (nm.isBlank() && cells.size == 1) {
                // 「名称 地址」写在同一行的单格：把地址去掉剩下的就是名称
                nm = cells[0].replace(url, "").trim().trim(',', ';', '|', ':', '：', '-', '—', ' ', '\t')
            }
            val e = SubEntry(nm.trim(), url, true)
            if (seen.add(keyOf(e.api))) out.add(e) else skipped++
        }
        head.forEach { handle(it) }
        while (it.hasNext()) {
            if (out.size >= MAX_SUB_ENTRIES) {
                truncated = true
                break
            }
            handle(it.next())
        }
        // 没有任何名称（纯 URL 列表）→ 多半是仓库地址清单，界面上按多仓展开
        val kind = if (out.isNotEmpty() && out.all { it.name.isBlank() }) "warehouse" else "sites"
        return SubParseResult(out, skipped, total, kind, truncated)
    }

    // ------------------------------------------------------------ 0.1.103 大文件流式解析 --

    private const val PEEK_LIMIT = 64 * 1024

    /** 一次解析最多保留的条目数：超大清单只保留前 2 万条，避免预览页与勾选集合无限膨胀 */
    const val MAX_SUB_ENTRIES = 20000

    private class JsonScan {
        val out = ArrayList<SubEntry>()
        val seen = HashSet<String>()
        var total = 0
        var skipped = 0
        var apiFieldCount = 0
        var urlOnlyCount = 0
        var truncated = false
        fun reset() {
            out.clear()
            seen.clear()
            total = 0
            skipped = 0
            apiFieldCount = 0
            urlOnlyCount = 0
            truncated = false
        }
    }

    private class JsonSiteFields {
        var api: String? = null
        var url: String? = null
        var address: String? = null
        var link: String? = null
        var name: String? = null
        var title: String? = null
        var key: String? = null
        var type: String? = null
        var on: Boolean? = null
        var enabled: Boolean? = null
        var hasApi = false
        var hasUrl = false
    }

    private fun readStringish(jr: JsonReader): String? = when (jr.peek()) {
        JsonToken.STRING, JsonToken.NUMBER -> jr.nextString()
        JsonToken.BOOLEAN -> jr.nextBoolean().toString()
        JsonToken.NULL -> {
            jr.nextNull()
            null
        }
        else -> {
            jr.skipValue()
            null
        }
    }

    private fun readBoolish(jr: JsonReader): Boolean? = when (jr.peek()) {
        JsonToken.BOOLEAN -> jr.nextBoolean()
        JsonToken.STRING -> jr.nextString().trim().let { it == "1" || it.equals("true", true) }
        JsonToken.NUMBER -> jr.nextString() != "0"
        else -> {
            jr.skipValue()
            null
        }
    }

    private fun readSiteFields(jr: JsonReader): JsonSiteFields {
        val f = JsonSiteFields()
        jr.beginObject()
        while (jr.hasNext()) {
            when (jr.nextName()) {
                "api" -> {
                    f.hasApi = true
                    f.api = readStringish(jr)
                }
                "url" -> {
                    f.hasUrl = true
                    f.url = readStringish(jr)
                }
                "address" -> f.address = readStringish(jr)
                "link" -> f.link = readStringish(jr)
                "name" -> f.name = readStringish(jr)
                "title" -> f.title = readStringish(jr)
                "key" -> f.key = readStringish(jr)
                "type" -> f.type = readStringish(jr)
                "on" -> f.on = readBoolish(jr)
                "enabled" -> f.enabled = readBoolish(jr)
                else -> jr.skipValue()
            }
        }
        jr.endObject()
        return f
    }

    /** 与原来的 org.json 版本同口径：TVBox sites 风格（带 type 或 key）只收 type 为 0/1/xml/json 的 http 接口 */
    private fun entryFromFields(f: JsonSiteFields): SubEntry? {
        val hasTvboxShape = f.type != null || f.key != null
        val type = (f.type ?: "").trim()
        val apiRaw = (f.api ?: "").trim()
        if (hasTvboxShape) {
            if (!apiRaw.startsWith("http", true)) return null
            if (type.isNotEmpty() && type != "0" && type != "1" && type != "xml" && type != "json") return null
        }
        val api = apiRaw.ifBlank { f.url ?: "" }.ifBlank { f.address ?: "" }.ifBlank { f.link ?: "" }.trim()
        if (api.isEmpty()) return null
        val m = urlIn(api) ?: return null
        val name = (f.name ?: "").trim().ifBlank { (f.title ?: "").trim() }.ifBlank { (f.key ?: "").trim() }
        val on = f.on ?: f.enabled ?: true
        return SubEntry(name, m, on)
    }

    private fun addScanned(acc: JsonScan, e: SubEntry?) {
        if (e == null) {
            acc.skipped++
            return
        }
        if (acc.seen.add(keyOf(e.api))) acc.out.add(e) else acc.skipped++
    }

    private fun finishJsonKind(acc: JsonScan): String =
        if (acc.apiFieldCount == 0 && acc.urlOnlyCount > 0) "warehouse" else "sites"

    /** 逐条读数组：对象只读需要的字段（其余 skipValue），字符串当地址，达到上限就停 */
    private fun scanJsonArray(jr: JsonReader, acc: JsonScan) {
        jr.beginArray()
        while (jr.hasNext()) {
            if (acc.out.size >= MAX_SUB_ENTRIES) {
                acc.truncated = true
                return
            }
            when (jr.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val f = readSiteFields(jr)
                    acc.total++
                    if (f.hasApi) acc.apiFieldCount++ else if (f.hasUrl) acc.urlOnlyCount++
                    addScanned(acc, entryFromFields(f))
                }
                JsonToken.STRING -> {
                    acc.total++
                    addScanned(acc, urlIn(jr.nextString())?.let { SubEntry("", it, true) })
                }
                JsonToken.NULL -> {
                    jr.nextNull()
                    acc.total++
                    acc.skipped++
                }
                else -> {
                    jr.skipValue()
                    acc.total++
                    acc.skipped++
                }
            }
        }
        jr.endArray()
    }

    /** 顶层对象：在 urls / sources / sites / list 里取优先级最高的数组（urls 仓库清单优先） */
    private fun scanJsonObject(jr: JsonReader, acc: JsonScan): String? {
        var kind: String? = null
        var bestRank = Int.MAX_VALUE
        jr.beginObject()
        while (jr.hasNext()) {
            val name = jr.nextName()
            val rank = when (name) {
                "urls" -> 0
                "sources" -> 1
                "sites" -> 2
                "list" -> 3
                else -> -1
            }
            if (rank in 0 until bestRank && jr.peek() == JsonToken.BEGIN_ARRAY) {
                acc.reset()
                scanJsonArray(jr, acc)
                bestRank = rank
                kind = if (rank == 0) "warehouse" else finishJsonKind(acc)
            } else {
                jr.skipValue()
            }
        }
        jr.endObject()
        return kind
    }

    private fun parseJsonStream(br: BufferedReader): SubParseResult {
        val jr = JsonReader(br)
        jr.isLenient = true
        val acc = JsonScan()
        var kind = "sites"
        var err: String? = null
        try {
            when (jr.peek()) {
                JsonToken.BEGIN_ARRAY -> {
                    scanJsonArray(jr, acc)
                    kind = finishJsonKind(acc)
                }
                JsonToken.BEGIN_OBJECT -> kind = scanJsonObject(jr, acc) ?: "sites"
                else -> {}
            }
        } catch (e: Exception) {
            // 文件被截断或尾部语法出错：保留已读到的部分，把原因带出去让界面提示
            err = "JSON 格式不完整（" + (e.message ?: e.javaClass.simpleName) + "），已保留读到的 " + acc.out.size + " 条"
        }
        return SubParseResult(acc.out, acc.skipped, acc.total, kind, acc.truncated, err)
    }

    private fun parseLinesStream(br: BufferedReader): SubParseResult {
        val lines = generateSequence { br.readLine() }
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("#") }
        return parseCsvOrLinesSeq(lines)
    }

    /**
     * 统一订阅解析（纯文本入口：剪贴板、粘贴框用）；内部同样走流式实现
     */
    fun parseSubscription(raw: String): SubParseResult = parseSubscription(StringReader(raw))

    /**
     * 统一订阅解析（流式，文件/大流用；0.1.103）：
     *   JSON 数组 / {sources:[...]} / {urls:[...]} / {sites:[...]}（TVBox，跳过爬虫站点）/ {list:[...]}
     *   CSV（名称,接口地址[,类型]，可带表头，也行尾分号或制表符分隔）
     *   每行一个接口地址，或 名称,地址 / 名称 地址
     *
     * 不把整个输入读成 String：JSON 用 Gson 的 JsonReader 逐条读（不建整棵对象树，ext 之类大字段直接 skipValue），
     * 文本按行读；内存只和结果条数有关，与文件大小无关。
     */
    fun parseSubscription(reader: Reader): SubParseResult {
        val br = if (reader is BufferedReader) reader else BufferedReader(reader, 64 * 1024)
        br.mark(PEEK_LIMIT)
        var c = br.read()
        while (c == 0xFEFF || c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code) c = br.read()
        br.reset()
        if (c < 0) return SubParseResult(emptyList(), 0, 0)
        return if (c == '['.code || c == '{'.code) parseJsonStream(br) else parseLinesStream(br)
    }

    // ------------------------------------------------------------ 0.1.100 XML 采集接口兼容 --

    private fun firstChildText(el: org.w3c.dom.Element?, tag: String): String {
        if (el == null) return ""
        val list = el.getElementsByTagName(tag)
        if (list.length == 0) return ""
        return (list.item(0)?.textContent ?: "").trim()
    }

    /**
     * 苹果CMS XML 格式（?at=xml）转成与 JSON 接口相同的 {"list":[{...}]} 结构：
     *   <rss><list page="1" pagecount="9"><video><id>..</id><name>..</name><pic>..</pic><type>..</type>
     *   <year>..</year><note>..</note><des>..</des><actor>..</actor>
     *   <dl><dd flag="m3u8"><![CDATA[第1集$url#第2集$url]]></dd></dl></video></list></rss>
     * 解析失败返回 null。
     */
    fun xmlToJson(xml: String): JSONObject? = runCatching {
        val t = xml.trim()
        if (!t.startsWith("<")) return@runCatching null
        val f: javax.xml.parsers.DocumentBuilderFactory = javax.xml.parsers.DocumentBuilderFactory.newInstance()
        runCatching { f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true) }
        runCatching { f.isExpandEntityReferences = false }
        val db = f.newDocumentBuilder()
        val doc = db.parse(org.xml.sax.InputSource(java.io.StringReader(t)))
        val root = doc.documentElement ?: return@runCatching null
        val videos = root.getElementsByTagName("video")
        val list = JSONArray()
        for (i in 0 until videos.length) {
            val v = videos.item(i) as? org.w3c.dom.Element ?: continue
            val o = JSONObject()
            o.put("vod_id", firstChildText(v, "id"))
            o.put("vod_name", firstChildText(v, "name"))
            o.put("vod_pic", firstChildText(v, "pic"))
            o.put("type_name", firstChildText(v, "type"))
            o.put("vod_year", firstChildText(v, "year"))
            o.put("vod_remarks", firstChildText(v, "note"))
            o.put("vod_content", firstChildText(v, "des"))
            o.put("vod_actor", firstChildText(v, "actor"))
            val dds = v.getElementsByTagName("dd")
            val froms = ArrayList<String>()
            val groups = ArrayList<String>()
            for (k in 0 until dds.length) {
                val dd = dds.item(k) as? org.w3c.dom.Element ?: continue
                val flag = dd.getAttribute("flag").trim().ifBlank { "线路" + (froms.size + 1) }
                val body = (dd.textContent ?: "").trim()
                if (body.contains("$")) {
                    froms.add(flag)
                    groups.add(body)
                }
            }
            o.put("vod_play_from", froms.joinToString("$$$"))
            o.put("vod_play_url", groups.joinToString("$$$"))
            list.put(o)
        }
        val out = JSONObject()
        out.put("list", list)
        runCatching {
            val pageEls = root.getElementsByTagName("list")
            val pageEl = if (pageEls.length > 0) pageEls.item(0) as? org.w3c.dom.Element else null
            if (pageEl != null) {
                pageEl.getAttribute("page").toIntOrNull()?.let { out.put("page", it) }
                pageEl.getAttribute("pagecount").toIntOrNull()?.let { out.put("pagecount", it) }
            }
        }
        out
    }.getOrNull()
}
