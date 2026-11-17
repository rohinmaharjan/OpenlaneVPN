package com.openlane.vpn

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import com.google.android.play.core.review.ReviewManagerFactory
import com.google.android.play.core.ktx.launchReview
import com.google.android.play.core.ktx.requestReview
import kotlinx.coroutines.delay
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
        setContent {
            val model = viewModel.model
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
