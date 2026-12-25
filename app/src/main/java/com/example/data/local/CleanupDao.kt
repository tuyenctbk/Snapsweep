package com.example.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CleanupDao {
    @Query("SELECT * FROM user_stats WHERE id = 1")
    fun getUserStatsFlow(): Flow<UserStatsEntity?>

    @Query("SELECT * FROM user_stats WHERE id = 1")
    suspend fun getUserStats(): UserStatsEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertOrUpdateUserStats(stats: UserStatsEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCleanupRecords(records: List<CleanupRecordEntity>)

    @Query("SELECT mediaId FROM kept_media")
    suspend fun getAllKeptMediaIds(): List<Long>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertKeptMedia(kept: KeptMediaEntity)

    @Query("DELETE FROM kept_media WHERE mediaId = :mediaId")
    suspend fun deleteKeptMedia(mediaId: Long)

    @Query("DELETE FROM kept_media")
    suspend fun clearKeptMedia()

    @Query("DELETE FROM cleanup_records")
    suspend fun clearCleanupRecords()

    @Query("DELETE FROM user_stats")
    suspend fun clearUserStats()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTaggedMedia(items: List<TaggedMediaEntity>)

    @Query("SELECT * FROM tagged_media")
    suspend fun getAllTaggedMedia(): List<TaggedMediaEntity>

    @Query("SELECT * FROM tagged_media WHERE tagType = :type")
    suspend fun getTaggedMediaByType(type: String): List<TaggedMediaEntity>

    @Query("DELETE FROM tagged_media WHERE mediaId = :mediaId")
    suspend fun deleteTaggedMedia(mediaId: Long)

    @Query("DELETE FROM tagged_media")
    suspend fun clearTaggedMedia()

    @Query("SELECT * FROM pending_trash ORDER BY trashedAtMillis DESC")
    fun getPendingTrashFlow(): Flow<List<PendingTrashEntity>>

    @Query("SELECT * FROM pending_trash ORDER BY trashedAtMillis DESC")
    suspend fun getPendingTrash(): List<PendingTrashEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingTrash(items: List<PendingTrashEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertPendingTrashItem(item: PendingTrashEntity)

    @Query("DELETE FROM pending_trash WHERE uniqueKey = :uniqueKey")
    suspend fun deletePendingTrashByKey(uniqueKey: String)

    @Query("DELETE FROM pending_trash WHERE uniqueKey IN (:keys)")
    suspend fun deletePendingTrashByKeys(keys: List<String>)

    @Query("DELETE FROM pending_trash")
    suspend fun clearPendingTrash()

    @Query("SELECT * FROM kept_media ORDER BY keptAtMillis DESC")
    fun getAllKeptMediaFlow(): Flow<List<KeptMediaEntity>>

    @Query("SELECT * FROM cleanup_records ORDER BY cleanedAtMillis DESC LIMIT 200")
    fun getRecentCleanupRecordsFlow(): Flow<List<CleanupRecordEntity>>

    @Query("SELECT COALESCE(SUM(sizeBytes), 0) AS bytesFreed, COUNT(*) AS itemsCleaned FROM cleanup_records WHERE cleanedAtMillis >= :sinceMillis")
    fun getCleanupStatsSinceFlow(sinceMillis: Long): Flow<MonthlyTotalsRow>

    @Query("SELECT * FROM media_analysis_cache")
    suspend fun getAllAnalysisCache(): List<MediaAnalysisCacheEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAnalysisCache(entries: List<MediaAnalysisCacheEntity>)

    @Query("DELETE FROM media_analysis_cache")
    suspend fun clearAnalysisCache()
}

data class MonthlyTotalsRow(
    val bytesFreed: Long,
    val itemsCleaned: Int
)



