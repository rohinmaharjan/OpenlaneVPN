package com.quietroute.vpn.vpn

import android.app.Activity
import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Process
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.quietroute.vpn.MainActivity
import com.quietroute.vpn.R
import kotlinx.coroutines.flow.MutableStateFlow
import java.lang.ref.WeakReference

data class QuickStatus(val active: Boolean, val text: String)

/** [state] is what the app last reported, null if unknown. [vpnUp] says whether our VPN really exists. */
fun quickStatus(state: VpnState?, vpnUp: Boolean): QuickStatus = when (state) {
    is VpnState.Connecting -> QuickStatus(true, if (state.paused) "Paused" else "Connecting…")
    VpnState.Disconnecting -> QuickStatus(false, "Turning off…")
    is VpnState.Connected -> when {
        !vpnUp -> QuickStatus(false, "Not protected")
        else -> QuickStatus(true, state.server?.let { "Protected · ${it.country}" } ?: "DNS only · ${state.dns.name}")
    }
    is VpnState.Blocked -> if (vpnUp) QuickStatus(true, "Internet blocked") else QuickStatus(false, "Not protected")
    is VpnState.Failed, VpnState.Disconnected, null ->
        if (vpnUp) QuickStatus(true, "VPN on") else QuickStatus(false, "Not protected")
}

/** What the Quick Settings tile and the home screen widget show, and how they reach the app. */
object QuickControls {
    /** Set by the tile or widget; the open activity picks it up and toggles the connection. */
    val toggleRequested = MutableStateFlow(false)
    /** Present while the app is running, so the tile can turn the VPN off without opening it. */
    @Volatile var toggleNow: (() -> Unit)? = null
    @Volatile var isActive = false; private set
    @Volatile var status = "Not protected"; private set
    /** The tile while Control Centre shows it. Android only redraws it when told to. */
    @Volatile internal var listeningTile: WeakReference<QuietrouteTile>? = null
    /** The last state the app reported, or null if this process hasn't seen one. */
    @Volatile private var lastState: VpnState? = null

    fun publish(context: Context, state: VpnState) {
        lastState = state
        apply(quickStatus(state, vpnUp = state is VpnState.Connected || state is VpnState.Blocked))
        runCatching { TileService.requestListeningState(context, ComponentName(context, QuietrouteTile::class.java)) }
        // Already showing: requestListeningState does nothing then, so redraw it here. Android can
        // still list the VPN for a moment after a disconnect, so trust the app's report here.
        listeningTile?.get()?.redraw(checkAndroid = false)
        val widgets = AppWidgetManager.getInstance(context) ?: return
        val ids = widgets.getAppWidgetIds(ComponentName(context, QuietrouteWidget::class.java))
        if (ids.isNotEmpty()) widgets.updateAppWidget(ids, widgetViews(context))
    }

    /** Checks the last report against Android, because the app or the tunnel can die without saying so. */
    fun sync(context: Context) = apply(quickStatus(lastState, ownVpnIsUp(context)))

    private fun apply(quick: QuickStatus) {
        isActive = quick.active
        status = quick.text
    }

    @Suppress("DEPRECATION") // The replacement is a callback; this needs one answer now.
    fun ownVpnIsUp(context: Context): Boolean {
        val connectivity = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return connectivity.allNetworks.any { network ->
            val caps = connectivity.getNetworkCapabilities(network)
            caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) &&
                (Build.VERSION.SDK_INT < Build.VERSION_CODES.R || caps.ownerUid == Process.myUid())
        }
    }

    fun widgetViews(context: Context) = RemoteViews(context.packageName, R.layout.widget_quietroute).apply {
        setTextViewText(R.id.widget_status, status)
        setOnClickPendingIntent(R.id.widget_root, toggleIntent(context))
    }

    fun toggleIntent(context: Context): PendingIntent = PendingIntent.getActivity(
        context, 0,
        Intent(context, QuickToggleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )
}

/**
 * Not exported, so only our own tile and widget can start it. MainActivity has to stay exported
 * for the launcher, and another app must not be able to turn the VPN off through it.
 */
class QuickToggleActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        QuickControls.toggleRequested.value = true
        startActivity(openAppIntent(this))
        finish()
    }
}

/** Where the OpenVPN engine's notification leads. Brings back the open app instead of stacking a second copy. */
class OpenAppActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        startActivity(openAppIntent(this))
        finish()
    }
}

/** These screens sit above MainActivity when they start it, so single-top alone would open a second copy. */
private fun openAppIntent(context: Context) = Intent(context, MainActivity::class.java)
    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

class QuietrouteWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        QuickControls.sync(context)
        manager.updateAppWidget(ids, QuickControls.widgetViews(context))
    }
}

class QuietrouteTile : TileService() {
    override fun onStartListening() {
        QuickControls.listeningTile = WeakReference(this)
        redraw(checkAndroid = true)
    }

    override fun onStopListening() {
        if (QuickControls.listeningTile?.get() === this) QuickControls.listeningTile = null
    }

    override fun onDestroy() {
        onStopListening()
        super.onDestroy()
    }

    /** [checkAndroid]: the app may have died since its last report, so ask Android whether the VPN is up. */
    internal fun redraw(checkAndroid: Boolean) {
        val tile = qsTile ?: return
        if (checkAndroid) QuickControls.sync(this)
        tile.state = if (QuickControls.isActive) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "Quietroute"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) tile.subtitle = QuickControls.status
        tile.updateTile()
    }

    override fun onClick() {
        val toggle = QuickControls.toggleNow
        if (QuickControls.isActive && toggle != null) { toggle(); return }
        // Turning on can need Android's VPN permission dialog, so it goes through the app.
        if (isLocked) unlockAndRun(::openApp) else openApp()
    }

    private fun openApp() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startActivityAndCollapse(QuickControls.toggleIntent(this))
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(Intent(this, QuickToggleActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }
}
