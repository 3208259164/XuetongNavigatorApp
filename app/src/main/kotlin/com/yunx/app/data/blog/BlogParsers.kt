/*
 * 学通导航 - 玩机博客的纯解析函数（0.1.76）
 *
 * 从 BlogApi 抽出来：不碰 Android API、不碰网络，全部是「字符串进、结果出」，
 * 所以可以直接在 JVM 单测里覆盖（app/src/test/.../BlogParsersTest.kt）。
 */

package com.yunx.app.data.blog

object BlogParsers {

    fun stripHtml(s: String): String =
        s.replace(Regex("<[^>]+>"), " ").replace("&#8230;", "…").replace("&#8211;", "–")
            .replace("&#8212;", "—").replace("&amp;", "&").replace("&nbsp;", " ")
            .replace(Regex("\\s+"), " ").trim()

    /** 统一日期成 yyyy-MM-dd：先认 2026-12-25，再认 RSS 的「Fri, 25 Dec 2026 …」 */
    fun normalizeDate(s: String): String {
        val d = Regex("(\\d{4}-\\d{2}-\\d{2})").find(s)
        if (d != null) return d.groupValues[1]
        val m = Regex("(\\d{1,2})\\s+([A-Za-z]{3})\\s+(\\d{4})").find(s)
        if (m != null) {
            val mon = listOf("Jan", "Feb", "Mar", "Apr", "May", "Jun", "Jul", "Aug", "Sep", "Oct", "Nov", "Dec")
                .indexOf(m.groupValues[2].replaceFirstChar { it.uppercase() }) + 1
            val mm = if (mon in 1..12) String.format("%02d", mon) else "01"
            val dd = String.format("%02d", m.groupValues[1].toIntOrNull() ?: 1)
            return "${m.groupValues[3]}-$mm-$dd"
        }
        return ""
    }

    fun decodeEntities(s: String): String = s
        .replace("&#038;", "&").replace("&amp;", "&").replace("&#8211;", "–").replace("&#8212;", "—")
        .replace("&#8230;", "…").replace("&quot;", "\"").replace("&#039;", "'")

    /** 绿软小站没开 RSS（/feed 返回 410），改从首页文章链接里取 */
    fun parseGndown(html: String): List<BlogItem> {
        val out = ArrayList<BlogItem>()
        val seen = HashSet<String>()
        val re = Regex("<a[^>]+href=\"(https?://www\\.gndown\\.com/(\\d+)\\.html)\"[^>]*>(.*?)</a>", RegexOption.DOT_MATCHES_ALL)
        for (m in re.findAll(html)) {
            val link = m.groupValues[1]
            if (!seen.add(link)) continue
            var title = stripHtml(decodeEntities(m.groupValues[3]))
            if (title.length < 6) continue
            val dateMatch = Regex("(20\\d{2}-\\d{2}-\\d{2})\\s*$").find(title)
            val date = dateMatch?.groupValues?.get(1).orEmpty()
            if (dateMatch != null) title = title.removeRange(dateMatch.range).trim()
            out.add(BlogItem(title, link, date, ""))
            if (out.size >= 40) break
        }
        return out
    }
}
