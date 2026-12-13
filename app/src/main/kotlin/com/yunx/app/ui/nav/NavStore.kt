/*
 * 学通导航 - 基于 YunX (云析) 修改
 * 原项目 Copyright (C) 2026 CYQawa，AGPL-3.0
 * 本文件同样以 AGPL-3.0 授权
 */

package com.yunx.app.ui.nav

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * 导航数据存取：内置 assets 兜底 + 远程静默增量更新。
 *
 * 优先级：私有目录缓存 > assets 内置。
 * 每次进导航页时后台比对远程 data/links.json 的 updated 字段，
 * 有更新就落盘，下次进来用新的。失败一律静默，不影响使用。
 */
object NavStore {

    // 依次尝试：GitHub Pages 国内常连不上，用 jsDelivr 兜底。
    // jsDelivr 的 @main 有 CDN 缓存，但下面按 updated 比对，晚一点也能更新到。
    private val REMOTE_URLS = listOf(
        "https://3208259164.github.io/XuetongNavigator/data/links.json",
        "https://cdn.jsdelivr.net/gh/3208259164/XuetongNavigator@main/data/links.json"
    )
    private const val CACHE_NAME = "nav_links.json"

    private fun cacheFile(ctx: Context) = File(ctx.filesDir, CACHE_NAME)

    /** 包内站点数据（完整快照，离线可用） */
    private fun bundledText(ctx: Context): String {
        val paths = listOf("data/links.json", "nav/links.json")
        for (p in paths) {
            runCatching {
                return ctx.assets.open(p).bufferedReader(Charsets.UTF_8).use { it.readText() }
            }
        }
        return "{\"count\":0,\"links\":[]}"
    }

    /** 读取包内任意数据文件（书库、指南、隐私专题、巡检基线） */
    fun assetText(ctx: Context, name: String): String = runCatching {
        ctx.assets.open("data/" + name).bufferedReader(Charsets.UTF_8).use { it.readText() }
    }.getOrDefault("")

    /** 当前生效的数据文本：缓存与包内取较新的一份 */
    fun readText(ctx: Context): String {
        val bundled = bundledText(ctx)
        val f = cacheFile(ctx)
        if (f.exists() && f.length() > 1024L) {
            runCatching {
                val cached = f.readText()
                val cUp = JSONObject(cached).optString("updated", "")
                val bUp = JSONObject(bundled).optString("updated", "")
                // 包内数据比缓存新（刚升级 App 就是这种情况），用包内的并丢掉旧缓存，
                // 否则升级后仍会拿上次运行留下的旧数据，表现为链接改了却不生效。
                if (bUp.isNotEmpty() && bUp > cUp) {
                    f.delete()
                    return bundled
                }
                return cached
            }
        }
        return bundled
    }

    /** 当前数据的时间标记 */
    fun localUpdated(ctx: Context): String = runCatching {
        JSONObject(readText(ctx)).optString("updated", "")
    }.getOrDefault("")

    /** 当前数据条数 */
    fun localCount(ctx: Context): Int = runCatching {
        JSONObject(readText(ctx)).optInt("count", 0)
    }.getOrDefault(0)

    /**
     * 尝试拉远程数据。返回 true 表示已写入新数据（调用方应重新加载列表）。
     * 网络不通 / 超时 / 解析失败都返回 false，不抛异常。
     */
    suspend fun refresh(ctx: Context): Boolean = withContext(Dispatchers.IO) {
        for (remote in REMOTE_URLS) {
            val ok = runCatching { fetchOnce(ctx, remote) }.getOrDefault(false)
            if (ok) return@withContext true
        }
        false
    }

    /** 拉一个源，成功写入返回 true */
    private fun fetchOnce(ctx: Context, remote: String): Boolean {
        val conn = (URL(remote).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8000
            readTimeout = 15000
            requestMethod = "GET"
            setRequestProperty("Cache-Control", "no-cache")
            setRequestProperty("User-Agent", "XuetongNavigator")
        }
        val text = try {
            conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            conn.disconnect()
        }
        if (text.length < 1024) return false
        val obj = JSONObject(text)
        val remoteUpdated = obj.optString("updated", "")
        val remoteCount = obj.optInt("count", 0)
        if (remoteCount <= 0) return false
        val cur = localUpdated(ctx)
        if (remoteUpdated.isNotEmpty() && remoteUpdated == cur) return false
        // updated 相同但条数变了（例如同一天多次改动），也更新
        if (remoteUpdated == cur && remoteCount == localCount(ctx)) return false
        cacheFile(ctx).writeText(text)
        return true
    }

    /**
     * App 版本号变化时清掉上次运行写入的缓存。
     * 只比 updated 日期不够：同一天多次改数据时分不出来，
     * 表现为升级后仍然读旧数据（链接改了却不生效）。
     */
    fun ensureFreshBundle(ctx: Context) {
        runCatching {
            val sp = ctx.getSharedPreferences("nav_store", Context.MODE_PRIVATE)
            @Suppress("DEPRECATION")
            val cur = ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionCode.toLong()
            val last = sp.getLong("version_code", 0L)
            if (cur != last) {
                resetCache(ctx)
                sp.edit().putLong("version_code", cur).apply()
            }
        }
    }

    /** 清掉缓存，回到内置数据 */
    fun resetCache(ctx: Context) {
        runCatching { cacheFile(ctx).delete() }
    }
}
