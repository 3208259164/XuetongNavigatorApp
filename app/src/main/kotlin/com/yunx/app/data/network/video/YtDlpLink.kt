/*
 * Xuetong Navigator - 「这条链接要不要交给通用引擎」
 *
 * 通用引擎（yt-dlp）覆盖上千个站点，但不能见链接就试：
 * - 网盘分享链接（夸克/UC/迅雷/百度/139/123/115/光鸭/蓝奏）站内有专用解析器，走它更快也更准；
 * - GitHub 链接有专用解析器；
 * - 剩下的 http(s) 链接才交给 yt-dlp 试一次，失败再回落到网盘流程的「不支持」提示。
 */

package com.yunx.app.data.network.video

import com.yunx.app.data.network.GitHubLinkParser
import com.yunx.app.data.network.ShareLinkParser

object YtDlpLink {

    /** 文本里的 URL：到空白、引号、中英文标点为止（分享文案后面常直接跟汉字，不能贪心） */
    private val urlRegex = Regex("""https?://[^\s"'<>，。！？；、）】]+""")

    private val trailing = charArrayOf('.', ',', ')', '）', '】', '。', '，', '、')

    /**
     * 从一段文本里取出第一个「可能被通用引擎处理」的链接；没有返回 null。
     */
    fun extract(text: String): String? {
        for (match in urlRegex.findAll(text)) {
            val url = match.value.trimEnd(*trailing)
            if (!url.startsWith("http", ignoreCase = true)) continue
            if (ShareLinkParser.parse(url) != null) continue
            if (GitHubLinkParser.parse(url) != null) continue
            if (isLocalOrInvalid(url)) continue
            return url
        }
        return null
    }

    /**
     * 这个链接所在的平台在国内是否必须借代理。
     *
     * 不预检的后果很具体：yt-dlp 对不通的地址要 socket 超时 20 秒、重试 2 次，用户看到的是
     * 「一直在转圈」，以为软件卡死。所以这类站点在没配代理时直接给结论，不发起解析。
     */
    fun needsProxy(url: String): Boolean = runCatching {
        val host = java.net.URI(url).host?.lowercase() ?: return false
        OVERSEAS_HOSTS.any { host == it || host.endsWith("." + it) }
    }.getOrDefault(false)

    /** 国内直连不通的常见站点（只用于预检提示，不影响任何解析逻辑） */
    private val OVERSEAS_HOSTS = listOf(
        "youtube.com", "youtu.be", "googlevideo.com",
        "twitter.com", "x.com",
        "instagram.com", "facebook.com", "fb.watch",
        "reddit.com", "vimeo.com", "twitch.tv",
        "tiktok.com", "soundcloud.com", "dailymotion.com",
        "pornhub.com", "xvideos.com"
    )

    /** 本机地址、内网地址不给引擎（没有意义，只会白等一次超时） */
    private fun isLocalOrInvalid(url: String): Boolean = runCatching {
        val host = java.net.URI(url).host?.lowercase() ?: return true
        host == "localhost" ||
            host.startsWith("127.") ||
            host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.startsWith("172.16.") ||
            host.contains(":")
    }.getOrDefault(true)
}
