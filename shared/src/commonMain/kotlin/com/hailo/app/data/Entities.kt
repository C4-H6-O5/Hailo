package com.hailo.app.data

import androidx.room3.Entity
import androidx.room3.PrimaryKey

@Entity(tableName = "users")
data class User(
    @PrimaryKey val userShortId: Long,
    val fullName: String,
    val courseOrRole: String,
    val skillMask: Int,
    val bio: String,
    val socialLink: String,
    val accentColor: Long
)

@Entity(tableName = "events")
data class Event(
    @PrimaryKey val code: String,
    val eventHash: Int,
    val name: String,
    val canOfferMask: Int = 0,
    val lookingForMask: Int = 0
)

@Entity(tableName = "discovered_peers")
data class DiscoveredPeer(
    @PrimaryKey val userShortId: Long,
    val eventHash: Int,
    val skillMask: Int,
    val rssi: Int,
    val lastSeen: Long,
    val interested: Boolean = false
)

@Entity(tableName = "connection_logs")
data class ConnectionLog(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val peerShortId: Long,
    val eventHash: Int,
    val method: String,          // "BLE+WIFI" or "NFC"
    val cardJson: String?,
    val timestamp: Long,
    val synced: Boolean = false
)
