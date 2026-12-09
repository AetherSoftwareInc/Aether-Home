package com.aether.home.data.network

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

/**
 * Beobachtet die Internetverbindung. Der Callback ist nur registriert, solange jemand
 * zuhört (WhileSubscribed) – im Hintergrund also keine Last.
 */
class ConnectivityMonitor(context: Context, scope: CoroutineScope) {

    private val cm: ConnectivityManager = context.getSystemService(ConnectivityManager::class.java)

    val isOnline: StateFlow<Boolean> = callbackFlow {
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                trySend(currentlyOnline())
            }

            override fun onLost(network: Network) {
                trySend(false)
            }

            override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
                trySend(caps.hasInternet())
            }
        }
        cm.registerDefaultNetworkCallback(callback)
        trySend(currentlyOnline())
        awaitClose { cm.unregisterNetworkCallback(callback) }
    }
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), currentlyOnline())

    fun currentlyOnline(): Boolean = cm.getNetworkCapabilities(cm.activeNetwork)?.hasInternet() == true

    /** Mobile Daten o. Ä. – große Downloads (Stimmpakete) nur nach Zustimmung. */
    fun isMetered(): Boolean = cm.isActiveNetworkMetered

    private fun NetworkCapabilities.hasInternet() =
        hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
