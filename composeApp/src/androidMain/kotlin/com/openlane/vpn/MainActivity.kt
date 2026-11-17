package com.openlane.vpn

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.remember
import androidx.lifecycle.lifecycleScope
import com.openlane.vpn.data.VpnGateSource
import com.openlane.vpn.ui.App
import com.openlane.vpn.vpn.OpenVpnEngine

class MainActivity : ComponentActivity() {
    private var onPermission: ((Boolean) -> Unit)? = null
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        onPermission?.invoke(result.resultCode == RESULT_OK)
        onPermission = null
    }

    private fun askPermission(intent: Intent, done: (Boolean) -> Unit) {
        onPermission = done
        vpnPermission.launch(intent)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            val model = remember {
                val store = AndroidStore(applicationContext)
                val engine = OpenVpnEngine(applicationContext, lifecycleScope, ::askPermission)
                AppModel(store, engine, VpnGateSource(store), lifecycleScope)
            }
            App(model)
        }
    }
}
