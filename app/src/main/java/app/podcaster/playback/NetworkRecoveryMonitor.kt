package app.podcaster.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log

/**
 * Observes Android's default network and invokes [onValidatedNetworkAvailable] whenever
 * a validated internet connection becomes available (e.g. exiting a dead zone or waking
 * from sleep/Doze).
 */
class NetworkRecoveryMonitor(
    context: Context,
    private val onValidatedNetworkAvailable: () -> Unit,
) {
    private val connectivityManager =
        context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager

    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) {
            if (isValidated(capabilities)) {
                onValidatedNetworkAvailable()
            }
        }
    }

    fun start() {
        val cm = connectivityManager ?: return
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
        }.onFailure {
            Log.w("Podcaster", "Unable to register network recovery callback: ${it.message}")
        }
    }

    fun hasValidatedNetwork(): Boolean {
        val cm = connectivityManager ?: return false
        val active = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(active) ?: return false
        return isValidated(caps)
    }

    private fun isValidated(capabilities: NetworkCapabilities): Boolean =
        capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
