package com.gabriel.agentwatch.mobile

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.gabriel.agentwatch.mobile.push.MobileNotifications
import com.gabriel.agentwatch.mobile.push.MobilePush
import com.gabriel.agentwatch.mobile.ui.MobileApp
import com.gabriel.agentwatch.mobile.ui.theme.AgentWatchMobileTheme
import com.gabriel.agentwatch.model.AgentKey
import com.gabriel.agentwatch.network.RelayRepository

/** The phone client: a first-class relay client next to the watch (AGENTS.md §1.6). */
class MainActivity : ComponentActivity() {
    private var pendingDeepLink by mutableStateOf<AgentKey?>(null)
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The app draws behind the system bars (targetSdk 36) and follows the system's
        // light/dark setting (android/ARCHITECTURE.md §5e).
        enableEdgeToEdge()
        pendingDeepLink = MobileNotifications.agentOf(intent)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
                Log.d("MainActivity", "Notification permission granted: $granted")
            }.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        MobilePush.fetchToken(this)

        setContent {
            AgentWatchMobileTheme {
                MobileApp(
                    deepLink = pendingDeepLink,
                    onDeepLinkHandled = { pendingDeepLink = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        MobileNotifications.agentOf(intent)?.let { pendingDeepLink = it }
    }

    // The SSE stream lives only while the app is in the foreground (battery); push arrives
    // through FCM, so the chat list is fresh again on the next start.
    override fun onStart() {
        super.onStart()
        RelayRepository.start(this)
        MobilePush.ensure(this)
        registerNetworkReconnect()
    }

    override fun onStop() {
        super.onStop()
        unregisterNetworkReconnect()
        RelayRepository.stop()
    }

    /**
     * Wakes an offline SSE stream and flushes any queued outbox messages the moment Wi-Fi or
     * cellular connectivity returns (instead of waiting out exponential SSE backoff).
     */
    private fun registerNetworkReconnect() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                RelayRepository.reconnectNow()
                MobileApplication.outboxDispatcher(this@MainActivity)?.onNetworkAvailable()
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(callback)
            networkCallback = callback
        }
    }

    private fun unregisterNetworkReconnect() {
        val callback = networkCallback ?: return
        networkCallback = null
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        runCatching { cm.unregisterNetworkCallback(callback) }
    }
}
