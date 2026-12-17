package app.tvremote.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.net.Inet4Address
import java.net.InetAddress
import kotlin.coroutines.resume

data class DiscoveredTv(val name: String, val host: String, val port: Int)

/**
 * Finds Android / Google TVs in the local network. They announce the remote
 * service as `_androidtvremote2._tcp` over mDNS.
 */
class TvDiscovery(context: Context, private val scope: CoroutineScope) {
    private val nsd = context.applicationContext.getSystemService(Context.NSD_SERVICE) as NsdManager

    private val _devices = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    val devices: StateFlow<List<DiscoveredTv>> = _devices.asStateFlow()

    private val _searching = MutableStateFlow(false)
    val searching: StateFlow<Boolean> = _searching.asStateFlow()

    private var listener: NsdManager.DiscoveryListener? = null
    private var resolverJob: Job? = null
    private var pending: Channel<NsdServiceInfo>? = null

    fun start() {
        if (listener != null) return
        val queue = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        pending = queue
        // Resolve one service at a time: older Android versions fail parallel resolves.
        resolverJob = scope.launch {
            for (info in queue) {
                val resolved = resolve(info) ?: continue
                _devices.update { list -> list.filterNot { it.name == resolved.name } + resolved }
            }
        }
        val l = object : NsdManager.DiscoveryListener {
            override fun onDiscoveryStarted(serviceType: String) {
                _searching.value = true
            }

            override fun onServiceFound(info: NsdServiceInfo) {
                queue.trySend(info)
            }

            override fun onServiceLost(info: NsdServiceInfo) {
                _devices.update { list -> list.filterNot { it.name == info.serviceName } }
            }

            override fun onDiscoveryStopped(serviceType: String) {
                _searching.value = false
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery failed to start: $errorCode")
                _searching.value = false
            }

            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                Log.w(TAG, "Discovery failed to stop: $errorCode")
            }
        }
        listener = l
        runCatching { nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, l) }
            .onFailure { Log.w(TAG, "discoverServices", it) }
    }

    fun stop() {
        listener?.let { runCatching { nsd.stopServiceDiscovery(it) } }
        listener = null
        pending?.close()
        pending = null
        resolverJob?.cancel()
        resolverJob = null
        _searching.value = false
        _devices.value = emptyList()
    }

    @Suppress("DEPRECATION") // resolveService works on all versions; the API 34 replacement does not exist earlier.
    private suspend fun resolve(info: NsdServiceInfo): DiscoveredTv? {
        repeat(3) { attempt ->
            val result = suspendCancellableCoroutine { cont ->
                runCatching {
                    nsd.resolveService(info, object : NsdManager.ResolveListener {
                        override fun onResolveFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                            if (cont.isActive) cont.resume(Result.failure<NsdServiceInfo>(ResolveFailed(errorCode)))
                        }

                        override fun onServiceResolved(serviceInfo: NsdServiceInfo) {
                            if (cont.isActive) cont.resume(Result.success(serviceInfo))
                        }
                    })
                }.onFailure { if (cont.isActive) cont.resume(Result.failure(it)) }
            }
            val resolved = result.getOrNull()
            if (resolved != null) {
                val address = hostAddress(resolved) ?: return null
                return DiscoveredTv(name = resolved.serviceName, host = address, port = resolved.port)
            }
            Log.d(TAG, "Resolve of ${info.serviceName} failed (attempt $attempt): ${result.exceptionOrNull()}")
            delay(300L * (attempt + 1))
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun hostAddress(info: NsdServiceInfo): String? {
        val addresses: List<InetAddress> = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            info.hostAddresses
        } else {
            listOfNotNull(info.host)
        }
        val preferred = addresses.firstOrNull { it is Inet4Address } ?: addresses.firstOrNull()
        return preferred?.hostAddress
    }

    private class ResolveFailed(code: Int) : Exception("Resolve failed with code $code")

    private companion object {
        const val TAG = "TvDiscovery"
        const val SERVICE_TYPE = "_androidtvremote2._tcp."
    }
}
