package com.quietroute.vpn.ads

import android.app.Activity
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import kotlin.time.Duration

/** The ad-free build: no ad SDK, nothing shown. The "ads" build has the same API with AdMob behind it. */
object Ads {
    const val ENABLED = false

    /** The last point of the VPN notice: what happens to the user's data. */
    const val DATA_TITLE = "We don't collect your data"
    const val DATA_TEXT = "Quietroute doesn't send your traffic, browsing or personal data to us, and has no ads or tracking. " +
        "Your settings and speed test results stay on this phone."

    val privacyOptionsRequired: Boolean get() = false

    fun start(activity: Activity) {}

    fun afterUserDisconnect(activity: Activity, session: Duration) {}

    fun showPrivacyOptions(activity: Activity) {}
}

@Composable
fun AdCard(modifier: Modifier = Modifier) {}
