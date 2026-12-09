/*
 * Xuetong Navigator - yt-dlp 元数据到站内结果模型的转换
 *
 * yt-dlp 返回的 formats 少则一两条、多则几十条（YouTube 能到 30+），这里只挑出
 * 用户真正会用的几条：
 * - 单文件格式（音视频已合在一起，下完就能播）按清晰度取前几条；
 * - 音视频分离的格式（YouTube 高清）只接受现有合轨器能处理的组合
 *   （H.264/H.265 + AAC），否则下出来合不上，不如不给这个选项。
 */

package com.yunx.app.data.network.video

import com.farimarwat.commons.VideoFormat
import com.farimarwat.commons.VideoInfo
import com.yunx.app.R
import com.yunx.app.data.download.DownloadPathPolicy
import com.yunx.app.util.AppStrings

object YtDlpParser {

    /** 单文件格式最多给几条（1080 / 720 / 480 之类，给多了选择困难） */
    private const val MAX_PROGRESSIVE = 3

    /** 直链请求头里只留这几个：yt-dlp 返回的 http_headers 还带 Accept-Encoding 等，下载器用不上 */
    private val KEEP_HEADERS = setOf("user-agent", "referer", "origin", "cookie", "accept", "accept-language")

    /**
     * 把 yt-dlp 的元数据转成站内结果模型。
     *
     * @param sourceUrl 用户粘贴的原始地址（info 里没有 webpage_url 时兜底）
     * @throws VideoParseException 一个可下载的格式都没挑出来
     */
    fun toResult(info: VideoInfo, sourceUrl: String): VideoParseResult {
        val title = (info.fulltitle ?: info.title).orEmpty().trim()
        val base = DownloadPathPolicy.sanitizeName(title).take(80)
            .ifBlank { "ytdlp_${info.id.orEmpty().ifBlank { "video" }}" }
        val fallbackHeaders = pickHeaders(info.httpHeaders)
        val formats = info.formats.orEmpty()

        val progressive = formats.filter { it.isProgressive() }
        val videoOnly = formats.filter { it.isVideoOnly() }
        val audioOnly = formats.filter { it.isAudioOnly() }

        val medias = mutableListOf<VideoMedia>()

        // 1) 音视频分离的高清：只有 H.264/H.265 + AAC 能被现有合轨器接受
        val muxVideo = videoOnly
            .filter { it.url != null }
            .filter { it.isMuxableVideo() }
            .maxByOrNull { it.height }
        val muxAudio = audioOnly
            .filter { it.url != null }
            .filter { it.isMuxableAudio() }
            .maxByOrNull { it.abr.coerceAtLeast(it.tbr) }
        if (muxVideo != null && muxAudio != null && muxVideo.height > 0) {
            medias += VideoMedia(
                url = muxVideo.url.orEmpty(),
                kind = VideoMediaKind.VIDEO,
                fileName = "${base}_${muxVideo.height}P.mp4",
                size = sizeOf(muxVideo),
                headers = pickHeaders(muxVideo.httpHeaders).ifEmpty { fallbackHeaders },
                quality = "${muxVideo.height}P",
                audioUrl = muxAudio.url.orEmpty(),
                audioHeaders = pickHeaders(muxAudio.httpHeaders).ifEmpty { fallbackHeaders }
            )
        }

        // 2) 单文件格式，按清晰度去重取前几条
        progressive
            .filter { it.url != null && it.height > 0 }
            .sortedByDescending { it.height }
            .distinctBy { it.height }
            .filter { f -> medias.none { it.quality.startsWith("${f.height}P") } }
            .take(MAX_PROGRESSIVE)
            .forEach { f ->
                val ext = f.ext?.takeIf { it.isNotBlank() } ?: "mp4"
                val url = f.url.orEmpty()
                medias += VideoMedia(
                    url = url,
                    kind = VideoMediaKind.VIDEO,
                    fileName = "${base}_${f.height}P.$ext",
                    size = sizeOf(f),
                    isHls = url.contains(".m3u8", ignoreCase = true),
                    headers = pickHeaders(f.httpHeaders).ifEmpty { fallbackHeaders },
                    quality = "${f.height}P"
                )
            }

        // 3) 没给 formats（单格式站点）：直接用顶层 url
        // ★ info 是别的模块里的类，属性是 public API，编译器不给做 smart cast —— 先落成局部变量
        val topUrl = info.url.orEmpty()
        if (medias.isEmpty() && topUrl.isNotBlank()) {
            val ext = info.ext?.takeIf { it.isNotBlank() } ?: "mp4"
            medias += VideoMedia(
                url = topUrl,
                kind = VideoMediaKind.VIDEO,
                fileName = "$base.$ext",
                size = info.fileSize.takeIf { it > 0 } ?: info.fileSizeApproximate.takeIf { it > 0 } ?: -1L,
                isHls = topUrl.contains(".m3u8", ignoreCase = true),
                headers = fallbackHeaders,
                quality = info.resolution.orEmpty()
            )
        }

        // 4) 纯音频站点（播客、音乐）：给一条音频条目，下载器会直接存音频
        if (medias.isEmpty()) {
            val a = audioOnly.filter { it.url != null }.maxByOrNull { it.abr.coerceAtLeast(it.tbr) }
            if (a != null) {
                medias += VideoMedia(
                    url = a.url.orEmpty(),
                    kind = VideoMediaKind.AUDIO,
                    fileName = "$base.${a.ext?.takeIf { it.isNotBlank() } ?: "m4a"}",
                    size = sizeOf(a),
                    headers = pickHeaders(a.httpHeaders).ifEmpty { fallbackHeaders },
                    quality = if (a.abr > 0) "${a.abr}kbps" else ""
                )
            }
        }

        if (medias.isEmpty()) {
            throw VideoParseException(
                VideoParseErrorKind.UNSUPPORTED,
                AppStrings.get(R.string.er_ytdlp_no_format)
            )
        }

        // 合轨条目排最前（清晰度最高），其余按原顺序
        val sorted = medias.sortedByDescending { it.quality.takeWhile { c -> c.isDigit() }.toIntOrNull() ?: 0 }

        return VideoParseResult(
            platform = VideoPlatform.YTDLP,
            title = title.ifBlank { base },
            author = info.uploader ?: info.uploaderId.orEmpty(),
            avatar = "",
            cover = info.thumbnail.orEmpty(),
            text = info.description.orEmpty().take(500),
            url = info.webpageUrl ?: sourceUrl,
            medias = sorted,
            notice = if (sorted.any { it.audioUrl.isNotBlank() }) {
                // 高清是音视频分离的两路流：告知用户下载后会合并，避免以为下错了
                AppStrings.get(R.string.rs_ytdlp_merge_notice)
            } else {
                ""
            }
        )
    }

    private fun VideoFormat.isProgressive(): Boolean {
        val v = vcodec.orEmpty()
        val a = acodec.orEmpty()
        return v.isNotBlank() && v != "none" && a.isNotBlank() && a != "none"
    }

    private fun VideoFormat.isVideoOnly(): Boolean {
        val v = vcodec.orEmpty()
        val a = acodec.orEmpty()
        return v.isNotBlank() && v != "none" && (a.isBlank() || a == "none")
    }

    private fun VideoFormat.isAudioOnly(): Boolean {
        val v = vcodec.orEmpty()
        val a = acodec.orEmpty()
        return (v.isBlank() || v == "none") && a.isNotBlank() && a != "none"
    }

    /**
     * 能被 `DashMuxer` 合进 mp4 的视频轨：只认 H.264 / H.265。
     *
     * 合轨器是 MediaExtractor + MediaMuxer 逐样本重封装，不转码 ——
     * VP9 / AV1 塞不进 MP4 容器，opus 音频同理，所以这些格式宁可不提供。
     */
    private fun VideoFormat.isMuxableVideo(): Boolean {
        val v = vcodec.orEmpty().lowercase()
        return v.startsWith("avc1") || v.startsWith("h264") || v.startsWith("hev1") || v.startsWith("hvc1")
    }

    private fun VideoFormat.isMuxableAudio(): Boolean {
        val a = acodec.orEmpty().lowercase()
        return a.startsWith("mp4a") || a.startsWith("aac")
    }

    private fun sizeOf(f: VideoFormat): Long =
        f.fileSize.takeIf { it > 0 } ?: f.fileSizeApproximate.takeIf { it > 0 } ?: -1L

    private fun pickHeaders(raw: Map<String, String>?): Map<String, String> {
        if (raw.isNullOrEmpty()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        raw.forEach { (k, v) ->
            if (v.isNotBlank() && k.lowercase() in KEEP_HEADERS) out[k] = v
        }
        return out
    }
}
