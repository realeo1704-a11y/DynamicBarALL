package com.dynamicbar.app

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast
import kotlin.concurrent.thread

/** Choice of the apps in the quick panel. */
class FavoritesActivity : Page() {

    private class App(val pkg: String, val name: String, val icon: android.graphics.Bitmap)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val list = group(subpage(R.string.favorites_title, getString(R.string.favorites_help, Prefs.MAX_FAVORITES)))

        val main = Handler(Looper.getMainLooper())
        // Names and icons of every app take a moment to load.
        thread {
            val apps = packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), 0)
                .distinctBy { it.activityInfo.packageName }
                .filter { it.activityInfo.packageName != packageName }
                .map { App(it.activityInfo.packageName, it.loadLabel(packageManager).toString(), it.loadIcon(packageManager).toBitmap(108)) }
                .sortedBy { it.name.lowercase() }
            main.post { if (!isDestroyed) apps.forEach { list.addView(line(it)) }; list.settle() }
        }
    }

    private fun line(app: App): View {
        val icon = ImageView(this).apply { setImageBitmap(app.icon); setPadding(px(3), px(3), px(3), px(3)) }
        val knob = Knob(this, app.pkg in prefs.favorites)
        val line = item(icon, app.name, "", knob)
        switchable(line, knob) { on ->
            val chosen = prefs.favorites
            if (on && chosen.size >= Prefs.MAX_FAVORITES) {
                knob.on = false
                Toast.makeText(this, getString(R.string.favorites_full, Prefs.MAX_FAVORITES), Toast.LENGTH_SHORT).show()
            } else prefs.favorites = if (on) chosen + app.pkg else chosen - app.pkg
        }
        line.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
        return line
    }
}
