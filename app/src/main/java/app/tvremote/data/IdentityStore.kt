package app.tvremote.data

import android.content.Context
import android.os.Build
import android.util.Base64
import androidx.core.content.edit
import app.tvremote.protocol.ClientIdentity

/**
 * Creates the app's client certificate once and keeps it in app-private storage.
 * Every TV pairs with this certificate, so losing it means pairing again.
 */
class IdentityStore(context: Context) {
    private val prefs = context.getSharedPreferences("identity", Context.MODE_PRIVATE)

    @Volatile private var cached: ClientIdentity? = null

    /** Blocking (key generation takes a moment the first time); call off the main thread. */
    @Synchronized
    fun get(): ClientIdentity {
        cached?.let { return it }
        val stored = runCatching {
            val key = prefs.getString(KEY_PRIVATE, null)
            val cert = prefs.getString(KEY_CERTIFICATE, null)
            if (key != null && cert != null) {
                ClientIdentity.decode(Base64.decode(key, Base64.NO_WRAP), Base64.decode(cert, Base64.NO_WRAP))
            } else {
                null
            }
        }.getOrNull()
        val identity = stored ?: ClientIdentity.generate("TV Remote (${Build.MODEL})").also {
            prefs.edit(commit = true) {
                putString(KEY_PRIVATE, Base64.encodeToString(it.encodedPrivateKey(), Base64.NO_WRAP))
                putString(KEY_CERTIFICATE, Base64.encodeToString(it.encodedCertificate(), Base64.NO_WRAP))
            }
        }
        cached = identity
        return identity
    }

    private companion object {
        const val KEY_PRIVATE = "private_key"
        const val KEY_CERTIFICATE = "certificate"
    }
}
