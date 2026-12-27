/*
 * 学通导航 - JS 插件（用户脚本）存储与商店源（0.1.84）
 *
 * - 插件代码放 filesDir/plugins/<id>.js，元数据（@name/@version/@match…）放 SharedPreferences；
 * - 商店源是一个 JSON 清单（tools/plugins.json 同构），一个清单可含多个插件：
 *     { "items": [ { "id", "name", "version", "description", "code_url", "sha256", "match": [...] } ] }
 *   App 内置默认源（可增删），也支持用户自己加源或本地导入 .js；
 * - App 不内置任何脚本、不内置任何站点规则。
 */

package com.yunx.app.data.plugin

import android.content.Context
import com.yunx.app.data.network.HttpClients
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

data class InstalledPlugin(
    val id: String,
    val name: String,
    val version: String = "",
    val description: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val grants: List<String> = emptyList(),
    val runAt: String = "document-end",
    val source: String = "本地导入",
    val enabled: Boolean = true,
    val installedAt: Long = 0L
) {
    fun toMeta(): UserscriptMeta = UserscriptMeta(
        name = name, version = version, description = description,
        matches = matches, includes = includes, excludes = excludes,
        grants = grants, runAt = runAt
    )
}

/** 一个商店源（清单 JSON 的地址） */
data class PluginSource(val id: String, val name: String, val url: String)

/** 商店里的一条（平台源与清单源共用） */
data class CatalogItem(
    val id: String,
    val name: String,
    val version: String = "",
    val description: String = "",
    val codeUrl: String = "",
    val sha256: String = "",
    val matches: List<String> = emptyList(),
    val sourceId: String = "",
    val sourceName: String = "",
    /** 安装量（GreasyFork 有） */
    val installs: Long = 0L,
    /** 评分（GreasyFork 是 fan_score） */
    val rating: String = "",
    /** 更新时间（2026-01-01 这种） */
    val updatedAt: String = "",
    /** 脚本主页地址（没有 codeUrl 的平台安装时从这页解析） */
    val pageUrl: String = ""
)

object PluginStore {
    private const val PREFS = "nav_plugin"
    private const val KEY_LIST = "plugins"
    private const val KEY_SOURCES = "plugin_sources"
    private const val KEY_DEFAULT_SEEN = "default_source_seen"

    /** 内置默认插件源（与热榜配置同一个站点域名；内容可在商店页改源或加源） */
    const val DEFAULT_SOURCE_URL = "https://cdn.jsdelivr.net/gh/3208259164/XuetongNavigatorApp@main/tools/plugins.json"
    const val DEFAULT_SOURCE_ID = "default"

    private const val UA =
        "Mozilla/5.0 (Linux; Android 12) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun dir(ctx: Context) = File(ctx.filesDir, "plugins").apply { if (!exists()) mkdirs() }

    fun defaultSources(): List<PluginSource> =
        listOf(PluginSource(DEFAULT_SOURCE_ID, "学通插件源", DEFAULT_SOURCE_URL))

    private const val KEY_GF_BASE = "gf_base"

    /** GreasyFork 基础地址（官方简体中文站；国内不通时可在「源」里换成镜像） */
    fun greasyforkBase(ctx: Context): String = runCatching {
        prefs(ctx).getString(KEY_GF_BASE, "")?.trim().orEmpty().ifBlank { Platforms.DEFAULT_GF_BASE }
    }.getOrDefault(Platforms.DEFAULT_GF_BASE)

    fun setGreasyforkBase(ctx: Context, base: String) {
        val b = base.trim()
        runCatching {
            if (b.isBlank()) prefs(ctx).edit().remove(KEY_GF_BASE).apply()
            else prefs(ctx).edit().putString(KEY_GF_BASE, b).apply()
        }
    }

    fun load(ctx: Context): List<InstalledPlugin> = runCatching {
        val raw = prefs(ctx).getString(KEY_LIST, "") ?: ""
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim()
            val name = o.optString("name").trim()
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            InstalledPlugin(
                id = id, name = name,
                version = o.optString("version").trim(),
                description = o.optString("description").trim(),
                matches = strList(o.optJSONArray("matches")),
                includes = strList(o.optJSONArray("includes")),
                excludes = strList(o.optJSONArray("excludes")),
                grants = strList(o.optJSONArray("grants")),
                runAt = o.optString("runAt").trim().ifBlank { "document-end" },
                source = o.optString("source").trim().ifBlank { "本地导入" },
                enabled = o.optBoolean("enabled", true),
                installedAt = o.optLong("installedAt", 0L)
            )
        }
    }.getOrDefault(emptyList())

    private fun strList(a: JSONArray?): List<String> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { a.optString(it).trim().takeIf { s -> s.isNotBlank() } }
    }

    private fun save(ctx: Context, list: List<InstalledPlugin>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id).put("name", p.name).put("version", p.version)
                    .put("description", p.description)
                    .put("matches", JSONArray(p.matches)).put("includes", JSONArray(p.includes))
                    .put("excludes", JSONArray(p.excludes)).put("grants", JSONArray(p.grants))
                    .put("runAt", p.runAt).put("source", p.source)
                    .put("enabled", p.enabled).put("installedAt", p.installedAt)
            )
        }
        runCatching { prefs(ctx).edit().putString(KEY_LIST, arr.toString()).apply() }
    }

    fun codeOf(ctx: Context, id: String): String =
        runCatching { File(dir(ctx), id + ".js").readText() }.getOrDefault("")

    /** @require 依赖脚本（安装时预取，拼在插件本体前面一起注入） */
    fun depsOf(ctx: Context, id: String): String =
        runCatching { File(dir(ctx), "$id.deps.js").takeIf { it.isFile }?.readText().orEmpty() }.getOrDefault("")

    /**
     * 安装后按元数据里的 @require 预取依赖（只认 http/https），拼成一个文件存到 <id>.deps.js。
     * 失败不影响安装，只记日志。返回取到的个数。
     */
    suspend fun ensureRequires(ctx: Context, id: String, code: String): Int = withContext(Dispatchers.IO) {
        val meta = UserscriptMetaParser.parse(code) ?: return@withContext 0
        val urls = meta.requires.filter { it.startsWith("http://") || it.startsWith("https://") }
        val f = File(dir(ctx), "$id.deps.js")
        if (urls.isEmpty()) {
            runCatching { if (f.exists()) f.delete() }
            return@withContext 0
        }
        val sb = StringBuilder()
        var ok = 0
        urls.forEach { u ->
            val body = fetchText(u)
            if (body.isNullOrBlank()) {
                PluginLogs.add("依赖拉取失败：" + u)
            } else {
                sb.append(body).append("\n;\n")
                ok += 1
            }
        }
        runCatching { f.writeText(sb.toString()) }
        ok
    }

    /** 安装（同名同源覆盖）；脚本缺元数据块或没有 @name 返回 null */
    fun install(ctx: Context, code: String, sourceName: String = "本地导入"): InstalledPlugin? {
        val meta = UserscriptMetaParser.parse(code) ?: return null
        val id = UserscriptMetaParser.idOf(meta)
        runCatching { File(dir(ctx), "$id.js").writeText(code) }.onFailure { return null }
        val item = InstalledPlugin(
            id = id, name = meta.name, version = meta.version, description = meta.description,
            matches = meta.matches, includes = meta.includes, excludes = meta.excludes,
            grants = meta.grants, runAt = meta.runAt, source = sourceName,
            enabled = true, installedAt = System.currentTimeMillis()
        )
        val list = load(ctx).filter { it.id != id }.toMutableList()
        list.add(item)
        save(ctx, list)
        return item
    }

    fun remove(ctx: Context, id: String) {
        runCatching { File(dir(ctx), "$id.js").delete() }
        save(ctx, load(ctx).filter { it.id != id })
    }

    fun setEnabled(ctx: Context, id: String, on: Boolean) {
        save(ctx, load(ctx).map { if (it.id == id) it.copy(enabled = on) else it })
    }

    fun findById(ctx: Context, id: String): InstalledPlugin? = load(ctx).firstOrNull { it.id == id }

    /** 该 URL 上要注入的插件（启用中的、@match/@include 命中的） */
    fun matchForUrl(ctx: Context, url: String): List<InstalledPlugin> =
        load(ctx).filter { it.enabled && UserscriptMetaParser.matches(it.toMeta(), url) }

    // ---------- 商店源 ----------

    fun sources(ctx: Context): List<PluginSource> = runCatching {
        val p = prefs(ctx)
        val raw = p.getString(KEY_SOURCES, "") ?: ""
        val list = ArrayList<PluginSource>()
        if (raw.isNotBlank()) {
            val arr = JSONArray(raw)
            (0 until arr.length()).forEach { i ->
                val o = arr.optJSONObject(i) ?: return@forEach
                val id = o.optString("id").trim()
                val url = o.optString("url").trim()
                if (id.isNotBlank() && url.isNotBlank()) {
                    list.add(PluginSource(id, o.optString("name").trim().ifBlank { url }, url))
                }
            }
        }
        // 默认源始终存在（用户删了也能再加；第一次打开展示）
        if (list.none { it.id == DEFAULT_SOURCE_ID } && !p.getBoolean(KEY_DEFAULT_SEEN, false)) {
            list.add(0, defaultSources()[0])
        }
        list
    }.getOrDefault(defaultSources())

    fun addSource(ctx: Context, name: String, url: String): PluginSource? {
        val u = url.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://" + it }
        if (u.isBlank() || !u.startsWith("http")) return null
        val list = sources(ctx).toMutableList()
        if (list.any { it.url.trim() == u }) return null
        val item = PluginSource("src" + System.currentTimeMillis().toString(36), name.trim().ifBlank { u }, u)
        list.add(item)
        saveSources(ctx, list)
        return item
    }

    fun removeSource(ctx: Context, id: String) {
        if (id == DEFAULT_SOURCE_ID) runCatching { prefs(ctx).edit().putBoolean(KEY_DEFAULT_SEEN, true).apply() }
        saveSources(ctx, sources(ctx).filter { it.id != id })
    }

    private fun saveSources(ctx: Context, list: List<PluginSource>) {
        val arr = JSONArray()
        list.forEach { arr.put(JSONObject().put("id", it.id).put("name", it.name).put("url", it.url)) }
        runCatching { prefs(ctx).edit().putString(KEY_SOURCES, arr.toString()).apply() }
    }

    private fun client(): OkHttpClient = HttpClients.apiClient().newBuilder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build()

    fun fetchText(url: String): String? = runCatching {
        val req = Request.Builder().url(url).header("User-Agent", UA).build()
        client().newCall(req).execute().use { r ->
            if (!r.isSuccessful) null else r.body?.string()
        }
    }.getOrNull()

    suspend fun fetchCatalog(src: PluginSource): List<CatalogItem> = withContext(Dispatchers.IO) {
        val raw = fetchText(src.url)
        if (raw.isNullOrBlank()) emptyList() else parseCatalog(raw, src.id, src.name, src.url)
    }

    suspend fun downloadCode(item: CatalogItem): String? = withContext(Dispatchers.IO) {
        val raw = fetchText(item.codeUrl) ?: return@withContext null
        if (item.sha256.isNotBlank() && !sha256(raw).equals(item.sha256, true)) return@withContext null
        if (UserscriptMetaParser.parse(raw) == null) return@withContext null
        raw
    }

    /** 商店清单解析（纯函数，供单测）；code_url 可为相对清单地址的路径 */
    fun parseCatalog(json: String, sourceId: String = "", sourceName: String = "", baseUrl: String = ""): List<CatalogItem> {
        val root = runCatching { JSONObject(json) }.getOrNull() ?: return emptyList()
        val arr = root.optJSONArray("items") ?: return emptyList()
        val out = ArrayList<CatalogItem>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("name").trim()
            val code = resolveUrl(baseUrl, o.optString("code_url").trim().ifBlank { o.optString("code").trim() })
            if (name.isBlank() || code.isBlank()) continue
            out.add(
                CatalogItem(
                    id = o.optString("id").trim().ifBlank { name },
                    name = name,
                    version = o.optString("version").trim(),
                    description = o.optString("description").trim(),
                    codeUrl = code,
                    sha256 = o.optString("sha256").trim().lowercase(),
                    matches = strList(o.optJSONArray("match")),
                    sourceId = sourceId,
                    sourceName = sourceName
                )
            )
        }
        return out
    }

    /** 相对路径拼成绝对地址；已经是 http(s) 原样返回 */
    fun resolveUrl(baseUrl: String, url: String): String {
        val u = url.trim()
        if (u.isBlank()) return ""
        if (u.startsWith("http://") || u.startsWith("https://")) return u
        if (baseUrl.isBlank()) return ""
        return runCatching { URL(URL(baseUrl), u).toString() }.getOrDefault("")
    }

    fun sha256(s: String): String = runCatching {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        d.joinToString("") { "%02x".format(it) }
    }.getOrDefault("")

    // ---------- 商店榜单缓存（0.1.94：点开插件页先出上次的列表，不白屏） ----------

    private const val KEY_CACHE = "catalog_cache"

    fun saveCatalogCache(ctx: Context, list: List<CatalogItem>) {
        runCatching {
            val arr = JSONArray()
            list.take(80).forEach { it ->
                arr.put(
                    JSONObject()
                        .put("id", it.id).put("name", it.name).put("version", it.version)
                        .put("description", it.description).put("codeUrl", it.codeUrl)
                        .put("sourceId", it.sourceId).put("sourceName", it.sourceName)
                        .put("installs", it.installs).put("rating", it.rating)
                        .put("updatedAt", it.updatedAt).put("pageUrl", it.pageUrl)
                )
            }
            prefs(ctx).edit().putString(KEY_CACHE, arr.toString()).apply()
        }
    }

    fun loadCatalogCache(ctx: Context): List<CatalogItem> = runCatching {
        val raw = prefs(ctx).getString(KEY_CACHE, "") ?: ""
        if (raw.isBlank()) return@runCatching emptyList()
        val arr = JSONArray(raw)
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim()
            if (name.isBlank()) return@mapNotNull null
            CatalogItem(
                id = o.optString("id"), name = name, version = o.optString("version"),
                description = o.optString("description"), codeUrl = o.optString("codeUrl"),
                sha256 = "", matches = emptyList(), sourceId = o.optString("sourceId"),
                sourceName = o.optString("sourceName"), installs = o.optLong("installs", 0L),
                rating = o.optString("rating"), updatedAt = o.optString("updatedAt"),
                pageUrl = o.optString("pageUrl")
            )
        }
    }.getOrDefault(emptyList())
}
