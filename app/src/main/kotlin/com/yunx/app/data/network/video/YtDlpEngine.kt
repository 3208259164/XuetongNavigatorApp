/*
 * Xuetong Navigator - 通用解析引擎（yt-dlp）封装
 *
 * 基于 YoutubeDl-Boom（https://github.com/farimarwat/YoutubeDl-Boom，
 * 上游 youtubedl-android），在设备上直接执行 yt-dlp，支持它覆盖的上千个站点。
 *
 * 设计约定：
 * - 只有这一个对象持有初始化状态：yt-dlp 首次运行要解压 Python 与 ffmpeg（数秒到十几秒），
 *   并发调用必须共用同一个初始化过程，不能各自 init 一遍。
 * - 解析走 `--dump-json`，只拿元数据与直链，**不在 App 里下载**：直链交给现有的下载器，
 *   进度、目录、合轨、断点续传全部复用既有实现，不另起一套下载逻辑。
 * - 所有失败都包成 VideoParseException，交给上层决定文案。
 * - Context 由 [install] 一次注入（与 HeadlessWebView 同一惯例），调用方不必层层传参。
 */

package com.yunx.app.data.network.video

import android.content.Context
import com.farimarwat.commons.UpdateChannel
import com.farimarwat.commons.VideoInfo
import com.farimarwat.commons.YoutubeDLRequest
import com.farimarwat.library.YoutubeDL
import com.yunx.app.R
import com.yunx.app.data.network.HttpClients
import com.yunx.app.util.AppStrings
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

object YtDlpEngine {

    /** 引擎状态，供界面显示（解析页提示 / 诊断报告） */
    enum class State { IDLE, PREPARING, READY, FAILED }

    @Volatile
    var state: State = State.IDLE
        private set

    /** 最近一次失败原因（原始异常文本，仅用于诊断日志，不直接展示给用户） */
    @Volatile
    var lastError: String = ""
        private set

    @Volatile
    private var appContext: Context? = null

    /** 正在进行中的初始化；并发调用共用它，避免重复解压 */
    private var pending: CompletableDeferred<Boolean>? = null
    private val lock = Any()

    /** 由 `YunXApp.onCreate` 调用一次 */
    fun install(context: Context) {
        appContext = context.applicationContext
    }

    fun isReady(): Boolean = state == State.READY

    /**
     * 确保引擎可用。
     *
     * @return true = 已就绪；false = 未装配 / 初始化失败 / 超时（原因在 [lastError]）
     */
    suspend fun ensureReady(): Boolean {
        if (state == State.READY) return true
        val ctx = appContext ?: return false
        val deferred = synchronized(lock) {
            pending ?: CompletableDeferred<Boolean>().also { d ->
                pending = d
                state = State.PREPARING
                try {
                    YoutubeDL.init(
                        appContext = ctx,
                        // ffmpeg 必须有：YouTube 等平台的 1080P 是音视频分离的，合轨靠它
                        withFfmpeg = true,
                        withAria2c = false,
                        onSuccess = {
                            state = State.READY
                            lastError = ""
                            d.complete(true)
                        },
                        onError = { err ->
                            state = State.FAILED
                            lastError = err.message ?: err.toString()
                            d.complete(false)
                        }
                    )
                } catch (t: Throwable) {
                    state = State.FAILED
                    lastError = t.message ?: t.toString()
                    d.complete(false)
                }
            }
        }
        // 首次解压 Python + ffmpeg 在低端机上可能接近一分钟，给足三分钟
        val ok = withTimeoutOrNull(180_000L) { deferred.await() }
        if (ok != true) {
            if (ok == null) {
                state = State.FAILED
                lastError = "引擎准备超时"
            }
            synchronized(lock) {
                if (pending === deferred) pending = null
            }
            return false
        }
        return true
    }

    /**
     * 取一条链接的元数据（不下载）。
     *
     * @throws VideoParseException 引擎不可用 / 超时 / yt-dlp 报不支持
     */
    suspend fun probe(url: String, timeoutMs: Long = 150_000L): VideoInfo {
        if (!ensureReady()) {
            throw VideoParseException(
                VideoParseErrorKind.UNSUPPORTED,
                AppStrings.get(R.string.er_ytdlp_engine_failed)
            )
        }
        return try {
            withTimeoutOrNull(timeoutMs) { requestInfo(url) }
                ?: throw VideoParseException(
                    VideoParseErrorKind.NETWORK,
                    AppStrings.get(R.string.er_ytdlp_timeout)
                )
        } catch (e: VideoParseException) {
            throw e
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Throwable) {
            val raw = e.message.orEmpty()
            // yt-dlp 对不认识的站点固定输出 Unsupported URL / is not a valid URL
            val unsupported = raw.contains("Unsupported URL", true) ||
                raw.contains("is not a valid URL", true) ||
                raw.contains("No video formats found", true)
            throw VideoParseException(
                if (unsupported) VideoParseErrorKind.UNSUPPORTED else VideoParseErrorKind.NETWORK,
                if (unsupported) AppStrings.get(R.string.er_ytdlp_unsupported) else raw.ifBlank {
                    AppStrings.get(R.string.em_parse_failed)
                }
            )
        }
    }

    private suspend fun requestInfo(url: String): VideoInfo =
        suspendCancellableCoroutine { cont ->
            val request = YoutubeDLRequest(url)
                .addOption("--no-playlist")
                .addOption("--no-warnings")
                .addOption("--socket-timeout", "20")
                .addOption("--retries", "2")
            // 走 App 设置里的代理：国外平台（YouTube / 推特 / IG）在国内必须借代理
            HttpClients.proxyUrl()?.let { request.addOption("--proxy", it) }
            try {
                YoutubeDL.getInfo(
                    request = request,
                    onSuccess = { info -> if (cont.isActive) cont.resume(info) },
                    onError = { err -> if (cont.isActive) cont.resumeWithException(err) }
                )
            } catch (t: Throwable) {
                if (cont.isActive) cont.resumeWithException(t)
            }
        }

    /** 内置 yt-dlp 的版本号（形如 2026.10.26），取不到返回空串 */
    fun versionName(): String =
        appContext?.let { ctx -> runCatching { YoutubeDL.versionName(ctx) ?: "" }.getOrDefault("") }.orEmpty()

    /**
     * 联网更新 yt-dlp 本体。站点改版频繁，官方建议每天检查一次。
     *
     * @return 更新后的版本号；失败或本来就最新返回 null（不抛异常，调用方静默处理即可）
     */
    suspend fun update(): String? {
        if (!ensureReady()) return null
        val ctx = appContext ?: return null
        return runCatching {
            var changed = false
            YoutubeDL.updateYoutubeDL(
                appContext = ctx,
                updateChannel = UpdateChannel.STABLE,
                onSuccess = { status ->
                    changed = status != com.farimarwat.commons.UpdateStatus.ALREADY_UP_TO_DATE
                },
                onError = { lastError = it.message ?: it.toString() }
            )
            if (changed) versionName() else null
        }.getOrNull()
    }
}
