package com.openlane.vpn

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import com.openlane.vpn.ui.OpenlaneRoot

class MainActivity : ComponentActivity() {
    private val viewModel: OpenlaneViewModel by viewModels()
    private var onPermission: ((Boolean) -> Unit)? = null
    private val vpnPermission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        // Clear first: the callback may ask again (the next server after a failure), which sets a new one.
        val done = onPermission
        onPermission = null
        done?.invoke(result.resultCode == RESULT_OK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        viewModel.permissions.launcher = { intent, done ->
            onPermission = done
            vpnPermission.launch(intent)
        }
        setContent { OpenlaneRoot(viewModel.model) }
    }

    override fun onDestroy() {
        viewModel.permissions.launcher = null
        super.onDestroy()
    }
}
