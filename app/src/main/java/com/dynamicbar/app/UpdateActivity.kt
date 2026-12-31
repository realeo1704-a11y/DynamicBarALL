package com.dynamicbar.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.widget.LinearLayout
import android.widget.TextView
import java.io.File
import kotlin.concurrent.thread

/** Tells about a new version and installs it when asked to. */
class UpdateActivity : Page() {

    private lateinit var state: TextView
    private lateinit var button: TextView
    private var file: File? = null
    private var busy = false
    private var allowing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val news = Updates.News(
            intent.getStringExtra("version") ?: return finish(), intent.getStringExtra("apk") ?: return finish(),
            intent.getLongExtra("size", 0), intent.getStringExtra("sha256"), intent.getStringExtra("notes").orEmpty(),
        )
        val page = subpage(R.string.update_title, "Dynamic Bar ${news.version}")
        if (news.notes.isNotEmpty()) {
            val box = group(page)
            box.put(label(news.notes, 15f, R.color.ink).apply { setPadding(px(20), px(18), px(20), px(18)); setLineSpacing(0f, 1.15f) })
            box.settle()
        }
        state = label("", 14f, R.color.ink2).apply { gravity = Gravity.CENTER }
        page.addView(state, row(top = 20))
        button = pill(getString(R.string.update_now), strong = true) { go(news) }
        page.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, px(54)).apply { topMargin = px(12) })
        page.addView(pill(getString(R.string.update_later)) { finish() }, LinearLayout.LayoutParams(MATCH_PARENT, px(54)).apply { topMargin = px(8) })
    }

    override fun onResume() {
        super.onResume()
        // Back from the page where installing is allowed.
        if (allowing && packageManager.canRequestPackageInstalls()) { allowing = false; file?.let { Updates.install(applicationContext, it) } }
    }

    private fun go(news: Updates.News) {
        if (busy) return
        file?.let { return install(it) }
        busy = true
        state.text = getString(R.string.update_loading, 0)
        thread {
            var told = 0
            val got = runCatching { Updates.fetch(applicationContext, news) { share -> val p = (share * 100).toInt(); if (p != told) { told = p; runOnUiThread { state.text = getString(R.string.update_loading, p) } } } }
            runOnUiThread {
                busy = false
                if (isDestroyed) return@runOnUiThread
                got.onSuccess { file = it; state.text = ""; install(it) }.onFailure { state.text = getString((it as? Updates.Refused)?.text ?: R.string.update_failed) }
            }
        }
    }

    private fun install(file: File) {
        if (packageManager.canRequestPackageInstalls()) return Updates.install(applicationContext, file)
        allowing = true
        go(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.fromParts("package", packageName, null)))
    }

    companion object {
        fun intent(context: Context, news: Updates.News): Intent = Intent(context, UpdateActivity::class.java)
            .putExtra("version", news.version).putExtra("apk", news.apk).putExtra("size", news.size).putExtra("sha256", news.sha256).putExtra("notes", news.notes)
    }
}
