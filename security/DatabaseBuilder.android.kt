import android.content.Context
import androidx.room.Room
import com.hailo.app.security.DatabaseKeyManager
import net.zetetic.database.sqlcipher.SupportOpenHelperFactory

fun buildEncryptedAndroidDatabase(context: Context): HailoDatabase {
    System.loadLibrary("sqlcipher")
    val appContext = context.applicationContext
    val keyManager = DatabaseKeyManager(appContext)
    return keyManager.withPassphrase { passphrase ->
        val factory = SupportOpenHelperFactory(passphrase)
        Room.databaseBuilder(appContext, HailoDatabase::class.java, "hailo_encrypted.db")
            .openHelperFactory(factory)
            .build()
    }
}