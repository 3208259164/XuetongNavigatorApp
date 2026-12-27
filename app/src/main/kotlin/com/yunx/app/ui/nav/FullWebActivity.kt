/*
 * 学通导航 - 全屏网页 Activity 壳（0.1.91）
 *
 * WebViewActivity（推特式底部盖板）的 ⋯ 菜单里「全屏浏览」用它打开：
 * 只有网页本身 + 一条细进度 + 返回，内部复用 FullWebScreen（同一套 WebView 设置与插件注入）。
 */

package com.yunx.app.ui.nav

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import com.yunx.app.ui.screens.FullWebScreen
import com.yunx.app.ui.theme.ComposeEmptyActivityTheme

class FullWebActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val url = intent?.getStringExtra(EXTRA_URL)
        if (url.isNullOrBlank()) {
            finish()
            return
        }
        setContent {
            ComposeEmptyActivityTheme {
                FullWebScreen(url = url, onClose = { finish() })
            }
        }
    }

    companion object {
        const val EXTRA_URL = "full_url"
    }
}
