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
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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

    /**
     * ScriptCat 搜索页/首页 HTML 解析。
     * 2026-12 线上结构：卡片是 <a href="/zh-CN/script-show-page/<id>"> 包着内层 div，
     * 标题与简介在 div 的 title 属性上（老结构把标题写在 a 标签 title 上，这里两种都认）。
     */
    fun parseScriptCat(html: String): List<CatalogItem> {
        if (html.isBlank()) return emptyList()
        val out = ArrayList<CatalogItem>()
        val seen = HashSet<String>()
        val re = Regex("href=\"[^\"]*/script-show-page/(\\d+)[^\"]*\"")
        for (m in re.findAll(html)) {
            val id = m.groupValues[1]
            if (seen.contains(id)) continue
            val anchorStart = html.lastIndexOf("<a ", m.range.first).let { if (it < 0) m.range.first else it }
            val closeIdx = html.indexOf("</a>", m.range.last)
            // 卡片窗口到下一个结果锚点为止：新结构（内容都在 a 里）与老结构（版本/描述在 a 后面的兄弟节点）都能取全
            val nextAnchor = html.indexOf("script-show-page", (if (closeIdx < 0) m.range.last else closeIdx) + 1)
            val end = when {
                nextAnchor in 0 until html.length -> nextAnchor
                else -> (anchorStart + 4000).coerceAtMost(html.length)
            }
            val card = html.substring(anchorStart, end.coerceAtMost(html.length))
            val titles = Regex("title=\"([^\"]+)\"").findAll(card)
                .map { unesc(it.groupValues[1]).trim() }.toList()
            var title = titles.firstOrNull { it.isNotBlank() && !it.startsWith("@") }.orEmpty()
            if (title.isBlank()) {
                title = Regex(">([^<>]{2,80})</a>").find(card)?.groupValues?.get(1)
                    ?.let { unesc(it).trim() }.orEmpty()
            }
            if (title.isBlank()) continue
            seen.add(id)
            val desc = titles.filter { !it.startsWith("@") && it.length > title.length }
                .maxByOrNull { it.length }.orEmpty().take(220)
            val ver = Regex(">v([0-9A-Za-z._-]+)<").find(card)?.groupValues?.get(1)?.trim().orEmpty()
            val installs = parseCount(Regex("\u2193</span>\\s*([0-9][0-9,.]*\\s*[\u4e07\u4ebf]?)").find(card)?.groupValues?.get(1).orEmpty())
            val rating = Regex("\u2605</span>\\s*([0-9.]+)").find(card)?.groupValues?.get(1)?.trim().orEmpty()
            val updated = Regex("ml-auto[^>]*>\\s*([^<]+)<").find(card)?.groupValues?.get(1)?.trim().orEmpty()
            out.add(
                CatalogItem(
                    id = "sc$id",
                    name = title,
                    version = ver,
                    description = desc,
                    codeUrl = "",
                    sha256 = "",
                    matches = emptyList(),
                    sourceId = SC,
                    sourceName = "ScriptCat",
                    installs = installs,
                    rating = rating,
                    updatedAt = updated,
                    pageUrl = SC_BASE + "/zh-CN/script-show-page/" + id
                )
            )
        }
        return out
    }

    /** 安装量文本转数字：1,060 / 34.3万 / 1.2亿 */
    fun parseCount(s: String): Long {
        val t = s.trim().replace(",", "").replace(" ", "")
        if (t.isEmpty()) return 0L
        val mul = when {
            t.endsWith("\u4ebf") -> 100_000_000.0
            t.endsWith("\u4e07") -> 10_000.0
            else -> 1.0
        }
        val num = t.removeSuffix("\u4ebf").removeSuffix("\u4e07").toDoubleOrNull() ?: return 0L
        return (num * mul).toLong()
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

    /** 单平台搜索（商店逐平台回显用；GreasyFork 可按 sort 排序，ScriptCat / Userscript.Zone 忽略 sort） */
    suspend fun searchPlatform(
        ctx: Context,
        platformId: String,
        q: String,
        sort: String = "total_installs"
    ): List<CatalogItem> = withContext(Dispatchers.IO) {
        val kw = q.trim()
        when (platformId) {
            Platforms.GF -> {
                val gb = PluginStore.greasyforkBase(ctx).trimEnd('/')
                val url = gb + "/scripts.json?q=" + enc(kw) + "&page=1" + (if (sort.isNotBlank()) "&sort=" + sort else "")
                val raw = PluginStore.fetchText(url) ?: return@withContext emptyList()
                Platforms.parseGreasyFork(raw)
            }
            Platforms.SC -> {
                val raw = PluginStore.fetchText(Platforms.SC_BASE + "/zh-CN/search?keyword=" + enc(kw))
                    ?: return@withContext emptyList()
                Platforms.parseScriptCat(raw)
            }
            Platforms.UZ -> {
                if (kw.isBlank()) return@withContext emptyList()
                val raw = PluginStore.fetchText(Platforms.UZ_BASE + "/search?q=" + enc(kw))
                    ?: return@withContext emptyList()
                Platforms.parseUserScriptZone(raw)
            }
            else -> emptyList()
        }
    }

    /** 三平台并发搜（任一失败不影响其他） */
    suspend fun search(ctx: Context, q: String, sort: String = "total_installs"): List<CatalogItem> =
        coroutineScope {
            listOf(Platforms.GF, Platforms.SC, Platforms.UZ).map { pid ->
                async { runCatching { searchPlatform(ctx, pid, q, sort) }.getOrDefault(emptyList()) }
            }.awaitAll().flatten()
        }

    /** 按站点（域名）查：GreasyFork by-site + 另两平台按域名关键词，并发 */
    suspend fun searchBySite(ctx: Context, host: String, sort: String = "total_installs"): List<CatalogItem> =
        coroutineScope {
            val h = host.trim().lowercase().removePrefix("http://").removePrefix("https://").substringBefore('/')
            if (h.isBlank()) return@coroutineScope emptyList()
            val gb = PluginStore.greasyforkBase(ctx).trimEnd('/')
            val gfUrl = gb + "/scripts/by-site/" + enc(h).replace("%2F", "") + ".json?page=1" +
                (if (sort.isNotBlank()) "&sort=" + sort else "")
            val gf = async {
                withContext(Dispatchers.IO) {
                    runCatching {
                        PluginStore.fetchText(gfUrl)?.let { Platforms.parseGreasyFork(it) }.orEmpty()
                    }.getOrDefault(emptyList())
                }
            }
            val sc = async {
                runCatching {
                    searchPlatform(ctx, Platforms.SC, h, sort)
                }.getOrDefault(emptyList())
            }
            val uz = async {
                runCatching {
                    searchPlatform(ctx, Platforms.UZ, h, sort)
                }.getOrDefault(emptyList())
            }
            gf.await() + sc.await() + uz.await()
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
