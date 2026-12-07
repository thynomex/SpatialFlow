package com.codetrio.spatialflow.data.lastfm

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.Closeable

data class LastFmNetworkState(val connected: Boolean = false, val wifi: Boolean = false) {
    fun permits(wifiOnly: Boolean): Boolean = connected && (!wifiOnly || wifi)
}

class LastFmNetworkMonitor(context: Context) : Closeable {
    private val manager = context.getSystemService(ConnectivityManager::class.java)
    private val mutableState = MutableStateFlow(LastFmNetworkState())
    val state: StateFlow<LastFmNetworkState> = mutableState.asStateFlow()
    private var registered = false
    @Volatile private var active: Network? = null
    val hasPermission: Boolean

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            active = network
            mutableState.value = LastFmNetworkState()
        }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (network == active) update(capabilities)
        }
        override fun onLost(network: Network) {
            if (network == active) {
                active = null
                mutableState.value = LastFmNetworkState()
            }
        }
    }

    init {
        hasPermission = try {
            active = manager.activeNetwork
            active?.let { update(manager.getNetworkCapabilities(it)) }
            manager.registerDefaultNetworkCallback(callback)
            registered = true
            true
        } catch (_: SecurityException) { false }
    }

    private fun update(capabilities: NetworkCapabilities?) {
        mutableState.value = LastFmNetworkState(
            connected = capabilities?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true &&
                capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED),
            wifi = capabilities?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        )
    }

    override fun close() {
        if (registered) manager.unregisterNetworkCallback(callback)
        registered = false
        mutableState.value = LastFmNetworkState()
    }
}
