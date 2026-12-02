package com.hailo.app.data

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HailoDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertUser(user: User)

    @Query("SELECT * FROM users LIMIT 1")
    fun observeUser(): Flow<User?>

    @Query("SELECT * FROM users LIMIT 1")
    suspend fun getUser(): User?

    @Query("DELETE FROM users")
    suspend fun clearUsers()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEvent(event: Event)

    @Query("SELECT * FROM events WHERE eventHash = :eventHash LIMIT 1")
    suspend fun getEventByHash(eventHash: Int): Event?

    @Query("SELECT * FROM events")
    fun observeEvents(): Flow<List<Event>>

    // insert-if-new + update, so a rescan never resets the `interested` flag
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPeerIfNew(peer: DiscoveredPeer)

    @Query("UPDATE discovered_peers SET rssi = :rssi, lastSeen = :time WHERE userShortId = :id")
    suspend fun updatePeerSeen(id: Long, rssi: Int, time: Long)

    @Query("UPDATE discovered_peers SET interested = 1 WHERE userShortId = :id")
    suspend fun markInterested(id: Long)

    @Query("SELECT * FROM discovered_peers WHERE eventHash = :eventHash ORDER BY rssi DESC")
    fun observePeers(eventHash: Int): Flow<List<DiscoveredPeer>>

    @Query("DELETE FROM discovered_peers WHERE eventHash = :eventHash")
    suspend fun clearPeers(eventHash: Int)

    @Query("SELECT interested FROM discovered_peers WHERE userShortId = :id")
    suspend fun isPeerInterested(id: Long): Boolean?

    @Insert
    suspend fun insertLog(log: ConnectionLog)

    @Query("SELECT COUNT(*) FROM connection_logs WHERE peerShortId = :peerId AND eventHash = :eventHash")
    suspend fun countLogsForPeer(peerId: Long, eventHash: Int): Int

    @Query("SELECT * FROM connection_logs ORDER BY timestamp DESC")
    fun observeLogs(): Flow<List<ConnectionLog>>

    @Query("SELECT peerShortId FROM connection_logs WHERE eventHash = :eventHash")
    fun observeConnectedPeerIds(eventHash: Int): Flow<List<Long>>

    @Query("SELECT COUNT(*) FROM connection_logs WHERE synced = 0")
    fun observePendingCount(): Flow<Int>

    @Query("SELECT * FROM connection_logs WHERE synced = 0")
    suspend fun getUnsyncedLogs(): List<ConnectionLog>

    @Query("UPDATE connection_logs SET synced = 1 WHERE id IN (:ids)")
    suspend fun markLogsSynced(ids: List<Long>)

    @Query("DELETE FROM connection_logs WHERE id = :id")
    suspend fun deleteLog(id: Long)

    @Query("DELETE FROM connection_logs")
    suspend fun clearLogs()

    @Query("UPDATE discovered_peers SET interested = 0 WHERE userShortId = :peerId")
    suspend fun resetPeerInterest(peerId: Long)

    @Query("UPDATE discovered_peers SET interested = 0")
    suspend fun resetAllPeerInterest()
}
