/*
 * 学通导航 - 站点显示修补匹配的单测（0.1.91）
 */

package com.yunx.app.data.plugin

import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SitePatchTest {

    @Test
    fun `马克思主义文库镜像域名命中补丁`() {
        assertTrue(SitePatch.matches("https://marxists.org.cn.incn.me/chinese/marx-engels/15/index.htm"))
        assertTrue(SitePatch.matches("https://marxists.org.cn/chinese/index.html"))
        assertTrue(SitePatch.matches("http://mirror.marxists.org.cn/x"))
        assertNotNull(SitePatch.jsFor("https://marxists.org.cn.incn.me/chinese/index.html"))
    }

    @Test
    fun `其他站点与非 http 地址不打补丁`() {
        assertFalse(SitePatch.matches("https://www.example.com/"))
        assertFalse(SitePatch.matches("https://notmarxists.org.cn.example.com/"))
        assertFalse(SitePatch.matches("file:///android_asset/index.html"))
        assertFalse(SitePatch.matches("about:blank"))
        assertNull(SitePatch.jsFor("https://www.example.com/"))
    }
}
