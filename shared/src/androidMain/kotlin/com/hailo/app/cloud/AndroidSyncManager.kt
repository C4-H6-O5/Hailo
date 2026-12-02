package com.hailo.app.cloud

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.hailo.app.data.HailoDao
import com.hailo.app.data.buildDatabase
import com.hailo.app.data.getDatabaseBuilder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.net.HttpURLConnection
import java.net.URL

@Serializable
private data class RemoteConnectionLog(
    val user_short_id: Long,
    val peer_short_id: Long,
    val event_hash: Int,
    val method: String,
    val timestamp: Long,
)

object SyncExecutor {
    private val json = Json { encodeDefaults = true }

    @SuppressLint("MissingPermission")
    fun isOnline(context: Context): Boolean {
        val cm = context.applicationContext.getSystemService(ConnectivityManager::class.java) ?: return false
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    suspend fun syncPending(context: Context, dao: HailoDao): SyncState = withContext(Dispatchers.IO) {
        val unsynced = dao.getUnsyncedLogs()
        if (unsynced.isEmpty()) return@withContext SyncState.Synced(0)
        if (!SupabaseConfig.isConfigured) {
            return@withContext SyncState.Offline("Saved offline · cloud sync not configured")
        }
        if (!isOnline(context)) {
            return@withContext SyncState.Offline("No internet · queued for auto-sync")
        }

        val myUserId = dao.getUser()?.userShortId ?: 0L
        val payload = unsynced.map { log ->
            RemoteConnectionLog(
                user_short_id = myUserId,
                peer_short_id = log.peerShortId,
                event_hash = log.eventHash,
                method = log.method,
                timestamp = log.timestamp,
            )
        }

        runCatching {
            val endpoint = "${SupabaseConfig.URL.trimEnd('/')}/rest/v1/connection_logs" +
                "?on_conflict=user_short_id,peer_short_id,event_hash"
            val conn = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                doOutput = true
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("apikey", SupabaseConfig.ANON_KEY)
                setRequestProperty("Authorization", "Bearer ${SupabaseConfig.ANON_KEY}")
                setRequestProperty("Content-Type", "application/json")
                setRequestProperty("Prefer", "resolution=merge-duplicates,return=minimal")
            }
            try {
                conn.outputStream.use { it.write(json.encodeToString(payload).encodeToByteArray()) }
                val code = conn.responseCode
                if (code in 200..299) {
                    dao.markLogsSynced(unsynced.map { it.id })
                    SyncState.Synced(unsynced.size)
                } else {
                    SyncState.Offline("Sync deferred (HTTP $code)")
                }
            } finally {
                conn.disconnect()
            }
        }.getOrElse { err ->
            SyncState.Offline("Sync deferred (${err.message ?: "network error"})")
        }
    }
}

class HailoSyncWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {
    override suspend fun doWork(): Result {
        val db = buildDatabase(getDatabaseBuilder(applicationContext))
        return try {
            when (SyncExecutor.syncPending(applicationContext, db.dao())) {
                is SyncState.Synced -> Result.success()
                is SyncState.Offline -> {
                    if (SupabaseConfig.isConfigured) Result.retry() else Result.success()
                }
                else -> Result.success()
            }
        } finally {
            db.close()
        }
    }
}

class AndroidSyncManager(
    context: Context,
    private val dao: HailoDao,
) : SyncManager {
    private val appContext = context.applicationContext
    private val _state = MutableStateFlow<SyncState>(SyncState.Idle)
    override val state: StateFlow<SyncState> = _state

    override fun scheduleBackgroundSync() {
        if (!SupabaseConfig.isConfigured) return
        val request = OneTimeWorkRequestBuilder<HailoSyncWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(
            WORK_NAME,
            ExistingWorkPolicy.KEEP,
            request,
        )
    }

    override suspend fun syncNow(): SyncState {
        _state.value = SyncState.Syncing
        val result = SyncExecutor.syncPending(appContext, dao)
        _state.value = result
        if (result is SyncState.Offline) scheduleBackgroundSync()
        return result
    }

    private companion object {
        const val WORK_NAME = "hailo_deferred_sync"
    }
}
