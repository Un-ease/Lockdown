package org.lockdown.service

import android.content.*
import android.os.Build
import android.service.quicksettings.*
import androidx.compose.ui.unit.dp
import androidx.glance.*
import androidx.glance.appwidget.*
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.layout.*
import androidx.glance.text.*
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch
import org.lockdown.R
import org.lockdown.core.schedule.MIN
import org.lockdown.enforce.*

fun Frame.subtitle(c: Context): String {
    val next = windows.firstOrNull { it.start > now }
    return if (on) {
        c.getString(R.string.until_next, ((until!! - liveNow() + MIN - 1).coerceAtLeast(0) / MIN).toInt())
    } else if (next != null) {
        c.getString(R.string.tile_next, c.moment(next.start, now, zone))
    } else {
        c.getString(R.string.idle)
    }
}

abstract class BaseTile : TileService() {
    abstract val engine: EnforcementCoordinator
    abstract val focus: Boolean
    override fun onStartListening() {
        super.onStartListening()
        val f = engine.frame.value
        if (f == null) engine.sync()
        qsTile?.apply {
            state = if ((if (focus) f?.s?.sessions?.isNotEmpty() else f?.on) == true) {
                Tile.STATE_ACTIVE
            } else {
                Tile.STATE_INACTIVE
            }
            label = if (focus) getString(R.string.tile_focus) else status(f)
            if (Build.VERSION.SDK_INT >= 29) subtitle = f?.subtitle(this@BaseTile)
            contentDescription = status(f)
            updateTile()
        }
    }

    // The PendingIntent overload is unavailable before Android 14.
    @android.annotation.SuppressLint("StartActivityAndCollapseDeprecated")
    override fun onClick() {
        val f = engine.frame.value
        if (focus && f?.s?.onboard == true && f.s.sessions.isEmpty()) {
            unlockAndRun { engine.scope.launch { engine.focus(f.options.quick) } }
        } else {
            val page = if (focus && f?.s?.sessions?.isNotEmpty() == true) "Stop" else "Home"
            if (Build.VERSION.SDK_INT >= 34) {
                startActivityAndCollapse(openIntent(page))
            } else {
                startActivityAndCollapse(mainIntent(page))
            }
        }
    }
}

@AndroidEntryPoint
class FocusTile : BaseTile() {
    @Inject override lateinit var engine: EnforcementCoordinator
    override val focus = true
}

@AndroidEntryPoint
class StatusTile : BaseTile() {
    @Inject override lateinit var engine: EnforcementCoordinator
    override val focus = false
}

class FocusWidget : GlanceAppWidget() {
    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val prefs = context.getSharedPreferences("surface", Context.MODE_PRIVATE)
        val title = prefs.getString("status", null) ?: context.getString(R.string.starting)
        val line = prefs.getString("line", null).orEmpty()
        provideContent {
            GlanceTheme {
                Column(GlanceModifier.fillMaxSize().background(GlanceTheme.colors.widgetBackground).padding(12.dp)) {
                    Text(title, style = TextStyle(GlanceTheme.colors.onSurface, fontWeight = FontWeight.Bold))
                    Text(line, style = TextStyle(GlanceTheme.colors.onSurfaceVariant))
                    Spacer(GlanceModifier.height(8.dp))
                    Button(
                        context.getString(R.string.tile_focus),
                        actionSendBroadcast(Intent(context, Tick::class.java).setAction("quick"))
                    )
                }
            }
        }
    }
}

class WidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = FocusWidget()
}

suspend fun updateSurfaces(c: Context, f: Frame) {
    listOf(FocusTile::class.java, StatusTile::class.java).forEach {
        TileService.requestListeningState(c, ComponentName(c, it))
    }
    updateWidget(c, f)
}

fun widgetPinned(c: Context) = android.appwidget.AppWidgetManager.getInstance(c)
    .getAppWidgetIds(ComponentName(c, WidgetReceiver::class.java)).isNotEmpty()

suspend fun updateWidget(c: Context, f: Frame) {
    val prefs = c.getSharedPreferences("surface", Context.MODE_PRIVATE)
    val status = c.status(f)
    val next = f.windows.firstOrNull { it.start > (f.until ?: f.now) }
    val line = f.subtitle(c) + if (f.on && next != null) " · " + c.getString(R.string.tile_next, c.moment(next.start, f.now, f.zone)) else ""
    if (prefs.getString("status", null) != status || prefs.getString("line", null) != line) {
        prefs.edit().putString("status", status).putString("line", line).apply()
        if (widgetPinned(c)) FocusWidget().updateAll(c)
    }
}
