/*
 * 学通导航 - 视频清单条目 DAO（0.1.108）
 */
package com.yunx.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface VideoLinkDao {

    /** 按 url 去重批量写入；返回每行 rowId，-1 表示 url 已存在被忽略 */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(items: List<VideoLinkEntity>): List<Long>

    @Query(
        "SELECT * FROM video_links WHERE (:grp = '' OR grp = :grp) " +
            "AND (:kw = '' OR title LIKE '%' || :kw || '%' OR url LIKE '%' || :kw || '%') " +
            "ORDER BY id ASC LIMIT :limit OFFSET :offset"
    )
    suspend fun page(grp: String, kw: String, limit: Int, offset: Int): List<VideoLinkEntity>

    @Query(
        "SELECT COUNT(*) FROM video_links WHERE (:grp = '' OR grp = :grp) " +
            "AND (:kw = '' OR title LIKE '%' || :kw || '%' OR url LIKE '%' || :kw || '%')"
    )
    suspend fun count(grp: String, kw: String): Int

    @Query("SELECT DISTINCT grp FROM video_links WHERE grp != '' ORDER BY grp")
    suspend fun groups(): List<String>

    @Query("DELETE FROM video_links WHERE id = :id")
    suspend fun deleteById(id: Long)

    @Query("DELETE FROM video_links")
    suspend fun clear()
}
