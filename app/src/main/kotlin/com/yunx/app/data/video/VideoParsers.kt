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
 *  kind 为 warehouse 表示这是 TVBox 多仓（entries 里每条是仓库地址，需要再展开一层），sites 表示已经是采集接口；
 *  error 为解析中断原因；done=false 表示后面还有内容没读完（配合 VideoParsers.SubStreamSession 分批读取） */
data class SubParseResult(
    val entries: List<SubEntry>,
    val skipped: Int,
    val total: Int,
    val kind: String = "sites",
    val error: String? = null,
    val done: Boolean = true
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

    // ------------------------------------------------------------ 0.1.104 分批流式解析 --

    /** 一批流式读取结果：entries 为本批新增，total / skipped 为累计，kind 同 SubParseResult，done 表示输入已读完 */
    class SubBatch(
        val entries: List<SubEntry>,
        val total: Int,
        val skipped: Int,
        val kind: String,
        val done: Boolean,
        val error: String? = null
    )

    private const val PEEK_LIMIT = 64 * 1024

    /** 跨批去重集合上限：超了就清空（近似去重），内存不随超大文件增长 */
    private const val SEEN_CAP = 100000

    /** 每批最多扫多少行（全是无效行时也能把控制权交回界面） */
    private const val MAX_LINES_PER_BATCH = 20000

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

    /**
     * 分批流式解析会话（0.1.104）：取代「解析到 2 万条就截断」。
     * 调用方每次 nextBatch(max) 拉一批，内存只看一批的大小 + 去重窗口，200MB 的 CSV 也能一直读到底。
     *   - JSON（顶层数组，或顶层对象里的 urls / sources / sites / list 数组）：Gson JsonReader 逐条读，可停在任意元素之间；
     *   - 文本 / CSV：逐行读，表头与分隔符在第一批前探测一次；
     *   - 顶层对象只取第一个出现的候选数组（读完即结束，不再扫后面的大字段）。
     */
    class SubStreamSession(reader: Reader) {
        private val br: BufferedReader = if (reader is BufferedReader) reader else BufferedReader(reader, 64 * 1024)
        private val mode: Int
        private val jr: JsonReader?
        private var topArray = false
        private val seen = HashSet<String>()
        private var total = 0
        private var skipped = 0
        private var done = false
        private var error: String? = null
        private var entryCount = 0
        private var namedCount = 0
        // JSON 状态
        private var jsonArrayOpen = false
        private var objStarted = false
        private var apiFieldCount = 0
        private var urlOnlyCount = 0
        private var forceWarehouse = false
        // 文本状态
        private val pending = ArrayDeque<String>()
        private var sep = ','
        private var nameIdx = -1
        private var urlIdx = -1
        private var headerChecked = false

        init {
            br.mark(PEEK_LIMIT)
            var c = br.read()
            while (c == 0xFEFF || c == ' '.code || c == '\t'.code || c == '\r'.code || c == '\n'.code) c = br.read()
            br.reset()
            if (c < 0) {
                mode = MODE_EMPTY
                jr = null
                done = true
            } else if (c == '['.code || c == '{'.code) {
                mode = MODE_JSON
                val r = JsonReader(br)
                r.isLenient = true
                jr = r
                topArray = c == '['.code
            } else {
                mode = MODE_LINES
                jr = null
                initLines()
            }
        }

        fun close() {
            runCatching { br.close() }
        }

        /** 拉取下一批（最多 max 条），done=true 表示后面没有了 */
        fun nextBatch(max: Int): SubBatch {
            if (done) return SubBatch(emptyList(), total, skipped, kindNow(), true, error)
            return when (mode) {
                MODE_EMPTY -> {
                    done = true
                    SubBatch(emptyList(), total, skipped, kindNow(), true, error)
                }
                MODE_LINES -> nextLines(max.coerceAtLeast(1))
                else -> if (topArray) nextJsonArray(max.coerceAtLeast(1)) else nextJsonObject(max.coerceAtLeast(1))
            }
        }

        private fun kindNow(): String {
            val rough = when (mode) {
                MODE_JSON -> apiFieldCount == 0 && urlOnlyCount > 0
                else -> entryCount > 0 && namedCount == 0
            }
            return if (forceWarehouse || rough) "warehouse" else "sites"
        }

        private fun addScanned(out: MutableList<SubEntry>, e: SubEntry?) {
            if (e == null) {
                skipped++
                return
            }
            if (seen.size > SEEN_CAP) seen.clear()
            if (seen.add(keyOf(e.api))) {
                out.add(e)
                entryCount++
                if (e.name.isNotBlank()) namedCount++
            } else skipped++
        }

        private fun jsonErr(e: Exception): String =
            "JSON 格式不完整（" + (e.message ?: e.javaClass.simpleName) + "），已读到 " + total + " 条"

        private fun readOneJsonItem(r: JsonReader, out: MutableList<SubEntry>) {
            when (r.peek()) {
                JsonToken.BEGIN_OBJECT -> {
                    val f = readSiteFields(r)
                    total++
                    if (f.hasApi) apiFieldCount++ else if (f.hasUrl) urlOnlyCount++
                    addScanned(out, entryFromFields(f))
                }
                JsonToken.STRING -> {
                    total++
                    addScanned(out, urlIn(r.nextString())?.let { SubEntry("", it, true) })
                }
                JsonToken.NULL -> {
                    r.nextNull()
                    total++
                    skipped++
                }
                else -> {
                    r.skipValue()
                    total++
                    skipped++
                }
            }
        }

        private fun nextJsonArray(max: Int): SubBatch {
            val out = ArrayList<SubEntry>()
            val r = jr
            if (r == null) {
                done = true
                return SubBatch(emptyList(), total, skipped, kindNow(), true, error)
            }
            try {
                if (!jsonArrayOpen) {
                    r.beginArray()
                    jsonArrayOpen = true
                }
                while (out.size < max && r.hasNext()) readOneJsonItem(r, out)
                if (!r.hasNext()) {
                    r.endArray()
                    jsonArrayOpen = false
                    done = true
                }
            } catch (e: Exception) {
                error = jsonErr(e)
                done = true
            }
            return SubBatch(out, total, skipped, kindNow(), done, error)
        }

        private fun nextJsonObject(max: Int): SubBatch {
            val out = ArrayList<SubEntry>()
            val r = jr
            if (r == null) {
                done = true
                return SubBatch(emptyList(), total, skipped, kindNow(), true, error)
            }
            try {
                if (!objStarted) {
                    r.beginObject()
                    objStarted = true
                }
                while (out.size < max) {
                    if (jsonArrayOpen) {
                        while (out.size < max && r.hasNext()) readOneJsonItem(r, out)
                        if (!r.hasNext()) {
                            r.endArray()
                            jsonArrayOpen = false
                            done = true
                            break
                        }
                        continue
                    }
                    if (!r.hasNext()) {
                        r.endObject()
                        done = true
                        break
                    }
                    val name = r.nextName()
                    val rank = when (name) {
                        "urls" -> 0
                        "sources" -> 1
                        "sites" -> 2
                        "list" -> 3
                        else -> -1
                    }
                    if (rank >= 0 && r.peek() == JsonToken.BEGIN_ARRAY) {
                        // 以第一个出现的候选数组为准，计数清零重来
                        total = 0
                        skipped = 0
                        apiFieldCount = 0
                        urlOnlyCount = 0
                        entryCount = 0
                        namedCount = 0
                        seen.clear()
                        forceWarehouse = rank == 0
                        r.beginArray()
                        jsonArrayOpen = true
                    } else {
                        r.skipValue()
                    }
                }
            } catch (e: Exception) {
                error = jsonErr(e)
                done = true
            }
            return SubBatch(out, total, skipped, kindNow(), done, error)
        }

        // ---------------- 文本 / CSV ----------------

        private fun initLines() {
            val head = ArrayList<String>()
            while (head.size < 5) {
                val line = readNextLine() ?: break
                head.add(line)
            }
            if (head.isNotEmpty()) {
                sep = listOf('\t', ';', ',').maxByOrNull { c -> head.sumOf { l -> l.count { ch -> ch == c } } }
                    ?.takeIf { c -> head.any { it.contains(c) } } ?: ','
                head.forEach { pending.addLast(it) }
            }
        }

        private fun readNextLine(): String? {
            while (true) {
                val line = if (pending.isNotEmpty()) pending.removeFirst() else (br.readLine() ?: return null)
                val t = line.trim()
                if (t.isNotEmpty() && !t.startsWith("#")) return t
            }
        }

        private fun nextLines(max: Int): SubBatch {
            val out = ArrayList<SubEntry>()
            try {
                var scanned = 0
                while (out.size < max && scanned < MAX_LINES_PER_BATCH) {
                    val line = readNextLine()
                    if (line == null) {
                        done = true
                        break
                    }
                    scanned++
                    handleLine(line, out)
                }
                if (!done && (out.size >= max || scanned >= MAX_LINES_PER_BATCH)) {
                    // 预读一行判断是否到底，有就放回 pending 下一批先处理
                    val nxt = readNextLine()
                    if (nxt == null) done = true else pending.addFirst(nxt)
                }
            } catch (e: Exception) {
                error = "文本读取失败（" + (e.message ?: e.javaClass.simpleName) + "）"
                done = true
            }
            return SubBatch(out, total, skipped, kindNow(), done, error)
        }

        private fun handleLine(line: String, out: MutableList<SubEntry>) {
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
            addScanned(out, e)
        }

        private companion object {
            const val MODE_EMPTY = 0
            const val MODE_JSON = 1
            const val MODE_LINES = 2
        }
    }

    /**
     * 统一订阅解析（纯文本入口：剪贴板、粘贴框、小订阅用）；内部同样走流式实现，一次读完全部
     */
    fun parseSubscription(raw: String): SubParseResult = parseSubscription(StringReader(raw))

    /**
     * 统一订阅解析（流式，一次读完）：语义与之前一致，但不再有 2 万条截断；
     * 大文件请改用 [SubStreamSession] 分批拉取，别用这个一次性接口。
     */
    fun parseSubscription(reader: Reader): SubParseResult {
        val session = SubStreamSession(reader)
        val all = ArrayList<SubEntry>()
        var total = 0
        var skipped = 0
        var kind = "sites"
        var error: String? = null
        while (true) {
            val b = session.nextBatch(4000)
            if (b.entries.isNotEmpty()) all.addAll(b.entries)
            total = b.total
            skipped = b.skipped
            kind = b.kind
            error = b.error
            if (b.done) break
        }
        return SubParseResult(all, skipped, total, kind, error)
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
