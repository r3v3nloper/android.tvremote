package app.tvremote

import android.app.Application
import android.os.Build
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.tvremote.data.AppShortcut
import app.tvremote.data.TvDevice
import app.tvremote.discovery.DiscoveredTv
import app.tvremote.discovery.TvDiscovery
import app.tvremote.protocol.AdbAuthRejectedException
import app.tvremote.protocol.AdbClient
import app.tvremote.protocol.AdbCommands
import app.tvremote.protocol.AppLinks
import app.tvremote.protocol.ConnectionState
import app.tvremote.protocol.ImeField
import app.tvremote.protocol.InvalidPairingCodeException
import app.tvremote.protocol.KeyDirection
import app.tvremote.protocol.LaunchResult
import app.tvremote.protocol.LaunchStep
import app.tvremote.protocol.TvEvent
import app.tvremote.data.AppNames
import app.tvremote.protocol.PairingProtocol
import app.tvremote.protocol.PairingRejectedException
import app.tvremote.protocol.PairingSecret
import app.tvremote.protocol.PairingSession
import app.tvremote.protocol.RemoteClient
import app.tvremote.protocol.TvKey
import app.tvremote.protocol.TvState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException

sealed interface Screen {
    data object Devices : Screen
    data class Remote(val deviceId: String) : Screen
}

data class InstalledApp(val name: String, val packageName: String, val tvApp: Boolean)

sealed interface InstalledApps {
    data object Idle : InstalledApps
    data object Loading : InstalledApps
    data class Loaded(val apps: List<InstalledApp>) : InstalledApps
    data class Failed(val message: String) : InstalledApps
}

sealed interface PairingUi {
    val device: TvDevice

    data class Connecting(override val device: TvDevice) : PairingUi
    data class EnterCode(override val device: TvDevice, val wrongCode: Boolean = false) : PairingUi
    data class Verifying(override val device: TvDevice) : PairingUi
    data class Failed(override val device: TvDevice, val message: String) : PairingUi
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TvRemoteApp
    private val repository = app.repository
    private val identityStore = app.identityStore
    private val discovery = TvDiscovery(application, viewModelScope)

    val devices: StateFlow<List<TvDevice>> = repository.devices

    /** TVs found in the network that are not saved yet. */
    val discovered: StateFlow<List<DiscoveredTv>> =
        combine(discovery.devices, repository.devices) { found, saved ->
            found.filter { tv -> saved.none { it.matches(tv) } }.sortedBy { it.name.lowercase() }
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Ids of saved TVs that are currently announced in the network. */
    val onlineDeviceIds: StateFlow<Set<String>> =
        combine(discovery.devices, repository.devices) { found, saved ->
            saved.filter { device -> found.any { device.matches(it) } }.map { it.id }.toSet()
        }.stateIn(viewModelScope, SharingStarted.Eagerly, emptySet())

    val searching: StateFlow<Boolean> = discovery.searching

    val shortcuts: StateFlow<List<AppShortcut>> = repository.shortcuts

    val hardwareVolumeKeys: StateFlow<Boolean> = repository.hardwareVolumeKeys

    private val _screen = MutableStateFlow<Screen>(Screen.Devices)
    val screen: StateFlow<Screen> = _screen.asStateFlow()

    val currentDevice: StateFlow<TvDevice?> = combine(_screen, repository.devices) { screen, list ->
        (screen as? Screen.Remote)?.let { remote -> list.firstOrNull { it.id == remote.deviceId } }
    }.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _pairing = MutableStateFlow<PairingUi?>(null)
    val pairing: StateFlow<PairingUi?> = _pairing.asStateFlow()

    private class ActiveClient(val deviceId: String, val host: String, val client: RemoteClient)

    private val activeClient = MutableStateFlow<ActiveClient?>(null)
    private var clientWanted = false
    private var clientSetupJob: Job? = null

    val connectionState: StateFlow<ConnectionState> = activeClient
        .flatMapLatest { it?.client?.state ?: flowOf(ConnectionState.Disconnected) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, ConnectionState.Disconnected)

    val tvState: StateFlow<TvState> = activeClient
        .flatMapLatest { it?.client?.tvState ?: flowOf(TvState()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, TvState())

    val tvEvents: StateFlow<List<TvEvent>> = activeClient
        .flatMapLatest { it?.client?.events ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val lastLaunch: StateFlow<List<LaunchStep>> = activeClient
        .flatMapLatest { it?.client?.lastLaunch ?: flowOf(emptyList()) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val imeField: StateFlow<ImeField?> = activeClient
        .flatMapLatest { it?.client?.imeField ?: flowOf(null) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _keyboardDismissal = MutableStateFlow(0L)

    /** Increases each time the TV reports that no text field has focus any more. */
    val keyboardDismissal: StateFlow<Long> = _keyboardDismissal.asStateFlow()

    private val _keyboardRequest = MutableStateFlow(0L)

    /** Increases each time the TV asks for a keyboard (a text field got focus on the TV). */
    val keyboardRequest: StateFlow<Long> = _keyboardRequest.asStateFlow()

    val autoKeyboard: StateFlow<Boolean> = repository.autoKeyboard
    val liveTyping: StateFlow<Boolean> = repository.liveTyping

    private var pairingJob: Job? = null
    private var pairingSession: PairingSession? = null

    init {
        // DHCP can hand the TV a new address; follow it when the TV is announced under the same name.
        viewModelScope.launch {
            discovery.devices.collect { found ->
                for (tv in found) {
                    val saved = repository.devices.value.firstOrNull { it.name == tv.name && it.host != tv.host }
                        ?: continue
                    repository.update(saved.id) { it.copy(host = tv.host) }
                    if (activeClient.value?.deviceId == saved.id && clientWanted) connect()
                }
            }
        }
        viewModelScope.launch {
            activeClient.flatMapLatest { it?.client?.keyboardRequests ?: emptyFlow() }
                .collect { _keyboardRequest.value++ }
        }
        viewModelScope.launch {
            activeClient.flatMapLatest { it?.client?.keyboardDismissals ?: emptyFlow() }
                .collect { _keyboardDismissal.value++ }
        }
        // Remember when a TV stopped accepting us, so the list shows it as not paired.
        viewModelScope.launch {
            connectionState.collect { state ->
                val id = activeClient.value?.deviceId ?: return@collect
                if (state is ConnectionState.NeedsPairing) repository.update(id) { it.copy(paired = false) }
            }
        }
    }

    // region Discovery and device list

    fun startDiscovery() = discovery.start()

    fun stopDiscovery() = discovery.stop()

    fun selectDevice(device: TvDevice) {
        if (device.paired) openRemote(device) else startPairing(device)
    }

    fun selectDiscovered(tv: DiscoveredTv) {
        val device = repository.devices.value.firstOrNull { it.matches(tv) }
            ?: repository.add(tv.name, tv.host, tv.port)
        selectDevice(device)
    }

    fun addManually(name: String, host: String) {
        val trimmedHost = host.trim()
        if (trimmedHost.isEmpty()) return
        val device = repository.add(name.trim().ifEmpty { trimmedHost }, trimmedHost)
        startPairing(device)
    }

    fun renameDevice(device: TvDevice, name: String) {
        if (name.isNotBlank()) repository.update(device.id) { it.copy(name = name.trim()) }
    }

    fun forgetDevice(device: TvDevice) {
        if (activeClient.value?.deviceId == device.id) closeRemote()
        repository.remove(device.id)
    }

    // endregion

    // region Navigation and connection

    private fun openRemote(device: TvDevice) {
        repository.update(device.id) { it.copy(lastUsed = System.currentTimeMillis()) }
        _screen.value = Screen.Remote(device.id)
    }

    fun closeRemote() {
        disconnect()
        discardClient()
        _screen.value = Screen.Devices
    }

    /** Called while the remote screen is visible. */
    fun connect() {
        clientWanted = true
        val device = currentDevice.value ?: return
        val active = activeClient.value
        if (active != null && active.deviceId == device.id && active.host == device.host) {
            active.client.start()
            return
        }
        discardClient()
        clientSetupJob = viewModelScope.launch {
            val identity = withContext(Dispatchers.IO) { identityStore.get() }
            val fresh = repository.device(device.id) ?: return@launch
            val client = RemoteClient(
                host = fresh.host,
                port = fresh.port,
                identity = identity,
                clientModel = Build.MODEL,
                clientVendor = Build.MANUFACTURER,
                appVersion = APP_VERSION,
                pinnedFingerprint = fresh.certificateFingerprint,
                onFingerprintLearned = { fingerprint ->
                    repository.update(fresh.id) { it.copy(certificateFingerprint = fingerprint, paired = true) }
                },
                parentScope = viewModelScope,
                log = { Log.d("RemoteClient", it) },
            )
            activeClient.value = ActiveClient(fresh.id, fresh.host, client)
            if (clientWanted) client.start()
        }
    }

    /** Called when the remote screen is no longer visible. */
    fun disconnect() {
        clientWanted = false
        activeClient.value?.client?.stop()
    }

    private fun discardClient() {
        clientSetupJob?.cancel()
        clientSetupJob = null
        activeClient.value?.client?.stop()
        activeClient.value = null
    }

    // endregion

    // region Pairing

    fun startPairing(device: TvDevice) {
        cancelPairingInternal()
        if (activeClient.value?.deviceId == device.id) discardClient()
        _pairing.value = PairingUi.Connecting(device)
        pairingJob = viewModelScope.launch {
            val session = try {
                val identity = withContext(Dispatchers.IO) { identityStore.get() }
                PairingSession(
                    host = device.host,
                    port = device.pairingPort,
                    identity = identity,
                    clientName = Build.MODEL,
                ).also { pairingSession = it }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _pairing.value = PairingUi.Failed(device, describe(e))
                return@launch
            }
            try {
                session.begin()
                _pairing.value = PairingUi.EnterCode(device)
            } catch (e: CancellationException) {
                session.close()
                throw e
            } catch (e: Exception) {
                session.close()
                _pairing.value = PairingUi.Failed(device, describe(e))
            }
        }
    }

    fun submitPairingCode(code: String) {
        val state = _pairing.value as? PairingUi.EnterCode ?: return
        val session = pairingSession ?: return
        if (!PairingSecret.isWellFormed(code)) {
            _pairing.value = state.copy(wrongCode = true)
            return
        }
        _pairing.value = PairingUi.Verifying(state.device)
        pairingJob = viewModelScope.launch {
            try {
                session.submitCode(code)
                session.close()
                pairingSession = null
                // A new pairing may come with a new TV certificate; learn it again on the next connection.
                repository.update(state.device.id) { it.copy(paired = true, certificateFingerprint = null) }
                _pairing.value = null
                val device = repository.device(state.device.id) ?: return@launch
                discardClient()
                openRemote(device)
                if (clientWanted) connect()
            } catch (e: CancellationException) {
                throw e
            } catch (_: InvalidPairingCodeException) {
                // Nothing was sent; the TV still shows the same code.
                _pairing.value = PairingUi.EnterCode(state.device, wrongCode = true)
            } catch (e: Exception) {
                session.close()
                pairingSession = null
                _pairing.value = PairingUi.Failed(state.device, describe(e))
            }
        }
    }

    fun retryPairing() {
        _pairing.value?.device?.let(::startPairing)
    }

    fun cancelPairing() {
        cancelPairingInternal()
        _pairing.value = null
        if (_screen.value is Screen.Remote && clientWanted) connect()
    }

    private fun cancelPairingInternal() {
        pairingJob?.cancel()
        pairingJob = null
        pairingSession?.close()
        pairingSession = null
    }

    // endregion

    // region Remote actions

    fun sendKey(keyCode: Int, direction: KeyDirection = KeyDirection.SHORT) {
        activeClient.value?.client?.sendKey(keyCode, direction)
    }

    private var launchJob: Job? = null

    fun launchShortcut(shortcut: AppShortcut) {
        val device = currentDevice.value
        val packageName = AppLinks.packageOf(shortcut.link)
        if (device != null && device.adbEnabled && packageName != null) {
            launchJob?.cancel()
            launchJob = viewModelScope.launch { launchWithAdb(device, shortcut, packageName) }
            return
        }
        val client = activeClient.value?.client ?: return
        launchJob?.cancel()
        launchJob = viewModelScope.launch {
            val res = getApplication<Application>().resources
            when (val result = client.launchApp(shortcut.link)) {
                // Next time, start right away with the method this TV accepts.
                is LaunchResult.Started ->
                    if (result.link != shortcut.link) repository.updateShortcutLink(shortcut, result.link)
                LaunchResult.Unsupported -> _notice.value = res.getString(R.string.launch_unsupported)
                LaunchResult.Rejected -> _notice.value = res.getString(R.string.launch_rejected, shortcut.label)
                LaunchResult.StoreOpened -> _notice.value = res.getString(R.string.launch_store_opened, shortcut.label)
                LaunchResult.NotConfirmed -> _notice.value = res.getString(R.string.launch_not_confirmed, shortcut.label)
                LaunchResult.NotConnected -> Unit
            }
        }
    }

    // region ADB

    private val _installedApps = MutableStateFlow<InstalledApps>(InstalledApps.Idle)
    val installedApps: StateFlow<InstalledApps> = _installedApps.asStateFlow()

    /** Reads the launchable apps from the TV over ADB. */
    fun loadInstalledApps() {
        val device = currentDevice.value ?: return
        if (_installedApps.value is InstalledApps.Loading) return
        _installedApps.value = InstalledApps.Loading
        viewModelScope.launch {
            _installedApps.value = try {
                val apps = AdbCommands.parseApps(adbClient(device).shell(AdbCommands.LIST_APPS, onConfirmationNeeded = askToConfirm))
                InstalledApps.Loaded(
                    apps.map { InstalledApp(AppNames.forPackage(it.packageName), it.packageName, it.tvApp) }
                        .sortedWith(compareBy({ !it.tvApp }, { it.name.lowercase() })),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                InstalledApps.Failed(describeAdb(e))
            }
        }
    }

    private suspend fun adbClient(device: TvDevice): AdbClient {
        val identity = withContext(Dispatchers.IO) { identityStore.get() }
        val name = "tvremote@" + Build.MODEL.replace(Regex("[^A-Za-z0-9._-]"), "_")
        return AdbClient(device.host, device.adbPort, identity.privateKey, identity.publicKey, name)
    }

    private val askToConfirm: () -> Unit = {
        _notice.value = getApplication<Application>().getString(R.string.adb_confirm_on_tv)
    }

    private suspend fun launchWithAdb(device: TvDevice, shortcut: AppShortcut, packageName: String) {
        val res = getApplication<Application>().resources
        try {
            val adb = adbClient(device)
            val launched = AdbCommands.launched(adb.shell(AdbCommands.launchTvApp(packageName), onConfirmationNeeded = askToConfirm)) ||
                AdbCommands.launched(adb.shell(AdbCommands.launchApp(packageName), onConfirmationNeeded = askToConfirm))
            if (!launched) _notice.value = res.getString(R.string.adb_app_not_found, shortcut.label, packageName)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            _notice.value = describeAdb(e)
        }
    }

    /** The input button: opens the learned input screen over ADB, otherwise sends the input key. */
    fun pressInput() {
        val device = currentDevice.value ?: return
        val component = device.inputComponent
        if (!device.adbEnabled || component == null) {
            sendKey(TvKey.TV_INPUT)
            return
        }
        viewModelScope.launch {
            try {
                adbClient(device).shell(AdbCommands.startComponent(component), onConfirmationNeeded = askToConfirm)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = describeAdb(e)
            }
        }
    }

    /** Saves the screen currently open on the TV as the target of the input button. */
    fun learnInputScreen() {
        val device = currentDevice.value ?: return
        viewModelScope.launch {
            val res = getApplication<Application>().resources
            try {
                val output = adbClient(device).shell(AdbCommands.CURRENT_ACTIVITY, onConfirmationNeeded = askToConfirm)
                val component = AdbCommands.parseCurrentActivity(output)
                if (component == null) {
                    _notice.value = res.getString(R.string.input_learn_failed)
                } else {
                    repository.update(device.id) { it.copy(inputComponent = component) }
                    _notice.value = res.getString(R.string.input_learned, component)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = describeAdb(e)
            }
        }
    }

    fun resetInputScreen() {
        val device = currentDevice.value ?: return
        repository.update(device.id) { it.copy(inputComponent = null) }
    }

    /** Turns ADB on or off for the current TV; turning it on tests the connection right away. */
    fun setAdbEnabled(enabled: Boolean) {
        val device = currentDevice.value ?: return
        if (!enabled) {
            repository.update(device.id) { it.copy(adbEnabled = false) }
            return
        }
        viewModelScope.launch {
            val res = getApplication<Application>().resources
            _notice.value = res.getString(R.string.adb_connecting, device.host, device.adbPort)
            try {
                adbClient(device).shell("echo ok", onConfirmationNeeded = askToConfirm)
                repository.update(device.id) { it.copy(adbEnabled = true) }
                _notice.value = res.getString(R.string.adb_ready)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _notice.value = describeAdb(e)
            }
        }
    }

    private fun describeAdb(error: Throwable): String {
        val res = getApplication<Application>().resources
        return when (error) {
            is ConnectException, is NoRouteToHostException -> res.getString(R.string.adb_unreachable)
            is AdbAuthRejectedException, is java.io.EOFException, is SocketTimeoutException ->
                res.getString(R.string.adb_not_allowed)
            else -> res.getString(R.string.adb_error, error.message ?: error.javaClass.simpleName)
        }
    }

    // endregion

    private val _notice = MutableStateFlow<String?>(null)

    /** A short message for the user (shown once, then [consumeNotice]). */
    val notice: StateFlow<String?> = _notice.asStateFlow()

    fun consumeNotice() {
        _notice.value = null
    }

    fun sendText(text: String) {
        activeClient.value?.client?.sendText(text)
    }

    fun typeLive(old: String, new: String) {
        activeClient.value?.client?.typeLive(old, new)
    }

    fun setAutoKeyboard(enabled: Boolean) = repository.setAutoKeyboard(enabled)

    fun setLiveTyping(enabled: Boolean) = repository.setLiveTyping(enabled)

    fun addShortcut(label: String, link: String) {
        if (label.isNotBlank() && link.isNotBlank()) repository.addShortcut(AppShortcut(label.trim(), link.trim()))
    }

    fun removeShortcut(shortcut: AppShortcut) = repository.removeShortcut(shortcut)

    fun moveShortcut(from: Int, to: Int) = repository.moveShortcut(from, to)

    fun restoreBuiltInShortcuts() = repository.restoreBuiltInShortcuts()

    fun setHardwareVolumeKeys(enabled: Boolean) = repository.setHardwareVolumeKeys(enabled)

    /** Returns true if the phone's volume key was forwarded to the TV. */
    fun onHardwareVolumeKey(up: Boolean): Boolean {
        if (!handlesHardwareVolumeKeys()) return false
        sendKey(if (up) TvKey.VOLUME_UP else TvKey.VOLUME_DOWN)
        return true
    }

    fun handlesHardwareVolumeKeys(): Boolean =
        _screen.value is Screen.Remote &&
            repository.hardwareVolumeKeys.value &&
            activeClient.value?.client?.isConnected == true

    // endregion

    fun describe(error: Throwable): String {
        val res = getApplication<Application>().resources
        return when (error) {
            is PairingRejectedException -> when (error.status) {
                PairingProtocol.STATUS_BAD_SECRET -> res.getString(R.string.error_pairing_bad_secret)
                PairingProtocol.STATUS_BAD_CONFIGURATION -> res.getString(R.string.error_pairing_bad_configuration)
                else -> res.getString(R.string.error_pairing_rejected, error.status)
            }
            is ConnectException -> res.getString(R.string.error_connection_refused)
            is SocketTimeoutException -> res.getString(R.string.error_timeout)
            is UnknownHostException -> res.getString(R.string.error_unknown_host)
            is NoRouteToHostException -> res.getString(R.string.error_no_route)
            else -> res.getString(R.string.error_generic, error.message ?: error.javaClass.simpleName)
        }
    }

    override fun onCleared() {
        cancelPairingInternal()
        discardClient()
        discovery.stop()
    }

    private fun TvDevice.matches(tv: DiscoveredTv) = name == tv.name || host == tv.host

    private companion object {
        const val APP_VERSION = "1.0.0"
    }
}
