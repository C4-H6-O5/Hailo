package com.hailo.app.data

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO

@Database(
    entities = [User::class, Event::class, DiscoveredPeer::class, ConnectionLog::class],
    version = 1
)
@ConstructedBy(HailoDatabaseConstructor::class)
abstract class HailoDatabase : RoomDatabase() {
    abstract fun dao(): HailoDao
}

// Room's compiler generates the `actual` implementations
@Suppress("KotlinNoActualForExpect")
expect object HailoDatabaseConstructor : RoomDatabaseConstructor<HailoDatabase> {
    override fun initialize(): HailoDatabase
}

fun buildDatabase(builder: RoomDatabase.Builder<HailoDatabase>): HailoDatabase =
    builder
        .setDriver(BundledSQLiteDriver())
        .setQueryCoroutineContext(Dispatchers.IO)
        .build()
