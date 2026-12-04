package com.quietroute.vpn.ads

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.FullScreenContentCallback
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.MobileAds
import com.google.android.gms.ads.interstitial.InterstitialAd
import com.google.android.gms.ads.interstitial.InterstitialAdLoadCallback
import com.google.android.ump.ConsentInformation
import com.google.android.ump.ConsentRequestParameters
import com.google.android.ump.UserMessagingPlatform
import com.quietroute.vpn.BuildConfig
import kotlin.concurrent.thread
import kotlin.time.Duration

/**
 * Ads, kept calm: one native ad card on the Connect screen, and a full-screen ad only now and then
 * after the user turns the VPN off themselves (see [AdRules]). Nothing before the VPN notice is
 * accepted, nothing in onboarding, Settings or while connecting, and never in the user's traffic.
 * Users in the EEA, UK and Switzerland are asked for consent first (Google's consent form).
 */
object Ads {
    const val ENABLED = true

    const val DATA_TITLE = "Your data, and the ads"
    const val DATA_TEXT = "Quietroute doesn't send your traffic or browsing to us. To stay free it shows ads from " +
        "Google AdMob, which uses your phone's advertising ID; in the EU and UK you're asked first. " +
        "Your settings and speed test results stay on this phone."

    private val main = Handler(Looper.getMainLooper())
    private var initStarted = false

    /** True once the user may be shown ads (consent given, or not needed where they are). */
    var canRequestAds by mutableStateOf(false)
        private set

    /** The consent form must stay reachable (Settings → Privacy choices) where it applies. */
    var privacyOptionsRequired by mutableStateOf(false)
        private set

    private var interstitial: InterstitialAd? = null
    private var interstitialLoadedAt = 0L
    private var loadingInterstitial = false

    /** Called once the app's tabs are on screen, after the VPN notice. */
    fun start(activity: Activity) {
        val info = UserMessagingPlatform.getConsentInformation(activity)
        // Consent from an earlier session lets ads start without waiting for the network.
        update(activity, info)
        info.requestConsentInfoUpdate(activity, ConsentRequestParameters.Builder().build(), {
            UserMessagingPlatform.loadAndShowConsentFormIfRequired(activity) { update(activity, info) }
        }, { update(activity, info) })
    }

    private fun update(activity: Activity, info: ConsentInformation) {
        privacyOptionsRequired =
            info.privacyOptionsRequirementStatus == ConsentInformation.PrivacyOptionsRequirementStatus.REQUIRED
        if (!info.canRequestAds() || initStarted) return
        initStarted = true
        val app = activity.applicationContext
        // Google asks for initialisation off the main thread; ads load on it afterwards.
        thread(name = "ads-init") {
            MobileAds.initialize(app) {
                main.post {
                    canRequestAds = true
                    loadInterstitial(app)
                }
            }
        }
    }

    fun showPrivacyOptions(activity: Activity) {
        UserMessagingPlatform.showPrivacyOptionsForm(activity) {
            update(activity, UserMessagingPlatform.getConsentInformation(activity))
        }
    }

    private fun loadInterstitial(context: Context) {
        if (!canRequestAds || loadingInterstitial || interstitial != null) return
        loadingInterstitial = true
        InterstitialAd.load(context, BuildConfig.AD_INTERSTITIAL, AdRequest.Builder().build(), object : InterstitialAdLoadCallback() {
            override fun onAdLoaded(ad: InterstitialAd) {
                loadingInterstitial = false
                interstitial = ad
                interstitialLoadedAt = SystemClock.elapsedRealtime()
            }

            override fun onAdFailedToLoad(error: LoadAdError) {
                loadingInterstitial = false
            }
        })
    }

    /** The user turned the VPN off with the power button after a session of [session]. */
    fun afterUserDisconnect(activity: Activity, session: Duration) {
        val prefs = activity.getSharedPreferences("ads", Context.MODE_PRIVATE)
        val disconnects = prefs.getInt("disconnects", 0)
        prefs.edit().putInt("disconnects", disconnects + 1).apply()
        val now = System.currentTimeMillis()
        val ad = interstitial
        // A loaded ad expires after an hour.
        if (ad != null && SystemClock.elapsedRealtime() - interstitialLoadedAt > 55 * 60_000L) {
            interstitial = null
            loadInterstitial(activity.applicationContext)
            return
        }
        if (ad == null || !AdRules.mayShowAfterDisconnect(now, prefs.getLong("lastShown", 0L), disconnects, session)) {
            loadInterstitial(activity.applicationContext)
            return
        }
        interstitial = null
        prefs.edit().putLong("lastShown", now).apply()
        ad.fullScreenContentCallback = object : FullScreenContentCallback() {
            override fun onAdDismissedFullScreenContent() = loadInterstitial(activity.applicationContext)
            override fun onAdFailedToShowFullScreenContent(error: com.google.android.gms.ads.AdError) =
                loadInterstitial(activity.applicationContext)
        }
        ad.show(activity)
    }
}
