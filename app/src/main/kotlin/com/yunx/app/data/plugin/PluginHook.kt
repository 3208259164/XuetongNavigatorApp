/*
 * 学通导航 - 网页 WebView 的 JS 插件注入口（0.1.90）
 *
 * 之前插件注入只做在 FullWebScreen（公版电子书点原文、站点登录用），导航里点开的站点
 * 走的是 WebViewActivity，没有接，插件在那边不生效。这里抽成一份公共的：所有给用户浏览
 * 网页的 WebView 创建后调 attach、页面加载完成调 onPageFinished，注入行为完全一致。
 *
 * 做法：给 WebView 挂 GM 桥（__navGM），按每个启用插件的 @match origin 用
 * WebViewCompat.addDocumentStartJavaScript 在文档开始时注入；onPageFinished 再兜底一次
 * （JS 侧 __navGmLoaded 防重复）。只对 http/https 的页面生效。
 */

package com.yunx.app.data.plugin

import android.content.Context
import android.webkit.WebView
import androidx.webkit.WebViewCompat

object PluginHook {

    /** 在 WebView 创建后、loadUrl 之前调用 */
    fun attach(web: WebView, ctx: Context) {
        runCatching { web.addJavascriptInterface(GmBridge(ctx) { web }, "__navGM") }
        registerDocumentStart(web, ctx)
    }

    /** 页面加载完成时调用（兜底注入；本地页面与 about:blank 不注入） */
    fun onPageFinished(web: WebView, url: String, ctx: Context) {
        if (!url.startsWith("http://") && !url.startsWith("https://")) return
        runCatching {
            val list = PluginStore.matchForUrl(ctx, url)
            if (list.isEmpty()) return@runCatching
            val sb = StringBuilder()
            list.forEach { pl ->
                val code = PluginStore.codeOf(ctx, pl.id)
                if (code.isNotBlank()) sb.append(GmScript.scriptFor(pl.id, pl.runAt, code))
            }
            if (sb.isNotEmpty()) web.evaluateJavascript(sb.toString(), null)
        }
    }

    private fun registerDocumentStart(web: WebView, ctx: Context) {
        runCatching {
            val list = PluginStore.load(ctx).filter { it.enabled }
            list.forEach { p ->
                val code = PluginStore.codeOf(ctx, p.id)
                if (code.isBlank()) return@forEach
                val meta = p.toMeta()
                val rules = (meta.matches + meta.includes).flatMap { UserscriptMetaParser.originRules(it) }.toSet()
                if (rules.isEmpty()) return@forEach
                val js = GmScript.scriptFor(p.id, p.runAt, code)
                runCatching { WebViewCompat.addDocumentStartJavaScript(web, js, rules) }
            }
        }
    }
}
