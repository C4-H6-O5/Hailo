package com.hailo.app.data

import android.content.Context
import androidx.room3.Room
import androidx.room3.RoomDatabase
import com.hailo.app.cloud.SyncPreferences
import com.hailo.app.security.DatabaseKeyManager
import net.zetetic.database.sqlcipher.driver.SQLCipherDriver
import java.io.File

private const val LEGACY_DB_NAME = "hailo.db"
private const val ENCRYPTED_DB_NAME = "hailo_encrypted.db"

fun getDatabaseBuilder(context: Context): RoomDatabase.Builder<HailoDatabase> {
    val appContext = context.applicationContext
    System.loadLibrary("sqlcipher")
    deleteDbFiles(appContext, LEGACY_DB_NAME)

    val dbFile = appContext.getDatabasePath(ENCRYPTED_DB_NAME)
    val driver = DatabaseKeyManager(appContext).withPassphrase { passphrase ->
        // SQLCipherDriver and SQLiteDatabaseConfiguration retain the byte[] reference for
        // lazy opens and pooled connections, so pass an owned copy before withPassphrase zeroes it.
        SQLCipherDriver(passphrase.copyOf(), null, null, true)
    }
    return Room.databaseBuilder<HailoDatabase>(context = appContext, name = dbFile.absolutePath)
        .setDriver(driver)
}

/**
 * Cryptographic panic wipe: removes encrypted/legacy DB files, clears local preferences,
 * and destroys the SQLCipher wrapped key blob + AndroidKeyStore master key.
 */
fun wipeEncryptedDatabaseAndKeys(context: Context) {
    val appContext = context.applicationContext
    deleteDbFiles(appContext, ENCRYPTED_DB_NAME)
    deleteDbFiles(appContext, LEGACY_DB_NAME)
    SyncPreferences.clearAll(appContext)
    DatabaseKeyManager(appContext).destroyKeyMaterial()
}

private fun deleteDbFiles(context: Context, dbName: String) {
    val dbFile = context.getDatabasePath(dbName)
    listOf(
        dbFile,
        File("${dbFile.path}-wal"),
        File("${dbFile.path}-shm"),
        File("${dbFile.path}-journal"),
    ).forEach { file ->
        if (file.exists()) file.delete()
    }
}
