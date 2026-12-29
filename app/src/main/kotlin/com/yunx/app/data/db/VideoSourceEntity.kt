/*
 * 学通导航 - 影视源表（0.1.104）
 *
 * 源列表原来存在 SharedPreferences 的一个大 JSON 里（两万条源就是几 MB 的字符串，读写都在主线程）；
 * 0.1.104 起改存 Room 的 video_sources 表，由 VideoSourceStore 在 IO 线程读写。
 */
package com.yunx.app.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "video_sources")
data class VideoSourceEntity(
    @PrimaryKey
    val id: String,
    val name: String,
    val api: String,
    val on: Boolean,
    /** 列表里的顺序（Room 不保证 rowid 稳定，自己记序号） */
    val ord: Int
)
