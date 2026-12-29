package com.dynamicbar.app

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** Turns the bar off and on from the quick settings. */
class BarTile : TileService() {

    override fun onStartListening() = show()

    override fun onClick() {
        if (!BarService.running) return openApp()
        val prefs = Prefs(this)
        prefs.set(Prefs.ENABLED, !prefs.on(Prefs.ENABLED))
        show()
    }

    private fun show() {
        val tile = qsTile ?: return
        val on = BarService.running && Prefs(this).on(Prefs.ENABLED)
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.subtitle = getString(if (on) R.string.done else R.string.quiet_off)
        tile.updateTile()
    }

    @SuppressLint("StartActivityAndCollapseDeprecated") // The replacement exists from Android 14 on.
    private fun openApp() {
        val app = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, app, PendingIntent.FLAG_IMMUTABLE))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(app)
        }
    }
}
