package com.hailo.app.notify

import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat

class AndroidNotifier(context: Context) : Notifier {
    private val appContext = context.applicationContext

    @SuppressLint("MissingPermission")
    override fun notifyMatch(peerShortId: Long, matchedSkills: List<String>) {
        if (matchedSkills.isEmpty()) return
        val label = "#${peerShortId.toString().takeLast(4)}"
        postHighPriority(
            id = MATCH_NOTIFICATION_BASE + (peerShortId.hashCode() and 0x0FFF),
            title = "Nearby skill match: $label",
            body = "Matches: ${matchedSkills.joinToString(", ")}",
        )
    }

    @SuppressLint("MissingPermission")
    override fun notifyIncomingInterest(peerShortId: Long) {
        val label = "#${peerShortId.toString().takeLast(4)}"
        postHighPriority(
            id = INTEREST_NOTIFICATION_BASE + (peerShortId.hashCode() and 0x0FFF),
            title = "$label is interested in you",
            body = "Open Hailo and tap Interested too within 30 seconds.",
        )
    }

    @SuppressLint("MissingPermission")
    override fun notifyConnected(peerShortId: Long, peerName: String) {
        val label = peerName.ifBlank { "#${peerShortId.toString().takeLast(4)}" }
        postHighPriority(
            id = CONNECTED_NOTIFICATION_BASE + (peerShortId.hashCode() and 0x0FFF),
            title = "New connection: $label",
            body = "Card exchanged and saved to Connections.",
        )
    }

    @SuppressLint("MissingPermission")
    private fun postHighPriority(id: Int, title: String, body: String) {
        val nmCompat = NotificationManagerCompat.from(appContext)
        if (!nmCompat.areNotificationsEnabled()) return

        ensureChannel()
        val launchIntent = appContext.packageManager.getLaunchIntentForPackage(appContext.packageName)
        val pendingIntent = launchIntent?.let {
            PendingIntent.getActivity(
                appContext,
                id,
                it,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }

        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
            .setContentTitle(title)
            .setContentText(body)
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setDefaults(NotificationCompat.DEFAULT_ALL)
            .apply { pendingIntent?.let(::setContentIntent) }
            .build()

        runCatching { nmCompat.notify(id, notification) }
    }

    private fun ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = appContext.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(
                CHANNEL_ID,
                "Matches & Connections",
                NotificationManager.IMPORTANCE_HIGH,
            ).apply {
                description = "Heads-up alerts for nearby skill matches and completed card exchanges"
                enableVibration(true)
            }
            nm.createNotificationChannel(ch)
        }
    }

    private companion object {
        const val CHANNEL_ID = "hailo_matches_v2"
        const val MATCH_NOTIFICATION_BASE = 2000
        const val INTEREST_NOTIFICATION_BASE = 3000
        const val CONNECTED_NOTIFICATION_BASE = 4000
    }
}
