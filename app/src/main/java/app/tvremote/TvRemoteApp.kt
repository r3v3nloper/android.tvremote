package app.tvremote

import android.app.Application
import app.tvremote.data.DeviceRepository
import app.tvremote.data.IdentityStore

class TvRemoteApp : Application() {
    val repository: DeviceRepository by lazy { DeviceRepository(this) }
    val identityStore: IdentityStore by lazy { IdentityStore(this) }
}
