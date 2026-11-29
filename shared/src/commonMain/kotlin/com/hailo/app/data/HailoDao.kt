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

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertEvent(event: Event)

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

    @Insert
    suspend fun insertLog(log: ConnectionLog)

    @Query("SELECT * FROM connection_logs ORDER BY timestamp DESC")
    fun observeLogs(): Flow<List<ConnectionLog>>
}
