// ==UserScript==
// @name         示例：页面浮层清理
// @namespace    xuetong
// @version      1.0
// @description  点右下角按钮，把网页上的固定浮层（广告条、悬浮球）收起来，方便阅读。
// @match        *://*/*
// @grant        none
// @run-at       document-end
// ==/UserScript==

(function () {
  if (window.__xtSampleMounted) return;
  window.__xtSampleMounted = true;
  var btn = document.createElement('button');
  btn.textContent = '清浮层';
  btn.style.cssText = 'position:fixed;right:10px;bottom:90px;z-index:2147483647;padding:6px 12px;' +
    'border-radius:14px;border:0;background:#2f6fed;color:#fff;font-size:13px;opacity:.85;';
  btn.addEventListener('click', function () {
    var els = document.querySelectorAll('body *');
    var n = 0;
    for (var i = 0; i < els.length; i++) {
      var e = els[i];
      if (e === btn) continue;
      var cs = getComputedStyle(e);
      if ((cs.position === 'fixed' || cs.position === 'sticky') && e.offsetHeight > 30) {
        e.style.display = 'none';
        n++;
      }
    }
    btn.textContent = '已收 ' + n;
  });
  document.body.appendChild(btn);
})();
