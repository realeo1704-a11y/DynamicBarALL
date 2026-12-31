package com.dynamicbar.app

import android.annotation.SuppressLint
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher

/** From the first start to a working bar, one thing at a time. Shown once, to everybody. */
class SetupActivity : Page() {

    private var step = 0
    private lateinit var marks: LinearLayout
    private lateinit var body: FrameLayout
    private lateinit var next: TextView
    private lateinit var back: View
    private var stage: PreviewStage? = null
    private var refresh: () -> Unit = {}

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        step = savedInstanceState?.getInt(STEP) ?: 0
        if (prefs.style == null) prefs.style = Style.COLOR
        val whole = column()
        root.addView(whole, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(22), px(10), px(12), 0) }
        marks = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(marks, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        top.addView(label(getString(R.string.first_skip), 14f, R.color.ink2, 600).apply { setPadding(px(14), px(12), px(14), px(12)); setOnClickListener { finish() } })
        whole.addView(top)
        body = FrameLayout(this)
        whole.addView(body, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        val end = LinearLayout(this).apply { setPadding(px(16), px(8), px(16), px(14)) }
        back = pill(getString(R.string.back)) { go(step - 1) }
        next = pill("", strong = true) { go(step + 1) }
        end.addView(back, LinearLayout.LayoutParams(WRAP_CONTENT, px(54)).apply { marginEnd = px(8) })
        end.addView(next, LinearLayout.LayoutParams(0, px(54), 1f))
        whole.addView(end)
        go(step)
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putInt(STEP, step)
    }

    /** One step back; from Android 13 the gesture has to be asked for, and only while there is somewhere to go. */
    private val stepBack: Any? by lazy { if (Build.VERSION.SDK_INT >= 33) OnBackInvokedCallback { go(step - 1) } else null }
    private var asked = false

    private fun watchBack() {
        if (Build.VERSION.SDK_INT < 33 || asked == step > 0) return
        asked = step > 0
        if (asked) onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, stepBack as OnBackInvokedCallback)
        else onBackInvokedDispatcher.unregisterOnBackInvokedCallback(stepBack as OnBackInvokedCallback)
    }

    @SuppressLint("GestureBackNavigation") // For Android 12.
    @Deprecated("Deprecated in Java")
    override fun onBackPressed() = if (step > 0) go(step - 1) else @Suppress("DEPRECATION") super.onBackPressed()

    override fun onResume() { super.onResume(); refresh() }
    override fun onPreference() { stage?.update() }

    override fun finish() {
        prefs.set(Prefs.SETUP, VERSION)
        super.finish()
    }

    private fun go(to: Int) {
        if (to >= STEPS) return finish()
        step = to
        watchBack()
        stage?.rest()
        stage = null
        refresh = {}
        body.removeAllViews()
        val (scroll, page) = sheet(bottom = 24)
        body.addView(scroll)
        when (step) { 0 -> hello(page); 1 -> look(page); 2 -> camera(page); 3 -> permits(page); else -> ready(page) }
        scroll.alpha = 0f
        scroll.animate().alpha(1f).setDuration(220).start()
        back.visibility = if (step == 0) View.GONE else View.VISIBLE
        next.setText(if (step == STEPS - 1) R.string.first_start else R.string.first_next)
        marks.removeAllViews()
        for (i in 0 until STEPS) marks.addView(View(this).apply { background = shape(if (i <= step) R.color.accent else R.color.line, 4f) }, LinearLayout.LayoutParams(px(if (i == step) 26 else 8), px(8)).apply { marginEnd = px(6) })
        refresh()
    }

    private fun show(page: LinearLayout, high: Int) = PreviewStage(this, prefs).also { page.addView(it, LinearLayout.LayoutParams(MATCH_PARENT, px(high)).apply { topMargin = px(18) }); stage = it }

    private fun hello(page: LinearLayout) {
        headline(page, R.string.first_hello, "")
        show(page, 300).let { it.post(it::perform) }
        if (Build.VERSION.SDK_INT >= 33) languages(group(page))
    }

    private fun look(page: LinearLayout) {
        headline(page, R.string.style_title, "")
        styles(page) { refresh() }.let { refresh = it }
    }

    private fun camera(page: LinearLayout) {
        headline(page, R.string.eye_title, "")
        show(page, 120).let { it.post(it::pose) }
        cameras(page)
    }

    private fun permits(page: LinearLayout) {
        headline(page, R.string.first_permits, "")
        val box = group(page)
        refresh = {
            box.removeAllViews()
            fun need(icon: Int, hue: Float, title: Int, text: Int, done: Boolean, run: () -> Unit) = box.put(item(badge(icon, hue, 9), getString(title), getString(text),
                if (done) badge(R.drawable.u_check, 140f, 9, strong = true).apply { minimumWidth = px(30); minimumHeight = px(30) } else pill(getString(R.string.todo), strong = true, run = run)))
            val bar = BarService.running
            val notes = NotificationSource.isEnabled(this)
            need(R.drawable.u_access, 215f, R.string.setup_bar, R.string.setup_bar_text, bar) { go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            need(R.drawable.g_bell, 285f, R.string.setup_notifications, R.string.setup_notifications_text, notes) {
                val direct = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS).putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, ComponentName(this, NotificationSource::class.java).flattenToString())
                if (!go(direct)) go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            }
            if (!bar || !notes) link(box, badge(R.drawable.u_help, 40f, 8), R.string.setup_blocked, R.string.setup_blocked_text) { go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null))) }
            box.settle()
            next.setText(if (bar && notes) R.string.first_next else R.string.first_later)
        }
    }

    private fun ready(page: LinearLayout) {
        headline(page, R.string.first_ready, "")
        show(page, 300).let { it.post(it::perform) }
        val box = group(page)
        toggle(box, badge(R.drawable.g_download, 170f, 9), R.string.update_auto, Prefs.UPDATES)
        link(box, badge(R.drawable.u_siri, 250f, 9), R.string.siri, R.string.siri_text) { startActivity(Intent(this, SiriPage::class.java)) }
        author(box)
        box.settle()
    }

    companion object {
        private const val STEP = "step"
        private const val STEPS = 5
        /** Raised when there is something new that everybody should see once more. */
        const val VERSION = 1
    }
}

/** The kind of camera, for later. */
class CameraActivity : Page() {
    private lateinit var stage: PreviewStage

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = subpage(R.string.eye_title, "")
        stage = PreviewStage(this, prefs)
        page.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, px(120)).apply { topMargin = px(14) })
        stage.post(stage::pose)
        cameras(page)
    }

    override fun onPreference() = stage.update()
}
