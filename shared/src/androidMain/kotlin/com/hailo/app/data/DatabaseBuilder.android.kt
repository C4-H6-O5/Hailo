package com.hailo.app.data

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import com.hailo.app.security.DatabaseKeyManager
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import java.io.File

private const val LEGACY_DB_NAME = "hailo.db"
private const val ENCRYPTED_DB_NAME = "hailo_encrypted.db"

fun getDatabaseBuilder(context: Context): RoomDatabase.Builder<HailoDatabase> {
    val appContext = context.applicationContext
    System.loadLibrary("sqlcipher")
    deleteLegacyUnencryptedDb(appContext)

    val dbFile = appContext.getDatabasePath(ENCRYPTED_DB_NAME)
    val driver = DatabaseKeyManager(appContext).withPassphrase { passphrase ->
        // SQLCipherDriver and SQLiteDatabaseConfiguration retain the byte[] reference for
        // lazy opens and pooled connections, so pass an owned copy before withPassphrase zeroes it.
        SQLCipherDriver(passphrase.copyOf(), null, null, true)
    }
    return Room.databaseBuilder<HailoDatabase>(context = appContext, name = dbFile.absolutePath)
        .setDriver(driver)
}

private fun deleteLegacyUnencryptedDb(context: Context) {
    val legacy = context.getDatabasePath(LEGACY_DB_NAME)
    listOf(
        legacy,
        File("${legacy.path}-wal"),
        File("${legacy.path}-shm"),
        File("${legacy.path}-journal"),
    ).forEach { file ->
        if (file.exists()) file.delete()
    }
}
