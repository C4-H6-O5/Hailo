package com.hailo.app.cloud

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class IosSyncManager : SyncManager {
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    override val state: StateFlow<SyncState> = _state

    override fun scheduleBackgroundSync() {}

    override suspend fun syncNow(): SyncState {
        val res = SyncState.Offline("Saved offline")
        _state.value = res
        return res
    }
}
