package com.openlane.vpn

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.google.android.play.core.review.ReviewManagerFactory
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import kotlinx.coroutines.delay
import com.openlane.vpn.ui.OpenlaneRoot
import com.openlane.vpn.vpn.NetworkWatcher
import com.openlane.vpn.vpn.QuickControls
import com.openlane.vpn.vpn.VpnState

class MainActivity : ComponentActivity() {
    private val viewModel: OpenlaneViewModel by viewModels()
    private var onPermission: ((Boolean) -> Unit)? = null
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // Clear first: the callback may ask again (the next server after a failure), which sets a new one.
        val done = onPermission
        onPermission = null
        done?.invoke(result.resultCode == RESULT_OK)
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}

    /** Without this Android hides the "VPN is on" notification. The VPN itself works either way. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        if (viewModel.model.takeNotificationPrompt()) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    /** Auto-connect rules run while the app is on screen; Android limits starting a VPN from the background. */
    private val networkWatcher by lazy {
        NetworkWatcher(this) { kind, ssid -> viewModel.model.networkChanged(kind, ssid) }
    }

    override fun onStart() {
        super.onStart()
        networkWatcher.start()
    }

    override fun onStop() {
        networkWatcher.stop()
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        viewModel.permissions.launcher = { intent, done ->
            onPermission = done
            vpnPermission.launch(intent)
        }
        setContent {
            val model = viewModel.model
            val toggleRequested by QuickControls.toggleRequested.collectAsState()
            val vpnState by model.engine.state.collectAsState()
            val connected = vpnState is VpnState.Connected
            LaunchedEffect(connected) { if (connected) askForNotifications() }
            LaunchedEffect(toggleRequested) {
                if (toggleRequested) {
                    QuickControls.toggleRequested.value = false
                    model.quickToggle()
                }
            }
            if (model.askForReview) {
                LaunchedEffect(Unit) {
                    model.reviewRequested()
                    delay(2_000) // let "Protected" show first
                    // Google Play decides whether the dialog actually appears; outside Play it does nothing.
                    runCatching {
                        val manager = ReviewManagerFactory.create(this@MainActivity)
                        manager.launchReview(this@MainActivity, manager.requestReview())
                    }
                }
            }
            OpenlaneRoot(model)
        }
    }

    override fun onDestroy() {
        viewModel.permissions.launcher = null
        super.onDestroy()
    }
}
