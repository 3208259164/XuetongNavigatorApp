/*
 * 学通导航 - 平台源适配器（0.1.88）
 *
 * 插件商店不再只靠自建清单：直接接成熟平台的公开目录与搜索。
 *  - GreasyFork：公开只读 JSON API（scripts.json?q=&page=&sort=，scripts/by-site/<域名>.json），
 *    字段含 name/version/description/code_url/url/total_installs/fan_score/updated_at；
 *    基础地址可改（默认官方简体中文站，国内不通时可在源里换成镜像）。
 *  - ScriptCat 脚本猫：抓搜索页 HTML（script-show-page 链接 + 标题/版本/描述），
 *    安装时再从脚本详情页取 /scripts/code/...user.js 真实地址。
 *  - Userscript.Zone：聚合搜索（发现用，点开在浏览器里看）。
 * 解析全是纯函数（可 JVM 单测）；只有 fetch 走网络。
 */

package com.yunx.app.data.plugin

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.net.URLEncoder

data class PlatformDef(val id: String, val name: String, val desc: String)

object Platforms {

    const val GF = "greasyfork"
    const val SC = "scriptcat"
    const val UZ = "userscriptzone"

    /** GreasyFork 默认基础地址（含语言段） */
    const val DEFAULT_GF_BASE = "https://greasyfork.org/zh-CN"
    const val SC_BASE = "https://scriptcat.org"
    const val UZ_BASE = "https://userscript.zone"

    val LIST: List<PlatformDef> = listOf(
        PlatformDef(GF, "GreasyFork", "最大的用户脚本站；按安装量 / 评分排序，可按站点筛"),
        PlatformDef(SC, "ScriptCat 脚本猫", "国内脚本站，搜索页"),
        PlatformDef(UZ, "Userscript.Zone", "聚合搜索（发现用，点开在浏览器里看）")
    )

    fun unesc(s: String): String = s
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&#039;", "'").replace("&#39;", "'")
        .replace("&#8211;", "-").replace("&nbsp;", " ").trim()

    /** GreasyFork JSON 列表解析（搜索与 by-site 同构） */
    fun parseGreasyFork(json: String): List<CatalogItem> {
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<CatalogItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val code = o.optString("code_url").trim()
            if (name.isBlank() || code.isBlank()) continue
            out.add(
                CatalogItem(
                    id = "gf" + o.optInt("id", 0),
                    name = name,
                    version = o.optString("version").trim(),
                    description = o.optString("description").trim(),
                    codeUrl = code,
                    sha256 = "",
                    matches = emptyList(),
                    sourceId = GF,
                    sourceName = "GreasyFork",
                    installs = o.optLong("total_installs", 0L),
                    rating = o.optString("fan_score").trim(),
                    updatedAt = o.optString("updated_at").trim().take(10),
                    pageUrl = o.optString("url").trim()
                )
            )
        }
        return out
    }

    /** ScriptCat 搜索页 HTML 解析 */
    fun parseScriptCat(html: String): List<CatalogItem> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<CatalogItem>()
        val seen = HashSet<String>()
        val re = Regex("href=\"[^\"]*/script-show-page/(\\d+)[^\"]*\"")
        for (m in re.findAll(html)) {
            val id = m.groupValues[1]
            if (seen.contains(id)) continue
            // 标题只看这条 a 标签本身（不要往前找，会捡到上一个结果的 title 属性）
            val open = html.lastIndexOf("<a ", m.range.first).let { if (it < 0) m.range.first else it }
            val close = html.indexOf('>', m.range.last).let { if (it < 0) html.length - 1 else it }
            val anchor = html.substring(open, (close + 1).coerceAtMost(html.length))
            var title = Regex("title=\"([^\"]+)\"").find(anchor)?.groupValues?.get(1).orEmpty()
            if (title.isBlank()) title = Regex(">([^<>]{2,80})</a>").find(anchor)?.groupValues?.get(1).orEmpty()
            title = unesc(title).trim()
            val seg = html.substring(m.range.first, (m.range.first + 1400).coerceAtMost(html.length))
            if (title.isBlank()) continue
            seen.add(id)
            val ver = Regex(">v([0-9A-Za-z._-]+)<").find(seg)?.groupValues?.get(1)?.trim().orEmpty()
            val desc = Regex("data-testid=\"script-card-description\"[^>]*>([^<]*)<").find(seg)?.groupValues?.get(1)?.trim().orEmpty()
            out.add(
                CatalogItem(
                    id = "sc" + id,
                    name = title,
                    version = ver,
                    description = unesc(desc),
                    codeUrl = "",
                    sha256 = "",
                    matches = emptyList(),
                    sourceId = SC,
                    sourceName = "ScriptCat",
                    pageUrl = SC_BASE + "/zh-CN/script-show-page/" + id
                )
            )
        }
        return out
    }

    /** ScriptCat 详情页里的安装地址（/scripts/code/<id>/<name>.user.js） */
    fun parseScriptCatCodeUrl(html: String): String {
        val m = Regex("/scripts/code/\\d+/[^\"'\\s<>]+\\.user\\.js").find(html) ?: return ""
        return if (m.value.startsWith("http")) m.value else SC_BASE + m.value
    }

    /** Userscript.Zone 搜索页 HTML 解析（结果块是 row script，链接是 /go/ 跳转） */
    fun parseUserScriptZone(html: String): List<CatalogItem> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<CatalogItem>()
        val blocks = html.split("<div class=\"row script\">")
        for (i in 1 until blocks.size) {
            val b = blocks[i]
            val m = Regex("href=\"(/go/[^\"]+)\"[^>]*title=\"([^\"]+)\"").find(b) ?: continue
            val name = unesc(m.groupValues[2]).trim()
            if (name.isBlank()) continue
            val ver = Regex("class=\"version\">v?([^<]*)<").find(b)?.groupValues?.get(1)?.trim().orEmpty()
            val desc = Regex("class=\"col-12 description\">\\s*([^<]*)").find(b)?.groupValues?.get(1)?.trim().orEmpty()
            out.add(
                CatalogItem(
                    id = "uz" + (m.groupValues[1].hashCode().toLong() and 0xffffffffL).toString(36),
                    name = name,
                    version = ver,
                    description = unesc(desc),
                    codeUrl = "",
                    sha256 = "",
                    matches = emptyList(),
                    sourceId = UZ,
                    sourceName = "Userscript.Zone",
                    pageUrl = UZ_BASE + m.groupValues[1]
                )
            )
        }
        return out
    }

    /** 安装量显示：34.3万 / 1.2万 / 900 */
    fun fmtInstalls(n: Long): String = when {
        n >= 100_000_000L -> String.format(java.util.Locale.US, "%.1f亿", n / 100_000_000.0)
        n >= 10_000L -> String.format(java.util.Locale.US, "%.1f万", n / 10_000.0)
        n > 0 -> n.toString()
        else -> ""
    }
}

object PlatformService {

    private fun enc(s: String): String = URLEncoder.encode(s, "UTF-8")

    /** 三平台一起搜（任一失败不影响其他）；sort 只对 GreasyFork 生效 */
    suspend fun search(ctx: Context, q: String, sort: String = "total_installs"): List<CatalogItem> =
        withContext(Dispatchers.IO) {
            val out = ArrayList<CatalogItem>()
            val kw = q.trim()
            val gb = PluginStore.greasyforkBase(ctx).trimEnd('/')
            val gfUrl = gb + "/scripts.json?q=" + enc(kw) + "&page=1" + (if (sort.isNotBlank()) "&sort=" + sort else "")
            runCatching { PluginStore.fetchText(gfUrl) }.getOrNull()?.let { out.addAll(Platforms.parseGreasyFork(it)) }
            runCatching {
                PluginStore.fetchText(Platforms.SC_BASE + "/zh-CN/search?keyword=" + enc(kw))
            }.getOrNull()?.let { out.addAll(Platforms.parseScriptCat(it)) }
            runCatching {
                PluginStore.fetchText(Platforms.UZ_BASE + "/search?q=" + enc(kw))
            }.getOrNull()?.let { out.addAll(Platforms.parseUserScriptZone(it)) }
            out
        }

    /** 按站点（域名）查：GreasyFork by-site + 另两平台按域名关键词搜 */
    suspend fun searchBySite(ctx: Context, host: String, sort: String = "total_installs"): List<CatalogItem> =
        withContext(Dispatchers.IO) {
            val h = host.trim().lowercase().removePrefix("http://").removePrefix("https://").substringBefore('/')
            if (h.isBlank()) return@withContext emptyList()
            val out = ArrayList<CatalogItem>()
            val gb = PluginStore.greasyforkBase(ctx).trimEnd('/')
            val gfUrl = gb + "/scripts/by-site/" + enc(h).replace("%2F", "") + ".json?page=1" +
                (if (sort.isNotBlank()) "&sort=" + sort else "")
            runCatching { PluginStore.fetchText(gfUrl) }.getOrNull()?.let { out.addAll(Platforms.parseGreasyFork(it)) }
            runCatching {
                PluginStore.fetchText(Platforms.SC_BASE + "/zh-CN/search?keyword=" + enc(h))
            }.getOrNull()?.let { out.addAll(Platforms.parseScriptCat(it)) }
            runCatching {
                PluginStore.fetchText(Platforms.UZ_BASE + "/search?q=" + enc(h))
            }.getOrNull()?.let { out.addAll(Platforms.parseUserScriptZone(it)) }
            out
        }

    /** 取可安装脚本原文：直接 codeUrl，或 ScriptCat 详情页里解析安装地址 */
    suspend fun downloadCode(ctx: Context, item: CatalogItem): String? = withContext(Dispatchers.IO) {
        val direct = item.codeUrl.trim()
        if (direct.isNotBlank()) return@withContext PluginStore.fetchText(direct)
        if (item.sourceId == Platforms.SC && item.pageUrl.isNotBlank()) {
            val page = PluginStore.fetchText(item.pageUrl) ?: return@withContext null
            val cu = Platforms.parseScriptCatCodeUrl(page)
            if (cu.isBlank()) return@withContext null
            return@withContext PluginStore.fetchText(cu)
        }
        null
    }
}
