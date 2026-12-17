package com.lolremote.data.discovery

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.nio.charset.StandardCharsets
import kotlin.coroutines.resume

data class DiscoveredEndpoint(
    val host: String,
    val port: Int
)

class LanDiscoveryManager(private val context: Context) {
    private val nsdManager: NsdManager? =
        context.getSystemService(Context.NSD_SERVICE) as? NsdManager

    suspend fun discoverServer(
        expectedServerId: String,
        timeoutMs: Long = 3500L
    ): DiscoveredEndpoint? {
        val manager = nsdManager ?: return null
        val wifiManager =
            context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        val multicastLock = wifiManager?.createMulticastLock("lolremote-nsd")?.apply {
            setReferenceCounted(false)
            runCatching { acquire() }
        }

        return try {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine { cont ->
                    val discoveryListener = object : NsdManager.DiscoveryListener {
                        override fun onDiscoveryStarted(serviceType: String) {}
                        override fun onDiscoveryStopped(serviceType: String) {}
                        override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                            runCatching { manager.stopServiceDiscovery(this) }
                            if (cont.isActive) cont.resume(null)
                        }

                        override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {
                            runCatching { manager.stopServiceDiscovery(this) }
                        }

                        override fun onServiceLost(serviceInfo: NsdServiceInfo) {}

                        override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                            val outerListener = this
                            @Suppress("DEPRECATION")
                            manager.resolveService(
                                serviceInfo,
                                object : NsdManager.ResolveListener {
                                    override fun onResolveFailed(
                                        si: NsdServiceInfo,
                                        errorCode: Int
                                    ) {
                                    }

                                    override fun onServiceResolved(resolved: NsdServiceInfo) {
                                        val serverIdBytes = resolved.attributes["serverId"]
                                        val discoveredId = serverIdBytes?.toString(
                                            StandardCharsets.UTF_8
                                        )
                                        if (discoveredId != expectedServerId) return

                                        @Suppress("DEPRECATION")
                                        val host = resolved.host
                                        val hostIp = (host as? Inet4Address)?.hostAddress
                                            ?: host?.hostAddress
                                            ?: return
                                        val port = resolved.port
                                        if (port > 0 && cont.isActive) {
                                            runCatching {
                                                manager.stopServiceDiscovery(outerListener)
                                            }
                                            cont.resume(DiscoveredEndpoint(hostIp, port))
                                        }
                                    }
                                }
                            )
                        }
                    }

                    runCatching {
                        manager.discoverServices(
                            "_lolremote._tcp.",
                            NsdManager.PROTOCOL_DNS_SD,
                            discoveryListener
                        )
                    }.onFailure {
                        if (cont.isActive) cont.resume(null)
                    }

                    cont.invokeOnCancellation {
                        runCatching { manager.stopServiceDiscovery(discoveryListener) }
                    }
                }
            }
        } finally {
            runCatching {
                if (multicastLock?.isHeld == true) {
                    multicastLock.release()
                }
            }
        }
    }
}
