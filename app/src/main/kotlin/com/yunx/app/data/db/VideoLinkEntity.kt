/*
 * 学通导航 - 视频清单条目表（0.1.108）
 *
 * 「一条视频 = 一条清单条目」，和影视接口源（video_sources）是两种东西：
 * 清单只存索引（标题、播放页/直链地址、封面、时长、分组），播放时才解析直链。
 */
package com.yunx.app.data.db

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "video_links", indices = [Index(value = ["url"], unique = true)])
data class VideoLinkEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val title: String,
    val url: String,
    val thumb: String = "",
    val duration: String = "",
    val grp: String = "",
    val src: String = "",
    val addedAt: Long = 0
)
