package com.onsite.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface SiteDao {
    @Query("SELECT * FROM sites ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<SiteEntity>>

    @Query("SELECT * FROM sites WHERE id = :id")
    suspend fun get(id: String): SiteEntity?

    @Query("SELECT * FROM sites WHERE id = :id")
    fun observe(id: String): Flow<SiteEntity?>

    @Upsert suspend fun upsert(site: SiteEntity)
    @Upsert suspend fun upsertAll(sites: List<SiteEntity>)

    @Query("DELETE FROM sites WHERE id = :id") suspend fun delete(id: String)

    @Query("DELETE FROM sites WHERE id NOT IN (:keepIds)")
    suspend fun deleteAllExcept(keepIds: List<String>)

    @Query("DELETE FROM sites") suspend fun clear()

    /** Replace the cache with the server's view in one transaction. */
    @Transaction
    suspend fun replaceAll(sites: List<SiteEntity>) {
        if (sites.isEmpty()) clear() else deleteAllExcept(sites.map { it.id })
        upsertAll(sites)
    }
}

@Dao
interface WorkerDao {
    @Query("SELECT * FROM workers ORDER BY name COLLATE NOCASE")
    fun observeAll(): Flow<List<WorkerEntity>>

    @Query("SELECT * FROM workers WHERE id = :id")
    suspend fun get(id: String): WorkerEntity?

    @Query("SELECT * FROM workers WHERE id = :id")
    fun observe(id: String): Flow<WorkerEntity?>

    @Upsert suspend fun upsert(worker: WorkerEntity)
    @Upsert suspend fun upsertAll(workers: List<WorkerEntity>)

    @Query("SELECT * FROM workers") suspend fun all(): List<WorkerEntity>

    @Query("SELECT COUNT(*) FROM workers") suspend fun count(): Int

    @Query("DELETE FROM workers WHERE id = :id") suspend fun delete(id: String)
    @Query("DELETE FROM workers WHERE id NOT IN (:keepIds)") suspend fun deleteAllExcept(keepIds: List<String>)
    @Query("DELETE FROM workers") suspend fun clear()

    @Transaction
    suspend fun replaceAll(workers: List<WorkerEntity>) {
        if (workers.isEmpty()) clear() else deleteAllExcept(workers.map { it.id })
        upsertAll(workers)
    }
}

/**
 * Outbox: rows are inserted with synced = 0 and flipped to 1 only after the
 * Firestore batch that contains them has committed. Uploads use the row's UUID
 * as the document id, so a retry after a crash between "commit" and
 * "markSynced" rewrites the same documents instead of creating duplicates.
 */
@Dao
interface OutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueLocation(event: LocationEventEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun enqueueAlert(event: AlertEventEntity)

    @Query("SELECT * FROM location_events WHERE synced = 0 ORDER BY recordedAt ASC LIMIT :limit")
    suspend fun pendingLocations(limit: Int): List<LocationEventEntity>

    @Query("SELECT * FROM alert_events WHERE synced = 0 ORDER BY createdAt ASC LIMIT :limit")
    suspend fun pendingAlerts(limit: Int): List<AlertEventEntity>

    @Query("SELECT COUNT(*) FROM location_events WHERE synced = 0")
    fun observePendingLocationCount(): Flow<Int>

    @Query("SELECT COUNT(*) FROM location_events WHERE synced = 0")
    suspend fun pendingLocationCount(): Int

    @Query("SELECT COUNT(*) FROM alert_events WHERE synced = 0")
    suspend fun pendingAlertCount(): Int

    @Query("UPDATE location_events SET synced = 1, syncedAt = :at WHERE id IN (:ids)")
    suspend fun markLocationsSynced(ids: List<String>, at: Long)

    @Query("UPDATE alert_events SET synced = 1 WHERE id IN (:ids)")
    suspend fun markAlertsSynced(ids: List<String>)

    @Query("UPDATE location_events SET attempts = attempts + 1 WHERE id IN (:ids)")
    suspend fun bumpLocationAttempts(ids: List<String>)

    @Query("UPDATE alert_events SET attempts = attempts + 1 WHERE id IN (:ids)")
    suspend fun bumpAlertAttempts(ids: List<String>)

    @Query("UPDATE alert_events SET smsSent = 1 WHERE id = :id")
    suspend fun markSmsSent(id: String)

    /** Keep the device small: synced fixes older than the cutoff are pruned. */
    @Query("DELETE FROM location_events WHERE synced = 1 AND recordedAt < :cutoff")
    suspend fun pruneSyncedLocations(cutoff: Long): Int

    @Query("DELETE FROM alert_events WHERE synced = 1 AND createdAt < :cutoff")
    suspend fun pruneSyncedAlerts(cutoff: Long): Int

    @Query("SELECT * FROM location_events WHERE workerId = :workerId ORDER BY recordedAt DESC LIMIT 1")
    suspend fun latestLocation(workerId: String): LocationEventEntity?
}

/** Owner-side alert feed (mirrored from Firestore) plus local-only alerts. */
@Dao
interface AlertDao {
    @Query("SELECT * FROM alert_events ORDER BY createdAt DESC LIMIT :limit")
    fun observeFeed(limit: Int = 500): Flow<List<AlertEventEntity>>

    @Query("SELECT COUNT(*) FROM alert_events WHERE read = 0")
    fun observeUnreadCount(): Flow<Int>

    @Query("UPDATE alert_events SET read = 1 WHERE read = 0")
    suspend fun markAllRead()

    @Query("UPDATE alert_events SET read = 1 WHERE id = :id")
    suspend fun markRead(id: String)

    @Query("SELECT id FROM alert_events WHERE read = 1 AND id IN (:ids)")
    suspend fun readIdsAmong(ids: List<String>): List<String>

    @Query("SELECT id FROM alert_events WHERE read = 0")
    suspend fun unreadIds(): List<String>

    @Query("SELECT MAX(createdAt) FROM alert_events")
    suspend fun newestCreatedAt(): Long?

    @Query("DELETE FROM alert_events WHERE id = :id")
    suspend fun delete(id: String)

    @Query("SELECT id FROM alert_events")
    suspend fun allIds(): List<String>

    @Query("DELETE FROM alert_events")
    suspend fun deleteAll()

    @Upsert suspend fun upsertAll(alerts: List<AlertEventEntity>)

    @Query("SELECT EXISTS(SELECT 1 FROM alert_events WHERE id = :id)")
    suspend fun exists(id: String): Boolean
}
