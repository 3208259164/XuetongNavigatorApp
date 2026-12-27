/*
 * 学通导航 - 网页显示修补（0.1.91）
 *
 * 有的镜像站把缺失的图片换成了写着 Placeholder 的占位图，并拿它当整页背景平铺；
 * 页面还带表格红边框。这里给这类站点补一小段脚本（按图片像素内容识别占位图，
 * 不按文件名写死，站内换占位图文件也能识别），去掉占位背景、隐藏占位图、
 * 把红边框换成中性灰。不碰页面正文与链接。
 */

package com.yunx.app.data.plugin

object SitePatch {

    /** 需要打补丁的站点主机（子串匹配，含马克思主义文库各镜像域名） */
    private val HOST_MARKS = listOf("marxists.org.cn")

    /** 该 URL 是否需要补丁（纯函数，便于单测） */
    fun matches(url: String): Boolean {
        val u = url.trim().lowercase()
        if (!u.startsWith("http://") && !u.startsWith("https://")) return false
        val host = u.substringAfter("://").substringBefore('/').substringBefore(':')
        return HOST_MARKS.any { h ->
            host == h || host.endsWith("." + h) || host.startsWith(h + ".")
        }
    }

    /** 注入到网页里的修补脚本；不需要补丁时返回 null */
    fun jsFor(url: String): String? = if (matches(url)) PATCH_JS else null

    val PATCH_JS: String = """
(function(){
  if (window.__navSitePatch) return;
  window.__navSitePatch = 1;
  try {
    var st = document.createElement('style');
    st.textContent = 'table[bordercolor]{border-color:#d9d9d9!important} table[border]{border-width:1px!important}';
    (document.head || document.documentElement).appendChild(st);
  } catch (e) { }
  var cache = {};
  function looksPlaceholder(url, cb){
    if (Object.prototype.hasOwnProperty.call(cache, url)) { cb(cache[url]); return; }
    var img = new Image();
    img.onload = function(){
      var bad = false;
      try {
        var c = document.createElement('canvas');
        c.width = 32; c.height = 32;
        var x = c.getContext('2d');
        x.drawImage(img, 0, 0, 32, 32);
        var d = x.getImageData(0, 0, 32, 32).data;
        var n = d.length / 4;
        var red = 0;
        for (var i = 0; i < n; i++) {
          var r = d[i * 4], g = d[i * 4 + 1], b = d[i * 4 + 2];
          if (r > 150 && g < 90 && b < 90) red += 1;
        }
        bad = (red / n) > 0.02;
      } catch (e) { bad = false; }
      cache[url] = bad;
      cb(bad);
    };
    img.onerror = function(){ cache[url] = false; cb(false); };
    img.src = url;
  }
  function patch(){
    var els = document.querySelectorAll('[background]');
    for (var i = 0; i < els.length; i++) {
      (function(el){
        var raw = el.getAttribute('background') || '';
        if (!raw) return;
        var u = '';
        try { u = new URL(raw, location.href).href; } catch (e) { return; }
        looksPlaceholder(u, function(bad){
          if (bad) {
            try {
              el.style.setProperty('background-image', 'none', 'important');
              el.style.setProperty('background-color', '#ffffff', 'important');
            } catch (e) { }
          }
        });
      })(els[i]);
    }
    var imgs = document.querySelectorAll('img[src]');
    for (var j = 0; j < imgs.length; j++) {
      (function(im){
        var s = im.currentSrc || im.src || '';
        if (!s || s.indexOf(location.origin) !== 0) return;
        looksPlaceholder(s, function(bad){
          if (bad) { try { im.style.setProperty('display', 'none', 'important'); } catch (e) { } }
        });
      })(imgs[j]);
    }
  }
  patch();
})();
""".trimStart()
}
