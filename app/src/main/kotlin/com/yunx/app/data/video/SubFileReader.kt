/*
 * 学通导航 - 订阅文件的流式读取（0.1.103）
 *
 * 解决两件事：
 *   1. 原来的文件导入用 contentResolver.openInputStream(uri).readBytes() 一次读完再判断大小，
 *      超过 5MB 直接丢弃（msg=文件读取失败，或超过 5MB），几十 MB 的 TVBox 大清单根本导不进来；
 *   2. 一次读进 ByteArray 再转 String 会翻倍占内存，大文件容易 OOM。
 *
 * 成熟做法（参考 Android 官方对 SAF/ContentResolver 的用法与常见大文本导入实现）：
 *   - 用 ContentResolver.openInputStream 拿流（SAF 不需要存储权限，也能读云盘文档提供器）；
 *   - BufferedInputStream 采样前 64KB 判断编码：有 BOM 按 BOM；否则先严格试 UTF-8，失败按 GB18030（GBK 超集）；
 *   - 计数流报进度（界面显示已读/总大小），超 1GB 才当误选文件拦截；
 *   - 解析器边读边吐结果（VideoParsers.parseSubscription(Reader)），内存只看条目数，不看文件大小。
 * 本文件是纯 java.io 实现，不依赖 Android API，可直接进 JVM 单测。
 */

package com.yunx.app.data.video

import java.io.BufferedInputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

object SubFileReader {

    /** 安全上限：防误选系统镜像/视频之类的超大文件；流式解析下内存与文件大小无关，1GB 只是保护值 */
    const val MAX_BYTES = 1024L * 1024 * 1024

    private const val SAMPLE = 64 * 1024

    /** 计数流：给界面报进度；超过上限时置 exceeded 并抛 IOException */
    class CountingInputStream(private val input: InputStream, private val maxBytes: Long = MAX_BYTES) : FilterInputStream(input) {
        @Volatile
        var count: Long = 0
            private set

        @Volatile
        var exceeded: Boolean = false
            private set

        private fun add(n: Long) {
            count += n
            if (count > maxBytes) {
                exceeded = true
                throw IOException("file exceeds limit of " + (maxBytes / 1024 / 1024) + "MB")
            }
        }

        override fun read(): Int {
            val b = super.read()
            if (b >= 0) add(1)
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val n = super.read(b, off, len)
            if (n > 0) add(n.toLong())
            return n
        }

        override fun skip(n: Long): Long {
            val s = super.skip(n)
            if (s > 0) add(s)
            return s
        }
    }

    private fun isStrictUtf8(bytes: ByteArray, len: Int): Boolean {
        val dec = StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return runCatching { dec.decode(ByteBuffer.wrap(bytes, 0, len)) }.isSuccess
    }

    /**
     * 采样判断编码，返回 (编码, BOM 字节数)。
     * truncated 表示采样是从更大文件头部截下来的，末尾可能切在多字节字符中间，要退 1~3 字节再试 UTF-8。
     */
    fun detectCharset(sample: ByteArray, truncated: Boolean = false): Pair<Charset, Int> {
        if (sample.size >= 3 && sample[0] == 0xEF.toByte() && sample[1] == 0xBB.toByte() && sample[2] == 0xBF.toByte())
            return StandardCharsets.UTF_8 to 3
        if (sample.size >= 2 && sample[0] == 0xFF.toByte() && sample[1] == 0xFE.toByte())
            return StandardCharsets.UTF_16LE to 2
        if (sample.size >= 2 && sample[0] == 0xFE.toByte() && sample[1] == 0xFF.toByte())
            return StandardCharsets.UTF_16BE to 2
        val cuts = if (truncated) intArrayOf(sample.size, sample.size - 1, sample.size - 2, sample.size - 3)
        else intArrayOf(sample.size)
        for (cut in cuts) {
            if (cut > 0 && isStrictUtf8(sample, cut)) return StandardCharsets.UTF_8 to 0
        }
        // 中文文本常见 GBK；GB18030 是 GBK 的超集，两者都能解
        val gb = runCatching { Charset.forName("GB18030") }.getOrNull()
        return (gb ?: StandardCharsets.ISO_8859_1) to 0
    }

    /**
     * 把字节流包成按识别出的编码解码的 Reader，并跳过 BOM。
     * onCounter 回调拿到计数流（界面用来显示已读字节数）。调用方负责 close 返回的 Reader。
     */
    fun openReader(raw: InputStream, onCounter: (CountingInputStream) -> Unit = {}): Reader {
        val buffered = BufferedInputStream(raw, 128 * 1024)
        buffered.mark(SAMPLE + 16)
        val head = ByteArray(SAMPLE)
        var got = 0
        while (got < SAMPLE) {
            val n = buffered.read(head, got, SAMPLE - got)
            if (n < 0) break
            got += n
        }
        buffered.reset()
        val sample = head.copyOf(got)
        val (cs, bom) = detectCharset(sample, got == SAMPLE)
        val counting = CountingInputStream(buffered)
        if (bom > 0) counting.skip(bom.toLong())
        onCounter(counting)
        return InputStreamReader(counting, cs)
    }
}
