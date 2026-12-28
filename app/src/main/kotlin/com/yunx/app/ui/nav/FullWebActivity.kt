/*
 * 学通导航 - 全屏网页入口（0.1.96 起转发到 WebViewActivity 的全屏模式）
 *
 * 全屏浏览与推特式现在是同一个 WebView 的两种布局：切换不重新加载页面，
 * 嗅探到的资源列表两边共用。这个类保留给旧调用点，收到 URL 后转发过去。
 */

package com.yunx.app.ui.nav

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity

class FullWebActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            finish()
            return
        }
        runCatching {
            startActivity(Intent(this, WebViewActivity::class.java).apply {
                putExtra(WebViewActivity.EXTRA_URL, url)
                putExtra(WebViewActivity.EXTRA_FULL, true)
            })
        }
        finish()
    }

    companion object {
        const val EXTRA_URL = "full_url"
    }
}
