package com.yunx.app.data.network

/** 一条外部推荐：名称、一句说明、落地地址 */
data class ExternalTip(val name: String, val note: String, val url: String)

/** 识别到软件不支持的平台时给出的提示 */
data class ExternalHint(
    val platform: String,
    val tips: List<ExternalTip>,
    /** 没有推荐时的说明，例如 DRM 内容无免费办法 */
    val note: String = ""
)

/**
 * 软件不支持的平台的识别与推荐。
 *
 * 软件自身能解析的范围：网盘（夸克 / UC / 迅雷 / 百度 / 139 / 123 / 115 / 光鸭 / 蓝奏）
 * 与视频（B站 / 抖音 / 快手 / 微博 / 小红书 / AcFun / Pixiv）。
 * 其余平台在这里给出可行途径，或者明确说明没有免费办法。
 */
object ExternalPlatformHints {

    private const val SAVEFROM = "https://en.savefrom.net/"
    private const val COBALT = "https://cobalt.tools/"
    private const val Y2MATE = "https://y2mate.nu/"
    private const val SSYOUTUBE = "https://ssyoutube.com/"
    private const val DOUYINWTF = "https://douyin.wtf/"

    private data class Rule(val pattern: Regex, val platform: String, val tips: List<ExternalTip>, val note: String = "")

    private val rules: List<Rule> = listOf(
        Rule(
            Regex("""(youtube\.com|youtu\.be)""", RegexOption.IGNORE_CASE), "YouTube",
            listOf(
                ExternalTip("Y2Mate", "只做 YouTube，免费版带广告", Y2MATE),
                ExternalTip("SSYouTube", "贴地址直接取文件", SSYOUTUBE),
                ExternalTip("SaveFrom", "同时支持多个国外平台", SAVEFROM)
            )
        ),
        Rule(
            Regex("""(twitter\.com|x\.com|t\.co)""", RegexOption.IGNORE_CASE), "推特 X",
            listOf(
                ExternalTip("SaveFrom", "首页已列出支持推特", SAVEFROM),
                ExternalTip("Cobalt", "开源，需过人机验证", COBALT)
            )
        ),
        Rule(
            Regex("""instagram\.com""", RegexOption.IGNORE_CASE), "Instagram",
            listOf(
                ExternalTip("SaveFrom", "支持 Reels 与普通贴文", SAVEFROM),
                ExternalTip("Cobalt", "开源，需过人机验证", COBALT)
            )
        ),
        Rule(
            Regex("""(tiktok\.com|vm\.tiktok\.com)""", RegexOption.IGNORE_CASE), "TikTok",
            listOf(
                ExternalTip("SaveFrom", "支持 TikTok", SAVEFROM),
                ExternalTip("Douyin.wtf", "开源项目，抖音与 TikTok 都做", DOUYINWTF)
            )
        ),
        Rule(
            Regex("""(facebook\.com|fb\.watch)""", RegexOption.IGNORE_CASE), "Facebook",
            listOf(
                ExternalTip("SaveFrom", "支持 Facebook 视频", SAVEFROM),
                ExternalTip("Cobalt", "开源，需过人机验证", COBALT)
            )
        ),
        Rule(
            Regex("""reddit\.com""", RegexOption.IGNORE_CASE), "Reddit",
            listOf(
                ExternalTip("SaveFrom", "支持 Reddit 视频帖", SAVEFROM),
                ExternalTip("Cobalt", "开源，需过人机验证", COBALT)
            )
        ),
        Rule(
            Regex("""vimeo\.com""", RegexOption.IGNORE_CASE), "Vimeo",
            listOf(
                ExternalTip("SaveFrom", "支持 Vimeo", SAVEFROM),
                ExternalTip("Cobalt", "开源，需过人机验证", COBALT)
            )
        ),
        Rule(
            Regex("""soundcloud\.com""", RegexOption.IGNORE_CASE), "SoundCloud",
            listOf(ExternalTip("Cobalt", "开源，支持 SoundCloud 音频", COBALT))
        ),
        Rule(
            Regex("""(v\.qq\.com|film\.qq\.com)""", RegexOption.IGNORE_CASE), "腾讯视频",
            emptyList(),
            "会员内容带 DRM 加密，没有免费解析办法，建议用官方客户端缓存观看。"
        ),
        Rule(
            Regex("""iqiyi\.com""", RegexOption.IGNORE_CASE), "爱奇艺",
            emptyList(),
            "会员内容带 DRM 加密，没有免费解析办法，建议用官方客户端缓存观看。"
        ),
        Rule(
            Regex("""youku\.com""", RegexOption.IGNORE_CASE), "优酷",
            emptyList(),
            "会员内容带 DRM 加密，没有免费解析办法，建议用官方客户端缓存观看。"
        ),
        Rule(
            Regex("""music\.163\.com""", RegexOption.IGNORE_CASE), "网易云音乐",
            emptyList(),
            "没有免费解析途径，建议在官方客户端内使用缓存功能。"
        ),
        Rule(
            Regex("""y\.qq\.com""", RegexOption.IGNORE_CASE), "QQ 音乐",
            emptyList(),
            "没有免费解析途径，建议在官方客户端内使用缓存功能。"
        ),
        Rule(
            Regex("""(alipan\.com|aliyundrive\.com)""", RegexOption.IGNORE_CASE), "阿里云盘",
            emptyList(),
            "软件暂不支持这个网盘，请在阿里云盘客户端内保存与下载。"
        ),
        Rule(
            Regex("""cloud\.189\.cn""", RegexOption.IGNORE_CASE), "天翼云盘",
            emptyList(),
            "软件暂不支持这个网盘，请在天翼云盘客户端内操作。"
        ),
        Rule(
            Regex("""drive\.google\.com""", RegexOption.IGNORE_CASE), "Google Drive",
            emptyList(),
            "软件暂不支持这个网盘，需要登录谷歌账户，请在浏览器或客户端内下载。"
        ),
        Rule(
            Regex("""mega\.nz""", RegexOption.IGNORE_CASE), "MEGA 网盘",
            emptyList(),
            "软件暂不支持这个网盘，请在 MEGA 客户端或网页端下载。"
        )
    )

    /** 识别链接所属平台；不属于已知外部平台时返回 null */
    fun lookup(text: String): ExternalHint? {
        val s = text.trim()
        if (s.length < 8) return null
        for (r in rules) {
            if (r.pattern.containsMatchIn(s)) {
                return ExternalHint(r.platform, r.tips, r.note)
            }
        }
        return null
    }
}
