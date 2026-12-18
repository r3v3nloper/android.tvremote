package app.tvremote.protocol

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.io.BufferedInputStream
import java.io.EOFException
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.SocketException
import java.util.concurrent.atomic.AtomicInteger
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

sealed interface ConnectionState {
    /** Not started, or stopped. */
    data object Disconnected : ConnectionState

    /** Connecting or waiting to reconnect. [lastError] is the reason the previous attempt failed. */
    data class Connecting(val attempt: Int, val lastError: Throwable?) : ConnectionState

    data object Connected : ConnectionState

    /** The TV does not accept our certificate (never paired, or the pairing was removed on the TV). */
    data object NeedsPairing : ConnectionState

    /** The TV presents a different certificate than before (factory reset, or someone in between). */
    data object CertificateChanged : ConnectionState
}

/** A message the TV sent, kept for the device info screen (to see what the TV reports and when). */
data class TvEvent(val time: Long, val kind: String, val details: String)

/** The text field that currently has focus on the TV, as the TV reported it. */
data class ImeField(val value: String, val start: Int, val end: Int, val label: String)

data class VolumeInfo(val level: Int, val max: Int, val muted: Boolean)

data class TvState(
    val powerOn: Boolean? = null,
    val volume: VolumeInfo? = null,
    val currentApp: String? = null,
    val model: String? = null,
    val vendor: String? = null,
    /** Feature bits the TV announced (RemoteProtocol.FEATURE_*), null until it did. */
    val tvFeatures: Int? = null,
) {
    /** Unknown counts as supported, so nothing is blocked before the TV has told. */
    fun supports(feature: Int): Boolean = tvFeatures?.let { it and feature != 0 } ?: true
}

/** One attempt of the last app launch, for the device info screen. */
data class LaunchStep(val link: String, val result: LaunchResult, val appInFront: String?)

sealed interface LaunchResult {
    /** The TV reported the app in front after [link]. */
    data class Started(val link: String) : LaunchResult

    /** Sent, but the TV did not confirm (it may not report the app in front). */
    data object NotConfirmed : LaunchResult

    /** The TV does not announce app-link support; nothing was sent. */
    data object Unsupported : LaunchResult

    /** The TV dropped the connection in answer to the link. */
    data object Rejected : LaunchResult

    /** The TV opened the app's Play Store page instead of the app. */
    data object StoreOpened : LaunchResult

    data object NotConnected : LaunchResult
}

/**
 * Keeps a remote-control connection to one TV open while started, reconnecting
 * with backoff when it drops, and exposes what the TV reports about itself.
 */
class RemoteClient(
    private val host: String,
    private val port: Int,
    private val identity: ClientIdentity,
    private val clientModel: String,
    private val clientVendor: String,
    private val appVersion: String,
    pinnedFingerprint: String?,
    private val onFingerprintLearned: (String) -> Unit,
    parentScope: CoroutineScope,
    private val log: (String) -> Unit = {},
) {
    private val scope = CoroutineScope(
        parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + Dispatchers.IO,
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    private val writeDispatcher = Dispatchers.IO.limitedParallelism(1)

    private val _state = MutableStateFlow<ConnectionState>(ConnectionState.Disconnected)
    val state: StateFlow<ConnectionState> = _state.asStateFlow()

    private val _tvState = MutableStateFlow(TvState())
    val tvState: StateFlow<TvState> = _tvState.asStateFlow()

    private val _imeField = MutableStateFlow<ImeField?>(null)
    val imeField: StateFlow<ImeField?> = _imeField.asStateFlow()

    private val _keyboardRequests = MutableSharedFlow<ImeField>(extraBufferCapacity = 4)

    /** Emits whenever the TV asks for a keyboard, i.e. the user focused a text field on the TV. */
    val keyboardRequests: SharedFlow<ImeField> = _keyboardRequests.asSharedFlow()

    private val _keyboardDismissals = MutableSharedFlow<Unit>(extraBufferCapacity = 4)

    /** Emits when the TV reports that no text field has focus any more. */
    val keyboardDismissals: SharedFlow<Unit> = _keyboardDismissals.asSharedFlow()

    /** Field counter of the last keyboard request, so one focused field asks only once. */
    @Volatile private var lastRequestedField = 0

    @Volatile private var pin: String? = pinnedFingerprint
    @Volatile private var connection: Connection? = null
    @Volatile private var features = RemoteProtocol.SUPPORTED_FEATURES
    @Volatile private var imeCounter = 0
    @Volatile private var imeFieldCounter = 0
    @Volatile private var hasImeCounter = false
    @Volatile private var hasImeFieldCounter = false

    /** Incremented by every start/stop so a finished run cannot overwrite a newer state. */
    private val generation = AtomicInteger()
    private var runJob: Job? = null

    @Synchronized
    fun start() {
        if (runJob?.isActive == true) return
        val gen = generation.incrementAndGet()
        runJob = scope.launch { runLoop(gen) }
    }

    @Synchronized
    fun stop() {
        generation.incrementAndGet()
        runJob?.cancel()
        runJob = null
        connection?.close()
        connection = null
        _state.value = ConnectionState.Disconnected
    }

    val isConnected: Boolean get() = connection != null

    fun sendKey(keyCode: Int, direction: KeyDirection = KeyDirection.SHORT): Boolean =
        send(RemoteProtocol.keyInject(keyCode, direction))

    fun launchAppLink(link: String): Boolean = send(RemoteProtocol.appLink(link))

    /**
     * Starts an app. For links that start an app by its ID, the TV's report of the app in front is
     * used to check that it worked; if not, the next launch method is tried. Some TVs answer a link
     * they cannot handle by dropping the connection; then no further method is tried.
     */
    suspend fun launchApp(link: String, attemptTimeoutMs: Long = 3_000): LaunchResult {
        _lastLaunch.value = emptyList()
        if (state.value != ConnectionState.Connected) return LaunchResult.NotConnected
        if (!_tvState.value.supports(RemoteProtocol.FEATURE_APP_LINK)) return LaunchResult.Unsupported
        val packageName = AppLinks.packageOf(link)
        if (packageName == null || _tvState.value.currentApp == null) {
            // A plain deep link, or a TV that never reports the app in front: only a drop can be seen.
            return attemptLaunch(AppLinks.normalize(link), packageName, DROP_WATCH_MS)
        }
        val candidates = (listOf(AppLinks.normalize(link)) + AppLinks.launchCandidates(packageName)).distinct()
        for (candidate in candidates) {
            when (val result = attemptLaunch(candidate, packageName, attemptTimeoutMs)) {
                LaunchResult.NotConfirmed -> log("Launching $packageName with $candidate was not confirmed")
                else -> return result
            }
        }
        return LaunchResult.NotConfirmed
    }

    private val _lastLaunch = MutableStateFlow<List<LaunchStep>>(emptyList())

    /** What happened at each attempt of the last app launch. */
    val lastLaunch: StateFlow<List<LaunchStep>> = _lastLaunch.asStateFlow()

    private suspend fun attemptLaunch(link: String, packageName: String?, timeoutMs: Long): LaunchResult {
        val before = _tvState.value.currentApp
        val result = if (!launchAppLink(link)) {
            LaunchResult.NotConnected
        } else {
            val outcome = withTimeoutOrNull(timeoutMs) {
                combine(state, tvState) { connection, tv -> connection to tv }.first { (connection, tv) ->
                    connection != ConnectionState.Connected ||
                        (packageName != null && tv.currentApp == packageName) ||
                        (tv.currentApp == PLAY_STORE && before != PLAY_STORE)
                }
            }
            when {
                outcome == null -> LaunchResult.NotConfirmed
                outcome.first != ConnectionState.Connected -> LaunchResult.Rejected
                // The Play Store showing the app's page is what this TV does with the link; trying further
                // methods would only cover it up (or cost a reconnect), so stop here.
                outcome.second.currentApp == PLAY_STORE && packageName != PLAY_STORE -> LaunchResult.StoreOpened
                else -> LaunchResult.Started(link)
            }
        }
        _lastLaunch.update { it + LaunchStep(link, result, _tvState.value.currentApp) }
        return result
    }

    /** Sends one piece of text to the focused field (insert-style use: called once per word). */
    fun sendText(text: String): Boolean =
        text.isNotEmpty() && send(RemoteProtocol.imeBatchEdit(imeCounter, imeFieldCounter, text))

    /**
     * Live typing: the phone field changed from [old] to [new]; sends only the difference
     * (see [TextDelta]), because the TV inserts each edit instead of replacing the field.
     */
    fun typeLive(old: String, new: String): Boolean {
        if (connection == null) return false
        val delta = TextDelta.between(old, new)
        repeat(delta.deletions) { sendKey(TvKey.DEL) }
        if (delta.insertion.isNotEmpty()) sendText(delta.insertion)
        _imeField.update { (it ?: ImeField("", 0, 0, "")).copy(value = new, start = new.length, end = new.length) }
        return true
    }

    /** Queues a message; messages are written in the order they were queued. */
    private fun send(message: ByteArray): Boolean {
        val target = connection ?: return false
        scope.launch(writeDispatcher) {
            try {
                target.send(message)
            } catch (e: IOException) {
                log("Write failed: $e")
                target.close() // makes the reader fail and reconnect
            }
        }
        return true
    }

    private fun setState(gen: Int, value: ConnectionState) {
        synchronized(this) {
            if (generation.get() == gen) _state.value = value
        }
    }

    private suspend fun runLoop(gen: Int) {
        var attempt = 0
        var lastError: Throwable? = null
        var suspectedRejections = 0
        while (true) {
            setState(gen, ConnectionState.Connecting(attempt, lastError))
            val trust = PinningTrustManager(pin)
            val progress = SessionProgress()
            val failure = try {
                runSession(gen, trust, progress)
                EOFException("Connection closed by TV")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                e
            }
            currentCoroutineContext().ensureActive()
            log("Connection to $host ended: $failure")

            if (trust.pinMismatch) {
                setState(gen, ConnectionState.CertificateChanged)
                return
            }
            if (progress.receivedMessage) {
                attempt = 0
                suspectedRejections = 0
            } else if (progress.tcpConnected && (failure is SSLException || failure.isConnectionDrop())) {
                // The TV rejects an unknown certificate during or right after the TLS handshake. Depending
                // on timing the client sees a TLS alert, or only a reset / broken pipe while it is still
                // sending its part of the handshake. A single drop can also be a flaky network, so be
                // explicit only for a clear certificate alert, and otherwise only after repeated drops.
                suspectedRejections++
                if (failure.isCertificateAlert() || suspectedRejections >= 3) {
                    setState(gen, ConnectionState.NeedsPairing)
                    return
                }
            }
            lastError = failure
            attempt++
            setState(gen, ConnectionState.Connecting(attempt, lastError))
            delay(backoffMillis(attempt))
        }
    }

    private class SessionProgress {
        @Volatile var tcpConnected = false
        @Volatile var receivedMessage = false
    }

    private suspend fun runSession(gen: Int, trust: PinningTrustManager, progress: SessionProgress) = coroutineScope {
        val socket = identity.sslContext(trust).socketFactory.createSocket() as SSLSocket
        // Blocking socket calls ignore coroutine cancellation; closing the socket unblocks them.
        val closer = launch {
            try {
                awaitCancellation()
            } finally {
                runCatching { socket.close() }
            }
        }
        try {
            socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
            progress.tcpConnected = true
            socket.soTimeout = IDLE_TIMEOUT_MS // the TV pings every few seconds
            socket.tcpNoDelay = true
            socket.startHandshake()

            val conn = Connection(socket, socket.outputStream)
            val input = BufferedInputStream(socket.inputStream)
            while (true) {
                val message = ProtoMessage.parse(ProtoFraming.read(input))
                if (!progress.receivedMessage) {
                    progress.receivedMessage = true
                    learnPin(trust)
                }
                handle(gen, conn, message)
            }
        } finally {
            connection = null
            runCatching { socket.close() }
            closer.cancel()
        }
    }

    private fun learnPin(trust: PinningTrustManager) {
        if (pin != null) return
        val certificate = trust.serverCertificate ?: return
        val fingerprint = PinningTrustManager.fingerprint(certificate)
        pin = fingerprint
        onFingerprintLearned(fingerprint)
    }

    private val _events = MutableStateFlow<List<TvEvent>>(emptyList())

    /** The last messages the TV sent (pings and volume excluded), newest last. */
    val events: StateFlow<List<TvEvent>> = _events.asStateFlow()

    private fun record(message: ProtoMessage) {
        val event = when {
            message.has(RemoteProtocol.FIELD_PING_REQUEST) || message.has(RemoteProtocol.FIELD_SET_VOLUME_LEVEL) -> return
            message.has(RemoteProtocol.FIELD_IME_KEY_INJECT) -> {
                val inject = message.message(RemoteProtocol.FIELD_IME_KEY_INJECT)!!
                val app = inject.message(1)
                val field = inject.message(2)
                TvEvent(
                    System.currentTimeMillis(), "ime_key_inject",
                    "app=${app?.string(12)} counter=${app?.int(1)} " +
                        (field?.let { "field=${it.int(1)} text=\"${it.string(2)}\" label=\"${it.string(6)}\"" } ?: "kein Feld"),
                )
            }
            message.has(RemoteProtocol.FIELD_IME_SHOW_REQUEST) -> {
                val field = message.message(RemoteProtocol.FIELD_IME_SHOW_REQUEST)?.message(2)
                TvEvent(
                    System.currentTimeMillis(), "ime_show_request",
                    field?.let { "field=${it.int(1)} text=\"${it.string(2)}\" label=\"${it.string(6)}\"" } ?: "leer",
                )
            }
            message.has(RemoteProtocol.FIELD_IME_BATCH_EDIT) -> {
                val edit = message.message(RemoteProtocol.FIELD_IME_BATCH_EDIT)!!
                val text = edit.messages(3).joinToString { it.message(2)?.string(3).orEmpty() }
                TvEvent(System.currentTimeMillis(), "ime_batch_edit", "counter=${edit.int(1)} field=${edit.int(2)} text=\"$text\"")
            }
            else -> TvEvent(System.currentTimeMillis(), "message", "fields=${message.fieldNumbers}")
        }
        _events.update { (it + event).takeLast(MAX_EVENTS) }
    }

    private fun handle(gen: Int, conn: Connection, message: ProtoMessage) {
        record(message)
        when {
            message.has(RemoteProtocol.FIELD_PING_REQUEST) -> {
                val value = message.message(RemoteProtocol.FIELD_PING_REQUEST)?.int(1) ?: 0
                conn.send(RemoteProtocol.pingResponse(value))
            }

            message.has(RemoteProtocol.FIELD_CONFIGURE) -> {
                val configure = message.message(RemoteProtocol.FIELD_CONFIGURE)!!
                val tvFeatures = configure.int(1)
                features = if (tvFeatures != 0) RemoteProtocol.SUPPORTED_FEATURES and tvFeatures
                else RemoteProtocol.SUPPORTED_FEATURES
                _tvState.update { it.copy(tvFeatures = tvFeatures.takeIf { f -> f != 0 }) }
                configure.message(2)?.let { info ->
                    _tvState.update {
                        it.copy(model = info.string(1).ifBlank { null }, vendor = info.string(2).ifBlank { null })
                    }
                }
                conn.send(RemoteProtocol.configure(features, clientModel, clientVendor, appVersion))
                markConnected(gen, conn)
            }

            message.has(RemoteProtocol.FIELD_SET_ACTIVE) -> {
                conn.send(RemoteProtocol.setActive(features))
                markConnected(gen, conn)
            }

            message.has(RemoteProtocol.FIELD_START) -> {
                val started = message.message(RemoteProtocol.FIELD_START)?.bool(1) ?: false
                _tvState.update { it.copy(powerOn = started) }
            }

            message.has(RemoteProtocol.FIELD_SET_VOLUME_LEVEL) -> {
                val volume = message.message(RemoteProtocol.FIELD_SET_VOLUME_LEVEL)!!
                _tvState.update {
                    it.copy(volume = VolumeInfo(level = volume.int(7), max = volume.int(6), muted = volume.bool(8)))
                }
            }

            // The TV announces the focused text field (and the foreground app) here. Text sent later must
            // carry this field's counters, otherwise the TV silently drops it.
            message.has(RemoteProtocol.FIELD_IME_KEY_INJECT) -> {
                val inject = message.message(RemoteProtocol.FIELD_IME_KEY_INJECT)!!
                val appInfo = inject.message(1)
                val app = appInfo?.string(12)?.ifBlank { null }
                if (app != null) _tvState.update { it.copy(currentApp = app) }
                imeCounter = appInfo?.int(1) ?: 0
                val status = inject.message(2)
                imeFieldCounter = status?.int(1) ?: 0
                hasImeCounter = imeCounter != 0
                hasImeFieldCounter = imeFieldCounter != 0
                if (status != null && imeFieldCounter != 0) {
                    // Many TVs never send remote_ime_show_request: a key inject that carries a text
                    // field (with its own counter) is how they say "a text field got focus".
                    val field = status.toImeField()
                    _imeField.value = field
                    if (imeFieldCounter != lastRequestedField) {
                        lastRequestedField = imeFieldCounter
                        _keyboardRequests.tryEmit(field)
                    }
                } else {
                    // Focus left the text field (e.g. another app came to the front).
                    _imeField.value = null
                    if (lastRequestedField != 0) {
                        lastRequestedField = 0
                        _keyboardDismissals.tryEmit(Unit)
                    }
                }
            }

            // The TV wants a keyboard: a text field got focus. Its status carries the current content.
            message.has(RemoteProtocol.FIELD_IME_SHOW_REQUEST) -> {
                val status = message.message(RemoteProtocol.FIELD_IME_SHOW_REQUEST)?.message(2)
                if (status != null) {
                    imeFieldCounter = status.int(1)
                    hasImeFieldCounter = true
                }
                val field = status?.toImeField() ?: _imeField.value ?: ImeField("", 0, 0, "")
                _imeField.value = field
                lastRequestedField = imeFieldCounter
                _keyboardRequests.tryEmit(field)
            }

            // Counters are a fallback only: some TVs report them solely through their own batch edits.
            // The edit also tells what the field now contains (e.g. after typing on the TV itself).
            message.has(RemoteProtocol.FIELD_IME_BATCH_EDIT) -> {
                val edit = message.message(RemoteProtocol.FIELD_IME_BATCH_EDIT)!!
                if (!hasImeCounter) imeCounter = edit.int(1)
                if (!hasImeFieldCounter) imeFieldCounter = edit.int(2)
                edit.messages(3).lastOrNull()?.message(2)?.let { obj ->
                    val label = _imeField.value?.label.orEmpty()
                    _imeField.value = ImeField(obj.string(3), obj.int(1), obj.int(2), label)
                }
            }

            message.has(RemoteProtocol.FIELD_ERROR) -> log("TV reported an error: ${message.fieldNumbers}")
        }
    }

    private fun markConnected(gen: Int, conn: Connection) {
        if (connection !== conn) {
            connection = conn
            setState(gen, ConnectionState.Connected)
        }
    }

    /** RemoteTextFieldStatus: counter_field = 1, value = 2, start = 3, end = 4, label = 6. */
    private fun ProtoMessage.toImeField() = ImeField(string(2), int(3), int(4), string(6))

    private class Connection(private val socket: SSLSocket, private val output: OutputStream) {
        fun send(message: ByteArray) = synchronized(this) { ProtoFraming.write(output, message) }
        fun close() {
            runCatching { socket.close() }
        }
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 5_000
        const val IDLE_TIMEOUT_MS = 20_000
        const val DROP_WATCH_MS = 2_000L
        const val MAX_EVENTS = 12
        const val PLAY_STORE = "com.android.vending"

        fun backoffMillis(attempt: Int): Long = (500L shl (attempt - 1).coerceIn(0, 5)).coerceAtMost(10_000L)

        fun Throwable.isConnectionDrop() = this is EOFException || this is SocketException

        fun Throwable.isCertificateAlert(): Boolean {
            // TLS exceptions can have cyclic cause chains, so walk a bounded number of distinct causes.
            val seen = HashSet<Throwable>()
            val text = generateSequence(this) { it.cause }
                .takeWhile { seen.add(it) }
                .take(8)
                .joinToString(" ") { it.message.orEmpty() }
                .lowercase()
            return "certificate" in text || "bad_certificate" in text || "unknown_ca" in text
        }
    }
}
