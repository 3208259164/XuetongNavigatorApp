/*
 * 学通导航 - JS 插件（用户脚本）元数据解析与 URL 匹配（0.1.84）
 *
 * 插件就是一个 .js 文件，头部是油猴格式的元数据块：
 *   // ==UserScript==
 *   // @name 示例
 *   // @match *://example.com/<path>
 *   // @grant GM_getValue
 *   // @run-at document-end
 *   // ==/UserScript==
 * 这里只有纯函数（不依赖 Android），可直接在 JVM 单测里跑。
 * App 不内置任何站点规则；插件全部由用户从商店源安装或本地导入。
 */

package com.yunx.app.data.plugin

import java.net.URI

data class UserscriptMeta(
    val name: String,
    val namespace: String = "",
    val version: String = "",
    val description: String = "",
    val matches: List<String> = emptyList(),
    val includes: List<String> = emptyList(),
    val excludes: List<String> = emptyList(),
    val grants: List<String> = emptyList(),
    val requires: List<String> = emptyList(),
    val runAt: String = "document-end"
)

object UserscriptMetaParser {

    /** 解析 ==UserScript== 元数据块；没有元数据块或没有 @name 返回 null */
    fun parse(src: String): UserscriptMeta? {
        if (src.isBlank()) return null
        var inBlock = false
        var found = false
        var name = ""
        var namespace = ""
        var version = ""
        var description = ""
        var runAt = "document-end"
        val matches = ArrayList<String>()
        val includes = ArrayList<String>()
        val excludes = ArrayList<String>()
        val grants = ArrayList<String>()
        val requires = ArrayList<String>()
        var n = 0
        for (raw in src.lineSequence()) {
            if (n++ > 300) break
            var t = raw.trim()
            if (t.startsWith("//")) t = t.substring(2).trim()
            if (t == "==UserScript==") {
                inBlock = true
                found = true
                continue
            }
            if (t == "==/UserScript==") {
                inBlock = false
                break
            }
            if (!inBlock || !t.startsWith("@")) continue
            val body = t.substring(1)
            val sp = body.indexOfFirst { it.isWhitespace() }
            val key = (if (sp < 0) body else body.substring(0, sp)).lowercase()
            val value = if (sp < 0) "" else body.substring(sp + 1).trim()
            when (key) {
                "name" -> if (name.isBlank()) name = value
                "namespace" -> if (namespace.isBlank()) namespace = value
                "version" -> if (version.isBlank()) version = value
                "description" -> if (description.isBlank()) description = value
                "match" -> if (value.isNotBlank()) matches.add(value)
                "include" -> if (value.isNotBlank()) includes.add(value)
                "exclude" -> if (value.isNotBlank()) excludes.add(value)
                "grant" -> if (value.isNotBlank()) grants.add(value)
                "require" -> if (value.isNotBlank()) requires.add(value)
                "run-at" -> if (value.isNotBlank()) runAt = value.lowercase()
            }
        }
        if (!found || name.isBlank()) return null
        return UserscriptMeta(
            name = name,
            namespace = namespace,
            version = version,
            description = description,
            matches = matches,
            includes = includes,
            excludes = excludes,
            grants = grants,
            requires = requires,
            runAt = runAt
        )
    }

    /** 插件稳定 id：@name 的 slug + namespace|name 的短哈希（同源同名重装会覆盖） */
    fun idOf(meta: UserscriptMeta): String {
        val base = (meta.namespace.trim() + "|" + meta.name.trim()).lowercase()
        val slug = meta.name.trim().lowercase()
            .map { if (it.isLetterOrDigit()) it else '-' }
            .joinToString("")
            .trim('-')
            .take(24)
            .ifBlank { "us" }
        return slug + "-" + (base.hashCode().toLong() and 0xffffffffL).toString(36)
    }

    /** 该脚本是否应该注入到这个 URL（先看 @exclude，再看 @match / @include） */
    fun matches(meta: UserscriptMeta, url: String): Boolean {
        if (url.isBlank()) return false
        if (meta.excludes.any { matchUrl(it, url) }) return false
        return meta.matches.any { matchUrl(it, url) } || meta.includes.any { matchUrl(it, url) }
    }

    /**
     * Chrome match pattern：scheme://host/path，scheme 可为 *，host 可为 * 或 *.example.com，
     * path 用 * 通配（含查询串）。也接受 /正则/ 形式的 @include。
     */
    fun matchUrl(pattern: String, url: String): Boolean {
        val p = pattern.trim()
        val u = url.trim()
        if (p.isEmpty() || u.isEmpty()) return false
        if (p.length > 2 && p.startsWith("/") && p.endsWith("/")) {
            return runCatching { Regex(p.substring(1, p.length - 1)).containsMatchIn(u) }.getOrDefault(false)
        }
        val sep = p.indexOf("://")
        if (sep < 0) return matchUrl("https://" + p, u) || matchUrl("http://" + p, u)
        val schemePat = p.substring(0, sep).lowercase()
        val rest = p.substring(sep + 3)
        val slash = rest.indexOf('/')
        val hostPat = (if (slash < 0) rest else rest.substring(0, slash)).lowercase()
        val pathPat = if (slash < 0) "/*" else rest.substring(slash)
        val uri = runCatching { URI(u) }.getOrNull()
            ?: runCatching { URI(u.replace(" ", "%20")) }.getOrNull()
            ?: return false
        val scheme = (uri.scheme ?: "").lowercase()
        if (scheme != "http" && scheme != "https") return false
        if (schemePat != "*" && schemePat != scheme) return false
        val host = (uri.host ?: "").lowercase()
        if (host.isEmpty() || !hostMatches(hostPat, host)) return false
        val path = uri.rawPath?.takeIf { it.isNotEmpty() } ?: "/"
        val query = uri.rawQuery
        val target = if (query.isNullOrEmpty()) path else path + "?" + query
        return globMatch(pathPat, target)
    }

    /**
     * 把 match pattern 转成 WebView 的 allowedOriginRules（协议 + 主机，例：https 协议配 *.example.com）。
     * 正则形式或无法解析的规则返回空集（由注入端走 onPageFinished 兜底）。
     */
    fun originRules(pattern: String): Set<String> {
        val p = pattern.trim()
        if (p.isEmpty()) return emptySet()
        if (p.startsWith("/")) return emptySet()
        val sep = p.indexOf("://")
        if (sep < 0) return setOf("*")
        val scheme = p.substring(0, sep).lowercase()
        val rest = p.substring(sep + 3)
        val host = rest.substringBefore('/').lowercase().ifBlank { "*" }
        if (scheme == "*") {
            if (host == "*") return setOf("*")
            return setOf("http://" + host, "https://" + host)
        }
        if (scheme != "http" && scheme != "https") return emptySet()
        if (host == "*") return setOf("*")
        return setOf(scheme + "://" + host)
    }

    private fun hostMatches(pat: String, host: String): Boolean {
        if (pat == "*") return true
        if (pat.startsWith("*.")) {
            val suffix = pat.substring(2)
            return host == suffix || host.endsWith("." + suffix)
        }
        return host == pat
    }

    private fun globMatch(pattern: String, s: String): Boolean {
        val sb = StringBuilder("^")
        for (c in pattern) {
            when (c) {
                '*' -> sb.append(".*")
                '?' -> sb.append(".")
                '.', '\\', '+', '(', ')', '[', ']', '{', '}', '^', '$', '|' -> sb.append('\\').append(c)
                else -> sb.append(c)
            }
        }
        sb.append('$')
        return runCatching { Regex(sb.toString()).matches(s) }.getOrDefault(false)
    }
}
