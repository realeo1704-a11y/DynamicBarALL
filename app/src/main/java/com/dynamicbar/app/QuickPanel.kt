package com.dynamicbar.app

import android.accessibilityservice.AccessibilityService
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.provider.AlarmClock
import android.text.format.DateFormat
import java.util.Date
import kotlin.math.abs

/** The card behind a tap on the empty centre: time, battery, a few switches, the volume and some apps. */
class QuickPanel(
    private val service: AccessibilityService,
    private val center: LiveCenter,
    private val system: SystemSource,
    private val prefs: Prefs,
    private val close: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private var choosingTimer = false

    fun show() {
        choosingTimer = false
        put()
    }

    fun refresh() {
        if (center[ID] != null) put()
    }

    private fun put() {
        val choosing = choosingTimer
        val item = item(service, system.batteryLevel, if (choosing) timers() else switches())
        center.put(if (choosing) item else item.copy(slider = Slider(system.volume, ::setVolume), apps = apps()))
    }

    private fun setVolume(value: Float) {
        if (abs(value - system.volume) < 0.02f) return
        system.volume = value
        refresh()
    }

    private val icons = HashMap<String, Bitmap?>()

    /** The chosen apps, then a way to choose more while there is room. */
    private fun apps(): List<LiveAction> {
        val packages = service.packageManager
        val chosen = prefs.favorites.mapNotNull { pkg ->
            val open = packages.getLaunchIntentForPackage(pkg) ?: return@mapNotNull null
            val icon = icons.getOrPut(pkg) { runCatching { packages.getApplicationIcon(pkg).toBitmap(126) }.getOrNull() }
            LiveAction(pkg, icon = icon) { close(); service.startActivity(open) }
        }
        val add = LiveAction(service.getString(R.string.favorites_title), R.drawable.g_add) {
            close()
            service.startActivity(Intent(service, FavoritesActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
        return if (chosen.size < Prefs.MAX_FAVORITES) chosen + add else chosen
    }

    private fun switches(): List<LiveAction> = listOf(
        LiveAction(service.getString(R.string.torch), R.drawable.g_torch, active = system.torchOn, run = system::toggleTorch),
        LiveAction(service.getString(R.string.panel_vibrate), R.drawable.g_vibrate, active = system.vibrating, run = system::toggleRinger),
        LiveAction(service.getString(R.string.try_timer), R.drawable.g_timer) { choosingTimer = true; put() },
        LiveAction(service.getString(R.string.panel_screenshot), R.drawable.g_screenshot) {
            close()
            // Not with the panel in the picture.
            main.postDelayed({ service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_TAKE_SCREENSHOT) }, 700)
        },
        LiveAction(service.getString(R.string.panel_lock), R.drawable.g_lock) {
            close()
            service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
        },
    )

    private fun timers(): List<LiveAction> = listOf(1, 3, 5, 10, 15).map { minutes ->
        LiveAction(service.getString(R.string.panel_minutes, minutes)) {
            close()
            startTimer(minutes)
        }
    }

    /** Hands the timer to the phone's clock, which rings even if this app is gone. */
    private fun startTimer(minutes: Int) {
        try {
            service.startActivity(
                Intent(AlarmClock.ACTION_SET_TIMER)
                    .putExtra(AlarmClock.EXTRA_LENGTH, minutes * 60)
                    .putExtra(AlarmClock.EXTRA_SKIP_UI, true)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        } catch (_: ActivityNotFoundException) {
            // No clock app takes timers here.
        }
    }

    companion object {
        const val ID = "panel"

        fun item(context: Context, battery: Int, actions: List<LiveAction>): LiveItem {
            val now = Date()
            val day = DateFormat.format(DateFormat.getBestDateTimePattern(context.resources.configuration.locales[0], "EEEEdMMMM"), now)
            return LiveItem(
                ID, Kind.PANEL, DateFormat.getTimeFormat(context).format(now), day.toString().replaceFirstChar(Char::uppercase),
                short = "$battery%", accent = (if (battery <= 20) 0xFFFF5247 else 0xFF3FD07F).toInt(), progress = battery / 100f, actions = actions,
            )
        }
    }
}
