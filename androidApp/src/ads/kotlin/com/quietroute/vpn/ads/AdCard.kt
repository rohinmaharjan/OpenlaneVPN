package com.quietroute.vpn.ads

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.SystemClock
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.google.android.gms.ads.AdListener
import com.google.android.gms.ads.AdLoader
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.LoadAdError
import com.google.android.gms.ads.nativead.NativeAd
import com.google.android.gms.ads.nativead.NativeAdOptions
import com.google.android.gms.ads.nativead.NativeAdView
import com.quietroute.vpn.BuildConfig

/** One native ad at a time, shared by every visit to the Connect screen and replaced after a while. */
private object NativeCache {
    private const val MAX_AGE_MS = 3 * 60_000L
    private var ad: NativeAd? = null
    private var loadedAt = 0L
    private var loading = false
    private val waiting = mutableListOf<(NativeAd) -> Unit>()

    /** The current ad right away (may be null), and a fresh one through [onAd] when it's time. */
    fun get(context: Context, onAd: (NativeAd) -> Unit): NativeAd? {
        val current = ad
        if (current == null || SystemClock.elapsedRealtime() - loadedAt > MAX_AGE_MS) {
            waiting += onAd
            load(context.applicationContext)
        }
        return current
    }

    fun forget(onAd: (NativeAd) -> Unit) { waiting -= onAd }

    private fun load(context: Context) {
        if (loading) return
        loading = true
        AdLoader.Builder(context, BuildConfig.AD_NATIVE)
            .forNativeAd { fresh ->
                loading = false
                ad?.destroy()
                ad = fresh
                loadedAt = SystemClock.elapsedRealtime()
                waiting.toList().forEach { it(fresh) }
                waiting.clear()
            }
            .withAdListener(object : AdListener() {
                override fun onAdFailedToLoad(error: LoadAdError) { loading = false }
            })
            // The AdChoices icon goes in the top corner, away from the call-to-action button.
            .withNativeAdOptions(NativeAdOptions.Builder().setAdChoicesPlacement(NativeAdOptions.ADCHOICES_TOP_RIGHT).build())
            .build()
            .loadAd(AdRequest.Builder().build())
    }
}

/**
 * A quiet ad card for the Connect screen: icon, headline, one line of text and a button, labelled
 * "Ad", in the app's own colours. It takes no room until an ad has loaded, and shows nothing
 * without consent.
 */
@Composable
fun AdCard(modifier: Modifier = Modifier) {
    if (!Ads.canRequestAds) return
    val context = LocalContext.current
    var ad by remember { mutableStateOf<NativeAd?>(null) }
    DisposableEffect(Unit) {
        val onAd: (NativeAd) -> Unit = { ad = it }
        NativeCache.get(context, onAd)?.let { ad = it }
        onDispose { NativeCache.forget(onAd) }
    }
    val shown = ad ?: return
    val colors = AdColors(
        text = MaterialTheme.colorScheme.onSurface.toArgb(),
        subtle = MaterialTheme.colorScheme.onSurfaceVariant.toArgb(),
        badge = MaterialTheme.colorScheme.secondaryContainer.toArgb(),
        onBadge = MaterialTheme.colorScheme.onSecondaryContainer.toArgb(),
        button = MaterialTheme.colorScheme.primary.toArgb(),
        onButton = MaterialTheme.colorScheme.onPrimary.toArgb(),
    )
    OutlinedCard(modifier.fillMaxWidth()) {
        AndroidView(
            factory = { AdCardView(it).root },
            update = { (it.tag as AdCardView).bind(shown, colors) },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

private data class AdColors(val text: Int, val subtle: Int, val badge: Int, val onBadge: Int, val button: Int, val onButton: Int)

/** The native ad's views. AdMob needs real Android views registered on a [NativeAdView]. */
private class AdCardView(context: Context) {
    val root = NativeAdView(context).also { it.tag = this }
    private val resources = context.resources
    private fun dp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics)
    private fun px(v: Float) = dp(v).toInt()

    private val icon = ImageView(context).apply { scaleType = ImageView.ScaleType.CENTER_CROP; clipToOutline = true }
    private val badge = TextView(context).apply {
        text = "Ad"
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(px(6f), px(1f), px(6f), px(1f))
    }
    private val headline = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val body = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }
    private val action = TextView(context).apply {
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        gravity = Gravity.CENTER
        minHeight = px(40f)
        setPadding(px(16f), 0, px(16f), 0)
        maxLines = 1
    }

    init {
        val title = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(badge)
            addView(headline, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(8f) })
        }
        val texts = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(title)
            addView(body, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = px(2f) })
        }
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // Room on the right for the AdChoices icon, so it never covers the button.
            setPadding(px(16f), px(14f), px(28f), px(14f))
            addView(icon, LinearLayout.LayoutParams(px(44f), px(44f)))
            addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginStart = px(12f); marginEnd = px(12f) })
            addView(action, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        root.addView(row, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        root.headlineView = headline
        root.bodyView = body
        root.callToActionView = action
        root.iconView = icon
    }

    fun bind(ad: NativeAd, c: AdColors) {
        headline.setTextColor(c.text)
        body.setTextColor(c.subtle)
        badge.setTextColor(c.onBadge)
        badge.background = GradientDrawable().apply { cornerRadius = dp(4f); setColor(c.badge) }
        action.setTextColor(c.onButton)
        action.background = GradientDrawable().apply { cornerRadius = dp(20f); setColor(c.button) }
        icon.background = GradientDrawable().apply { cornerRadius = dp(10f) }

        headline.text = ad.headline
        body.text = ad.body
        body.visibility = if (ad.body.isNullOrBlank()) View.GONE else View.VISIBLE
        action.text = ad.callToAction ?: "Open"
        action.visibility = if (ad.callToAction.isNullOrBlank()) View.GONE else View.VISIBLE
        val drawable = ad.icon?.drawable
        icon.setImageDrawable(drawable)
        icon.visibility = if (drawable == null) View.GONE else View.VISIBLE
        root.setNativeAd(ad)
    }
}
