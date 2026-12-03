package com.hailo.app.cloud

import kotlinx.coroutines.flow.StateFlow

sealed interface SyncState {
    data object Idle : SyncState
    data object Syncing : SyncState
    data class Synced(val count: Int) : SyncState
    data class Offline(val reason: String) : SyncState
}

interface SyncManager {
    val state: StateFlow<SyncState>
    val cloudSyncEnabled: StateFlow<Boolean>
    fun setCloudSyncEnabled(enabled: Boolean)
    fun scheduleBackgroundSync()
    suspend fun syncNow(): SyncState
}
