/*
 * 学通导航 - 影视聚合的纯解析函数（0.1.76）
 *
 * 从 VideoSourceStore 抽出来的「字符串/JSON 进、数据类出」逻辑：
 * 不碰 Android API、不碰 OkHttp、不读写 SharedPreferences，所以可以直接进 JVM 单测
 * （app/src/test/.../VideoParsersTest.kt）。VideoSourceStore 里同名方法都改成转调这里，
 * 行为与之前完全一致。
 */

package com.yunx.app.data.video

import org.json.JSONArray
import org.json.JSONObject

/** 订阅文本解析结果：entries 为去重后的源；skipped 是跳过条数（爬虫源、非 http、重复等）；total 为原始条数；
 *  kind 为 warehouse 表示这是 TVBox 多仓（entries 里每条是仓库地址，需要再展开一层），sites 表示已经是采集接口 */
data class SubParseResult(val entries: List<SubEntry>, val skipped: Int, val total: Int, val kind: String = "sites")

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

    private fun entryFromJsonObject(item: JSONObject): SubEntry? {
        val hasTvboxShape = item.has("type") || item.has("key")
        val type = item.optString("type").trim()
        val apiRaw = item.optString("api").trim()
        if (hasTvboxShape) {
            // TVBox sites 风格：type 0/xml、1/json 可直接调用；3 爬虫 jar、4 远程脚本、2 python 等跳过
            if (!apiRaw.startsWith("http", true)) return null
            if (type.isNotEmpty() && type != "0" && type != "1" && type != "xml" && type != "json") return null
        }
        val api = apiRaw
            .ifBlank { item.optString("url") }
            .ifBlank { item.optString("address") }
            .ifBlank { item.optString("link") }
            .trim()
        if (api.isBlank()) return null
        val m = urlIn(api) ?: return null
        val name = item.optString("name").trim()
            .ifBlank { item.optString("title").trim() }
            .ifBlank { item.optString("key").trim() }
        val on = if (item.has("on")) item.optBoolean("on", true) else item.optBoolean("enabled", true)
        return SubEntry(name, m, on)
    }

    private fun parseSubscriptionJsonAny(raw: String): SubParseResult? = runCatching {
        var jsonKind = "sites"
        val arr: JSONArray = if (raw.trimStart().startsWith("[")) JSONArray(raw) else {
            val o = JSONObject(raw)
            val urls = o.optJSONArray("urls")
            if (urls != null) jsonKind = "warehouse"
            urls
                ?: o.optJSONArray("sources")
                ?: o.optJSONArray("sites")
                ?: o.optJSONArray("list")
                ?: return@runCatching null
        }
        val total = arr.length()
        var skipped = 0
        var apiFieldCount = 0
        var urlOnlyCount = 0
        val out = ArrayList<SubEntry>()
        val seen = HashSet<String>()
        for (i in 0 until total) {
            val item = arr.opt(i)
            if (item is JSONObject) {
                if (item.has("api")) apiFieldCount++ else if (item.has("url")) urlOnlyCount++
            }
            val e: SubEntry? = when (item) {
                is JSONObject -> entryFromJsonObject(item)
                is String -> urlIn(item)?.let { SubEntry("", it, true) }
                else -> null
            }
            if (e == null) {
                skipped++
                continue
            }
            if (seen.add(keyOf(e.api))) out.add(e) else skipped++
        }
        // 顶层是数组、每条只有 url 没有 api：按 TVBox 多仓清单看待
        if (jsonKind == "sites" && apiFieldCount == 0 && urlOnlyCount > 0) jsonKind = "warehouse"
        SubParseResult(out, skipped, total, jsonKind)
    }.getOrNull()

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

    private fun parseCsvOrLines(t: String): SubParseResult {
        val lines = t.split('\n').map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        if (lines.isEmpty()) return SubParseResult(emptyList(), 0, 0)
        val sep: Char = listOf('\t', ';', ',').maxByOrNull { c -> lines.take(5).sumOf { l -> l.count { it == c } } }
            ?.takeIf { c -> lines.take(5).any { it.contains(c) } } ?: ','
        val rows = lines.map { if (it.contains(sep)) splitCsvLine(it, sep) else listOf(it) }
        var header: List<String>? = null
        var start = 0
        if (urlIn(rows[0].joinToString(" ")) == null) {
            header = rows[0]
            start = 1
        }
        var nameIdx = -1
        var urlIdx = -1
        header?.forEachIndexed { i, h ->
            val lh = h.lowercase()
            if (urlIdx < 0 && (lh.contains("url") || lh.contains("api") || lh.contains("地址") ||
                    lh.contains("接口") || lh.contains("link") || lh.contains("链接") || lh.contains("address"))
            ) urlIdx = i
            if (nameIdx < 0 && (lh.contains("name") || lh.contains("名称") || lh.contains("标题") ||
                    lh.contains("title") || lh.contains("名字"))
            ) nameIdx = i
        }
        val out = ArrayList<SubEntry>()
        val seen = HashSet<String>()
        var skipped = 0
        var total = 0
        for (ri in start until rows.size) {
            val cells = rows[ri]
            total++
            val url = cells.firstNotNullOfOrNull { urlIn(it) }
            if (url == null) {
                skipped++
                continue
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
        // 没有任何名称（纯 URL 列表）→ 多半是仓库地址清单，界面上按多仓展开
        val kind = if (out.isNotEmpty() && out.all { it.name.isBlank() }) "warehouse" else "sites"
        return SubParseResult(out, skipped, total, kind)
    }

    /**
     * 统一订阅解析：
     *   JSON 数组 / {sources:[...]} / {urls:[{url,name}]} / TVBox {sites:[{key,name,api,type}]}（跳过爬虫站点）
     *   CSV（名称,接口地址[,类型]，可带表头，也行尾分号或制表符分隔）
     *   每行一个接口地址，或 名称,地址 / 名称 地址
     */
    fun parseSubscription(raw: String): SubParseResult {
        val t = raw.trim().removePrefix("\uFEFF").trim()
        if (t.isEmpty()) return SubParseResult(emptyList(), 0, 0)
        if (t.startsWith("[") || t.startsWith("{")) {
            val j = parseSubscriptionJsonAny(t)
            if (j != null) return j
        }
        return parseCsvOrLines(t)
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
