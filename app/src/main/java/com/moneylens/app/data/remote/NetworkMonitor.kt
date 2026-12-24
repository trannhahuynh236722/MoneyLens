package com.moneylens.app.data.remote

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext

enum class DataMode {
    REMOTE,
    LOCAL
}

object NetworkMonitor {
    /**
     * Checks whether the device currently has an active network with internet capability.
     */
    fun isOnline(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val network = cm.activeNetwork ?: return false
        val capabilities = cm.getNetworkCapabilities(network) ?: return false
        return capabilities.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Resolves the active data mode: Remote SQL when authenticated and online, Local otherwise.
     */
    fun resolveDataMode(isLoggedIn: Boolean, isOnline: Boolean): DataMode =
        if (isLoggedIn && isOnline) DataMode.REMOTE else DataMode.LOCAL
}

@Composable
fun rememberIsOnline(): State<Boolean> {
    val context = LocalContext.current.applicationContext
    val state = remember(context) { mutableStateOf(NetworkMonitor.isOnline(context)) }

    DisposableEffect(context) {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        if (cm == null) {
            state.value = false
            return@DisposableEffect onDispose {}
        }

        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                state.value = NetworkMonitor.isOnline(context)
            }

            override fun onLost(network: Network) {
                state.value = NetworkMonitor.isOnline(context)
            }

            override fun onCapabilitiesChanged(
                network: Network,
                networkCapabilities: NetworkCapabilities
            ) {
                state.value = NetworkMonitor.isOnline(context)
            }
        }

        val request = NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()

        runCatching { cm.registerNetworkCallback(request, callback) }
            .onFailure { state.value = NetworkMonitor.isOnline(context) }

        onDispose {
            runCatching { cm.unregisterNetworkCallback(callback) }
        }
    }

    return state
}
