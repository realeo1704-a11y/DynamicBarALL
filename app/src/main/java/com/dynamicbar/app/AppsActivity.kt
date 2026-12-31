package com.dynamicbar.app

import android.content.ClipData
import android.content.ClipboardManager
import android.hardware.display.DisplayManager
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.widget.ImageView
import android.widget.Toast

/** Every app that sent a notification, what the bar makes of it, and the user's say in it. */
class AppsActivity : Page() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = subpage(R.string.apps_title, getString(R.string.apps_help))
        link(group(page), badge(R.drawable.g_copy, 45f, 8), R.string.diagnose, R.string.diagnose_text, ::copyDiagnosis)

        val reader = NotificationReader(this, prefs)
        val apps = (prefs.seen() + NotificationSource.seen.keys).map { it to reader.appName(it) }.sortedBy { it.second.lowercase() }
        if (apps.isEmpty()) {
            page.addView(label(getString(R.string.apps_empty), 15f, R.color.ink2).apply { setPadding(px(6), 0, px(6), 0) }, row(top = 28))
            return
        }
        val list = group(page)
        for ((pkg, name) in apps) {
            val block = column().apply { setPadding(0, 0, 0, px(14)) }
            val icon = ImageView(this).apply { setImageBitmap(reader.appIcon(pkg)); setPadding(px(3), px(3), px(3), px(3)) }
            block.addView(item(icon, name, describe(NotificationSource.seen[pkg])))
            val modes = segments(listOf(R.string.mode_auto, R.string.mode_always, R.string.mode_never), { prefs.mode(pkg) }) { prefs.setMode(pkg, it) }
            block.addView(modes, row(top = 0).apply { marginStart = px(14); marginEnd = px(14) })
            list.put(block)
        }
    }

    private fun copyDiagnosis() {
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val report = """
            Dynamic Bar ${packageManager.getPackageInfo(packageName, 0).versionName}
            ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.DISPLAY})
            screen ${resources.displayMetrics.widthPixels}x${resources.displayMetrics.heightPixels} @${resources.displayMetrics.densityDpi}, ${display.refreshRate.toInt()} Hz
            camera ${display.cutout?.boundingRects} is ${cameraOf(display.cutout, resources.displayMetrics.density)}
            bar ${BarService.running}, notifications ${NotificationSource.isEnabled(this)}, blur ${windowManager.isCrossWindowBlurEnabled}
        """.trimIndent() + "\n\n" + NotificationSource.report()
        getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(getString(R.string.diagnose), report))
        Toast.makeText(this, R.string.diagnose_done, Toast.LENGTH_LONG).show()
    }

    private fun describe(seen: NotificationSource.Seen?) = getString(
        when (seen?.kind) {
            null -> if (seen == null) R.string.seen_before else R.string.seen_plain
            Kind.MUSIC -> R.string.src_music
            Kind.CALL -> R.string.src_calls
            Kind.TIMER, Kind.ALARM -> R.string.src_timers
            Kind.NAVIGATION -> R.string.src_navigation
            Kind.PROGRESS -> R.string.src_progress
            Kind.SYSTEM -> R.string.src_recording
            else -> R.string.seen_message
        },
    )
}
