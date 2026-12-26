/*
 * 学通导航 - 网页请求记录（0.1.83）
 *
 * 给「从登录站点生成书源」用：全屏浏览器（FullWebScreen）打开站点时，通过注入的 JS 钩子
 * 记录页面发出的 XHR/fetch（方法、地址、请求体、响应文本），只留最近 60 条在内存里。
 * 只记录网页自己发出的请求，不碰输入框里的内容（不读密码），退出全屏后可供探测接口用。
 */

package com.yunx.app.data.book

import android.webkit.JavascriptInterface

/** 一条网页请求记录 */
data class NetEntry(
    val method: String,
    val url: String,
    val body: String = "",
    val resp: String = "",
    val ts: Long = 0L
)

object NetRecorder {
    private const val MAX = 60
    private val list = java.util.Collections.synchronizedList(ArrayList<NetEntry>())

    fun clear() = list.clear()

    fun add(e: NetEntry) {
        synchronized(list) {
            list.add(e)
            while (list.size > MAX) list.removeAt(0)
        }
    }

    fun onNet(method: String, url: String, body: String, resp: String) {
        add(NetEntry(method = method.ifBlank { "GET" }, url = url, body = body, resp = resp, ts = System.currentTimeMillis()))
    }

    fun snapshot(): List<NetEntry> = synchronized(list) { list.toList() }
}

/** 注入给页面的 JS 接口（window.YZNetLog.onNet(...)）；只往 NetRecorder 里追加记录 */
class NetJsBridge {
    @JavascriptInterface
    fun onNet(method: String?, url: String?, body: String?, resp: String?) {
        runCatching {
            NetRecorder.onNet(method.orEmpty(), url.orEmpty(), body.orEmpty(), resp.orEmpty())
        }
    }
}

/** 注入到页面里的钩子脚本：包住 XMLHttpRequest.open/send 与 window.fetch，把请求与响应文本发给 YZNetLog */
const val NET_HOOK_JS = """
(function(){
  try {
    if (window.__yzNetHooked) return; window.__yzNetHooked = true;
    var XO = XMLHttpRequest.prototype.open, XS = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function(m, u){ try{ this.__yzM = m; this.__yzU = u; }catch(e){} return XO.apply(this, arguments); };
    XMLHttpRequest.prototype.send = function(b){
      try{
        var self = this;
        self.addEventListener('load', function(){
          try{ window.YZNetLog && YZNetLog.onNet(self.__yzM || 'GET', String(self.__yzU || ''), typeof b === 'string' ? b : '', String(self.responseText || '').slice(0, 30000)); }catch(e){}
        });
      }catch(e){}
      return XS.apply(this, arguments);
    };
    var F = window.fetch;
    if (F) {
      window.fetch = function(input, init){
        var u = (typeof input === 'string') ? input : ((input && input.url) || '');
        var m = (init && init.method) || 'GET';
        var b = (init && init.body) ? String(init.body) : '';
        return F.apply(this, arguments).then(function(r){
          try{ r.clone().text().then(function(t){ try{ window.YZNetLog && YZNetLog.onNet(m, u, b, t.slice(0, 30000)); }catch(e){} }); }catch(e){}
          return r;
        });
      };
    }
  } catch(e) {}
})();
"""
