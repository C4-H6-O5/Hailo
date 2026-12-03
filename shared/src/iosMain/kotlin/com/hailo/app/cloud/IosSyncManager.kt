package com.hailo.app.cloud

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class IosSyncManager : SyncManager {
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    override val state: StateFlow<SyncState> = _state

    private val _cloudSyncEnabled = MutableStateFlow(false)
    override val cloudSyncEnabled: StateFlow<Boolean> = _cloudSyncEnabled

    override fun setCloudSyncEnabled(enabled: Boolean) {
        _cloudSyncEnabled.value = enabled
    }

    override fun scheduleBackgroundSync() {}

    override suspend fun syncNow(): SyncState {
        val res = SyncState.Offline("Encrypted on this phone · offline-first")
        _state.value = res
        return res
    }
}
