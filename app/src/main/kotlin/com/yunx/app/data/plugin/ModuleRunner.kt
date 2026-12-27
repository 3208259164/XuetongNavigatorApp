/*
 * 学通导航 - 模块式插件运行器（0.1.88）
 *
 * 除了改页面，插件还可以当数据源：脚本里写 window.NAVPLUGIN = { id, name, search(q), detail(url) }。
 *  - search(q) 返回 [{ title, author, url, note }]（可为 Promise）；
 *  - detail(url) 返回 [{ name, url }] 下载候选（可为 Promise）。
 * App 用一个隐藏 WebView 加载所有启用中的插件并收集各自的 NAVPLUGIN，检测到就按模块用：
 * 搜索时并进公版电子书结果，点下载时调 detail 列表，选中后走 GM_download（带站点登录态）落盘。
 * 模块插件由用户自己安装；App 不内置任何模块与站点规则。
 */

package com.yunx.app.data.plugin

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.WebView
import android.webkit.WebViewClient
import com.yunx.app.data.book.BookHit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/** 模块插件搜索结果里 source 的前缀（module:<插件 id>） */
private const val MODULE_PREFIX = "module:"

class ModuleRunner(private val ctx: Context) {

    private var web: WebView? = null
    private var loaded = false
    private var injected = false
    private val main = Handler(Looper.getMainLooper())
    private val pending = ConcurrentHashMap<String, CompletableDeferred<String>>()
    private val seq = AtomicInteger(0)

    inner class Bridge {
        @JavascriptInterface
        fun onResult(id: String, json: String) {
            pending.remove(id)?.complete(json)
        }

        @JavascriptInterface
        fun onError(id: String, msg: String) {
            PluginLogs.add("[模块] " + msg.take(200))
            pending.remove(id)?.complete("")
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    fun attach(w: WebView) {
        if (web != null) return
        web = w
        w.settings.javaScriptEnabled = true
        w.settings.domStorageEnabled = true
        runCatching { w.addJavascriptInterface(GmBridge(ctx) { w }, "__navGM") }
        runCatching { w.addJavascriptInterface(Bridge(), "__navModule") }
        w.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                loaded = true
            }
        }
        w.loadDataWithBaseURL(
            "https://localhost/",
            "<!doctype html><html><head><meta charset=\"utf-8\"></head><body></body></html>",
            "text/html", "utf-8", null
        )
    }

    fun detach() {
        web = null
        loaded = false
        injected = false
    }

    /** 注入 GM 垫片 + 模块调用助手 + 每个启用插件（把各自的 NAVPLUGIN 收进 window.__navModules[插件 id]） */
    private fun injectAll() {
        val w = web ?: return
        if (injected) return
        injected = true
        val sb = StringBuilder()
        sb.append(GmScript.SHIM_JS)
        sb.append(MODULE_SHIM_JS)
        PluginStore.load(ctx).filter { it.enabled }.forEach { p ->
            val code = PluginStore.codeOf(ctx, p.id)
            if (code.isBlank()) return@forEach
            val q = JSONObject.quote(p.id)
            sb.append("\n;(function(){ if (!window.__navGmLoaded) window.__navGmLoaded = {}; if (window.__navGmLoaded[")
                .append(q).append("]) return; window.__navGmLoaded[").append(q).append("] = 1; try { ")
            sb.append(code)
            sb.append(" } catch (e) { try { window.__navGM && window.__navGM.log('模块插件出错: ' + e); } catch (_) {} } ")
            sb.append("try { if (window.NAVPLUGIN) { window.__navModules = window.__navModules || {}; window.__navModules[")
                .append(q).append("] = window.NAVPLUGIN; window.NAVPLUGIN = undefined; } } catch (e) { } })();\n")
        }
        main.post { runCatching { w.evaluateJavascript(sb.toString(), null) } }
    }

    private suspend fun call(expr: String, timeoutMs: Long): String? {
        val w = web ?: return null
        if (!loaded) return null
        val id = "m" + seq.incrementAndGet()
        val d = CompletableDeferred<String>()
        pending[id] = d
        val js = "(function(){ try { " + expr.replace("__ID__", id) +
            " } catch (e) { try { window.__navModule.onError('" + id + "', String(e)); } catch (_) { } } })();"
        main.post { runCatching { w.evaluateJavascript(js, null) } }
        val res = withTimeoutOrNull(timeoutMs) { d.await() }
        pending.remove(id)
        return res
    }

    /** 所有模块插件的 search 结果合并；source = module:<插件 id>，供点下载时找回模块 */
    suspend fun search(q: String): List<BookHit> {
        if (!loaded) return emptyList()
        injectAll()
        val json = call("window.__navModuleSearch(" + JSONObject.quote(q) + ", '__ID__');", 10_000) ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<BookHit>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            if (title.isBlank()) continue
            val modId = o.optString("moduleId").trim()
            val modName = o.optString("module").trim().ifBlank { "模块" }
            out.add(
                BookHit(
                    source = MODULE_PREFIX + modId,
                    sourceName = modName,
                    title = title,
                    meta = o.optString("author").trim(),
                    snippet = o.optString("note").trim().take(120),
                    openUrl = o.optString("url").trim()
                )
            )
        }
        return out
    }

    /** 取某条结果的下载候选：name 到 url 的列表 */
    suspend fun detail(moduleId: String, url: String): List<Pair<String, String>> {
        if (!loaded) return emptyList()
        injectAll()
        val json = call(
            "window.__navModuleDetail(" + JSONObject.quote(moduleId) + "," + JSONObject.quote(url) + ", '__ID__');",
            10_000
        ) ?: return emptyList()
        val arr = runCatching { JSONArray(json) }.getOrNull() ?: return emptyList()
        val out = ArrayList<Pair<String, String>>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val u = o.optString("url").trim()
            if (u.isBlank()) continue
            out.add(o.optString("name").trim().ifBlank { "文件 " + (i + 1) } to u)
        }
        return out
    }

    /** 走模块插件自己的 GM_download 下载（带站点登录态，落 App 的保存通道） */
    suspend fun download(url: String, name: String): Boolean {
        if (!loaded) return false
        injectAll()
        val json = call(
            "window.__navModuleDownload(" + JSONObject.quote(url) + "," + JSONObject.quote(name) + ", '__ID__');",
            120_000
        ) ?: return false
        return runCatching { JSONObject(json).optBoolean("ok", false) }.getOrDefault(false)
    }

    companion object {
        const val PREFIX = MODULE_PREFIX
        fun moduleIdOf(source: String): String = source.removePrefix(MODULE_PREFIX)

        /** 模块调用助手：按 id 找各自的 NAVPLUGIN，收集 search / detail / download 结果 */
        val MODULE_SHIM_JS: String = """
(function(){
  window.__navModules = window.__navModules || {};
  window.__navModuleSearch = function(q, id){
    var mods = window.__navModules || {};
    var keys = Object.keys(mods);
    if (!keys.length) { try { window.__navModule.onResult(id, '[]'); } catch (e) { } return; }
    var out = [];
    var left = keys.length;
    function done(){ left--; if (left <= 0) { try { window.__navModule.onResult(id, JSON.stringify(out)); } catch (e) { } } }
    keys.forEach(function(k){
      var P = mods[k];
      if (!P || typeof P.search !== 'function') { done(); return; }
      var name = (P && P.name) ? String(P.name) : k;
      try {
        Promise.resolve(P.search(q)).then(function(r){
          if (r && r.length) {
            for (var i = 0; i < r.length; i++) {
              var x = r[i];
              if (!x || !x.title) continue;
              out.push({ title: String(x.title), author: x.author ? String(x.author) : '', url: x.url ? String(x.url) : '', note: x.note ? String(x.note) : '', module: name, moduleId: k });
            }
          }
          done();
        }).catch(function(e){ try { window.__navGM && window.__navGM.log('模块 ' + k + ' 搜索出错: ' + e); } catch (_) { } done(); });
      } catch (e) { done(); }
    });
  };
  window.__navModuleDetail = function(moduleId, url, id){
    var P = (window.__navModules || {})[moduleId];
    if (!P || typeof P.detail !== 'function') { try { window.__navModule.onResult(id, '[]'); } catch (e) { } return; }
    try {
      Promise.resolve(P.detail(url)).then(function(r){
        try { window.__navModule.onResult(id, JSON.stringify(r || [])); } catch (e) { }
      }).catch(function(e){ try { window.__navModule.onError(id, String(e)); } catch (_) { } });
    } catch (e) { try { window.__navModule.onError(id, String(e)); } catch (_) { } }
  };
  window.__navModuleDownload = function(url, name, id){
    try {
      window.GM_download({
        url: url,
        name: name || '',
        onload: function(r){ try { window.__navModule.onResult(id, JSON.stringify({ ok: true, path: (r && r.path) || '' })); } catch (e) { } },
        onerror: function(r){ try { window.__navModule.onError(id, (r && r.error) || '下载失败'); } catch (e) { } }
      });
    } catch (e) { try { window.__navModule.onError(id, String(e)); } catch (_) { } }
  };
})();
"""
    }
}
