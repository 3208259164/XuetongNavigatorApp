/*
 * 学通导航 - 影视源表 DAO（0.1.104）
 */
package com.yunx.app.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface VideoSourceDao {

    /** 按保存时的顺序读出全部影视源 */
    @Query("SELECT * FROM video_sources ORDER BY ord")
    suspend fun loadAll(): List<VideoSourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAll(items: List<VideoSourceEntity>)

    @Query("DELETE FROM video_sources")
    suspend fun clear()
}
