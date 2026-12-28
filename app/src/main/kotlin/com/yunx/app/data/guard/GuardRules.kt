/*
 * 学通导航 - 浏览器防护规则（0.1.101）
 *
 * 纯函数，方便 JVM 单测：域名清单解析、域名后缀匹配、同站判断、应用跳转 scheme 判断、追踪参数清理。
 * 数据来源：EasyList hosts（广告）、EasyPrivacy（追踪器）、Phishing Army（钓鱼域名），公开列表，App 内置一份，
 * 之后可在保护报告里手动更新。
 */
package com.yunx.app.data.guard

import java.net.URI

object GuardRules {

    private val DOMAIN_RE = Regex("^[a-z0-9][a-z0-9._-]*\\.[a-z]{2,}$")
    private val SPACE_RE = Regex("\\s+")
    private val HOSTS_IPS = setOf("0.0.0.0", "127.0.0.1", "::", "::1")

    /** 常见追踪参数（不区分大小写） */
    private val TRACK_PARAMS = setOf(
        "fbclid", "gclid", "dclid", "msclkid", "yclid", "twclid", "mc_eid", "mc_cid", "igshid",
        "_hsenc", "_hsmi", "vero_id", "wickedid", "oly_enc_id", "oly_anon_id", "s_cid", "icid", "irclickid"
    )

    fun isDomain(s: String): Boolean = DOMAIN_RE.matches(s)

    /**
     * 解析域名清单，兼容多种格式：
     *   hosts：0.0.0.0 example.com / 127.0.0.1 example.com
     *   adblock 域名规则：||example.com^
     *   Clash：DOMAIN-SUFFIX,example.com / DOMAIN,example.com
     *   domain-set：.example.com
     *   纯域名：example.com（钓鱼名单）
     */
    fun parseDomainLines(text: String): Set<String> {
        val out = HashSet<String>()
        for (raw in text.lineSequence()) {
            val l = raw.trim()
            if (l.isEmpty() || l.startsWith("#") || l.startsWith("!")) continue
            var d: String? = when {
                l.startsWith("||") -> l.removePrefix("||").substringBefore('^').substringBefore('$').substringBefore('/')
                l.startsWith("DOMAIN-SUFFIX,") -> l.substring("DOMAIN-SUFFIX,".length)
                l.startsWith("DOMAIN,") -> l.substring("DOMAIN,".length)
                l.startsWith(".") -> l.substring(1)
                else -> {
                    val parts = l.split(SPACE_RE)
                    when {
                        parts.size >= 2 && parts[0] in HOSTS_IPS -> parts[1]
                        parts.size == 1 -> parts[0]
                        else -> null
                    }
                }
            }
            d = d?.trim()?.lowercase()?.trimEnd('.')?.trimStart('.') ?: continue
            if (d.isNotEmpty() && isDomain(d)) out.add(d)
        }
        return out
    }

    /** 域名后缀匹配：a.b.example.com 依次查 a.b.example.com / b.example.com / example.com；命中返回规则域名 */
    fun matchSuffix(host: String, rules: Set<String>): String? {
        if (rules.isEmpty()) return null
        var cur = host.lowercase().trimEnd('.')
        while (true) {
            if (rules.contains(cur)) return cur
            val dot = cur.indexOf('.')
            if (dot < 0) return null
            cur = cur.substring(dot + 1)
            if (!cur.contains('.')) return null
        }
    }

    fun hostOf(url: String?): String? {
        val u = url?.trim() ?: return null
        if (u.isEmpty()) return null
        return runCatching { URI(u).host?.lowercase()?.trimEnd('.') }.getOrNull()?.takeIf { it.isNotBlank() }
    }

    /** 同站：相同或互为子域（first-party 请求不拦，避免把站点自身搞坏） */
    fun sameSite(a: String, b: String): Boolean {
        val x = a.lowercase().trimEnd('.')
        val y = b.lowercase().trimEnd('.')
        if (x.isEmpty() || y.isEmpty()) return false
        return x == y || x.endsWith("." + y) || y.endsWith("." + x)
    }

    /** 是否为外部应用跳转（http/https/about/data/blob/javascript 之外的 scheme 都算） */
    fun isAppJumpScheme(scheme: String?): Boolean {
        val s = (scheme ?: "").lowercase()
        if (s.isEmpty()) return false
        return !(s == "http" || s == "https" || s == "about" || s == "data" || s == "blob" ||
            s == "javascript" || s == "content" || s == "file")
    }

    fun schemeOf(url: String?): String = (url ?: "").substringBefore(':', "").lowercase()

    /** 去掉常见追踪参数（utm_*、fbclid、gclid 等），保留其它查询参数与 # 片段 */
    fun stripTrackingParams(url: String): String {
        val hashIdx = url.indexOf('#')
        val frag = if (hashIdx >= 0) url.substring(hashIdx) else ""
        val noFrag = if (hashIdx >= 0) url.substring(0, hashIdx) else url
        val q = noFrag.indexOf('?')
        if (q < 0) return url
        val base = noFrag.substring(0, q)
        val query = noFrag.substring(q + 1)
        val kept = query.split('&').filter { p ->
            val k = p.substringBefore('=').lowercase()
            k.isNotEmpty() && !(k.startsWith("utm_") || k in TRACK_PARAMS)
        }
        return if (kept.isEmpty()) base + frag else base + "?" + kept.joinToString("&") + frag
    }

    /** 拦截分类的中文名 */
    fun catLabel(cat: String): String = when (cat) {
        "ad" -> "已阻止广告"
        "tracker" -> "已阻止跟踪器"
        "jump" -> "已阻止应用跳转"
        "risk" -> "已发出风险 URL 警报"
        else -> cat
    }
}
