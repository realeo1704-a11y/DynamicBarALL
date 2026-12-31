package com.dynamicbar.app

import android.animation.ValueAnimator
import android.annotation.TargetApi
import android.app.LocaleManager
import android.content.ComponentName
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.provider.Settings
import android.transition.ChangeBounds
import android.transition.Fade
import android.transition.TransitionManager
import android.transition.TransitionSet
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/** Three pages above a floating toolbar: the bar itself, its look, and what it shows. */
class MainActivity : Page() {

    private lateinit var home: PreviewStage
    private lateinit var model: PreviewStage
    private lateinit var modelFrame: View
    private lateinit var intro: TextView
    private lateinit var gestures: TextView
    private lateinit var setup: Group
    private lateinit var barRow: LinearLayout
    private lateinit var notificationRow: LinearLayout
    private lateinit var blocked: View
    private lateinit var power: Knob
    private lateinit var look: LinearLayout
    private var paintStyles: () -> Unit = {}
    private val pages = ArrayList<View>()
    private val tabs = ArrayList<Tab>()
    private lateinit var toolbar: LinearLayout
    private var tab = 0
    private var built: Style? = null
    private val style get() = prefs.style ?: Style.COLOR

    /** Demonstrations go to the real bar, or to the one in the page while there is none. */
    private val stage get() = if (tab == 1) model else home
    private val demo by lazy { Demo(this) { if (BarService.running) LiveCenter.shared else stage.center } }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildHome()
        buildStyle()
        buildShow()
        buildToolbar()
        open(savedInstanceState?.getInt(TAB) ?: 0, animate = false)
        if (prefs.number(Prefs.SETUP) < SetupActivity.VERSION && savedInstanceState == null) startActivity(Intent(this, SetupActivity::class.java))
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putInt(TAB, tab)
    }

    override fun onResume() {
        super.onResume()
        val bar = BarService.running
        val notifications = NotificationSource.isEnabled(this)
        intro.setText(if (bar && notifications) R.string.intro_ready else if (bar) R.string.intro_on else R.string.intro_off)
        home.visibility = if (bar) View.GONE else View.VISIBLE
        modelFrame.visibility = if (bar) View.GONE else View.VISIBLE
        state(barRow, bar)
        state(notificationRow, notifications)
        blocked.visibility = if (bar && notifications) View.GONE else View.VISIBLE
        setup.settle()
        power.on = prefs.on(Prefs.ENABLED)
        restyle()
        if (Updates.due(prefs)) lookForUpdate(asked = false)
    }

    override fun onPreference() {
        home.update()
        model.update()
    }

    private val endSample = Runnable { demo.clear() }
    private var sampling = false

    /** While its place is being adjusted there has to be a bar to look at. */
    override fun onSliding(active: Boolean) {
        root.removeCallbacks(endSample)
        val center = if (BarService.running) LiveCenter.shared else stage.center
        if (active && center.visible().isEmpty()) { sampling = true; demo.music() }
        if (!active && sampling) { sampling = false; root.postDelayed(endSample, 2500) }
    }

    /** Every look has its own place and behaviour, so these rows belong to the one in use. */
    private fun restyle() {
        if (style != built) {
            built = style
            look.removeAllViews()
            buildLook(style)
            gestures.setText(style.gestures)
        }
        paintStyles()
        onPreference()
    }

    // region Home

    private fun buildHome() {
        val (scroll, page) = sheet(bottom = 124)
        add(scroll)
        intro = headline(page, R.string.app_name, "")

        // The main switch stands out from everything else.
        power = Knob(this, prefs.on(Prefs.ENABLED), inverse = true)
        val main = item(null, getString(R.string.enabled), "", power).apply {
            minimumHeight = px(72)
            setPadding(px(24), px(12), px(20), px(12))
            background = ripple(shape(R.color.accent, 36f))
            ((getChildAt(0) as LinearLayout).getChildAt(0) as TextView).apply { setTextColor(getColor(R.color.on_accent)); textSize = 18f }
        }
        switchable(main, power) { prefs.set(Prefs.ENABLED, it) }
        page.addView(main, row(top = 18))

        home = PreviewStage(this, prefs)
        page.addView(home, LinearLayout.LayoutParams(MATCH_PARENT, px(262)).apply { topMargin = px(14) })

        setup = group(page, R.string.setup_title)
        barRow = step(setup, R.drawable.u_access, R.string.setup_bar, R.string.setup_bar_text) { go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        notificationRow = step(setup, R.drawable.g_bell, R.string.setup_notifications, R.string.setup_notifications_text) {
            val me = ComponentName(this, NotificationSource::class.java).flattenToString()
            val direct = Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, me)
            if (!go(direct)) go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }
        link(setup, badge(R.drawable.u_help, 40f, 8), R.string.setup_blocked, R.string.setup_blocked_text) {
            go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
        }
        blocked = setup.getChildAt(2)

        page.addView(label(getString(R.string.try_title), 14f, R.color.accent, 600).apply { setPadding(px(10), 0, 0, 0) }, row(top = 26))
        page.addView(examples(), row(top = 10))
        val help = group(page)
        gestures = label("", 14f, R.color.ink2).apply { setLineSpacing(0f, 1.18f); setPadding(px(18), px(16), px(18), px(16)) }
        help.put(gestures)
        val about = group(page)
        if (Build.VERSION.SDK_INT >= 33) languages(about)
        toggle(about, badge(R.drawable.g_download, 170f, 9), R.string.update_auto, Prefs.UPDATES)
        val line = item(null, getString(R.string.update_version, Updates.name(this)), "", pill(getString(R.string.update_look)) { lookForUpdate(asked = true) })
        version = (line.getChildAt(0) as LinearLayout).getChildAt(0) as TextView
        about.put(line)
        author(about)
        about.settle()
    }

    private lateinit var version: TextView

    /** Whoever [asked] hears the answer in any case, others only when there is something new. */
    private fun lookForUpdate(asked: Boolean) {
        if (asked) version.text = getString(R.string.update_looking)
        kotlin.concurrent.thread {
            val found = runCatching { Updates.look(applicationContext) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                val news = found.getOrNull()
                version.text = if (asked && news == null) getString(if (found.isSuccess) R.string.update_none else R.string.update_unreachable) else getString(R.string.update_version, Updates.name(this))
                if (news != null) startActivity(UpdateActivity.intent(this, news))
            }
        }
    }

    /** A step of the activation: a button until it is done, then a check mark. */
    private fun step(group: Group, icon: Int, title: Int, text: Int, run: () -> Unit): LinearLayout {
        val end = FrameLayout(this)
        end.addView(pill(getString(R.string.todo), strong = true, run = run), FrameLayout.LayoutParams(WRAP_CONTENT, px(42), Gravity.CENTER))
        end.addView(badge(R.drawable.u_check, 140f, 9).apply { contentDescription = getString(R.string.done) }, FrameLayout.LayoutParams(px(36), px(36), Gravity.CENTER))
        return item(badge(icon, if (group.childCount == 0) 215f else 285f, if (group.childCount == 0) 9 else 4), getString(title), getString(text), end).also { line ->
            line.setOnClickListener { run() }
            group.put(line)
        }
    }

    private fun state(line: LinearLayout, done: Boolean) {
        val end = line.getChildAt(2) as FrameLayout
        end.getChildAt(0).visibility = if (done) View.GONE else View.VISIBLE
        end.getChildAt(1).visibility = if (done) View.VISIBLE else View.GONE
    }

    /** Nine examples, round at the corners of the whole. */
    private fun examples(): View {
        val all = listOf(
            Triple(R.string.try_music, R.drawable.g_note) { demo.music() },
            Triple(R.string.try_stopwatch, R.drawable.g_stopwatch) { demo.stopwatch() },
            Triple(R.string.try_navigation, R.drawable.g_nav) { demo.navigation() },
            Triple(R.string.try_call, R.drawable.g_call) { demo.call() },
            Triple(R.string.try_charge, R.drawable.g_bolt) { demo.charge() },
            Triple(R.string.try_download, R.drawable.g_download) { demo.download() },
            Triple(R.string.try_recorder, R.drawable.g_record) { demo.recorder() },
            Triple(R.string.try_ride, R.drawable.g_car) { demo.ride() },
            Triple(R.string.try_busy, R.drawable.g_timer) { demo.busy() },
        )
        val grid = column()
        all.chunked(3).forEachIndexed { y, three ->
            val line = LinearLayout(this)
            three.forEachIndexed { x, (name, icon, run) ->
                fun corner(here: Boolean) = (if (here) 24 else 6) * dp
                val a = corner(x == 0 && y == 0); val b = corner(x == 2 && y == 0)
                val tile = column().apply {
                    gravity = Gravity.CENTER
                    background = ripple(GradientDrawable().apply { setColor(getColor(R.color.card)); cornerRadii = floatArrayOf(a, a, b, b, 6 * dp, 6 * dp, 6 * dp, 6 * dp) })
                    addView(ImageView(context).apply { setImageDrawable(getDrawable(icon)!!.mutate().apply { setTint(getColor(R.color.accent)) }) }, LinearLayout.LayoutParams(px(26), px(26)))
                    addView(label(getString(name), 12.5f, R.color.ink, 500).apply { isSingleLine = true }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { topMargin = px(6) })
                    setOnClickListener { run() }
                }
                line.addView(tile, LinearLayout.LayoutParams(0, px(80), 1f).apply { if (x > 0) marginStart = px(3) })
            }
            grid.addView(line, row(top = if (y == 0) 0 else 3))
        }
        val clear = label(getString(R.string.try_clear), 14f, R.color.on_soft, 600).apply {
            gravity = Gravity.CENTER
            background = ripple(GradientDrawable().apply { setColor(getColor(R.color.soft)); cornerRadii = floatArrayOf(6f, 6f, 6f, 6f, 24f, 24f, 24f, 24f).map { it * dp }.toFloatArray() })
            setOnClickListener { demo.clear() }
        }
        grid.addView(clear, LinearLayout.LayoutParams(MATCH_PARENT, px(50)).apply { topMargin = px(3) })
        return grid
    }

    // endregion
    // region Style

    private fun buildStyle() {
        val whole = column()
        // Stays in sight while the page below it scrolls.
        model = PreviewStage(this, prefs)
        modelFrame = FrameLayout(this).apply { setPadding(px(16), px(8), px(16), px(8)); addView(model, FrameLayout.LayoutParams(MATCH_PARENT, px(118))) }
        whole.addView(modelFrame)
        val (scroll, page) = sheet(bottom = 124)
        whole.addView(scroll, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        add(whole)
        headline(page, R.string.style_title, getString(R.string.style_text))
        paintStyles = styles(page) { restyle() }
        link(group(page), badge(R.drawable.u_compare, 265f, 4), R.string.style_compare, R.string.style_compare_text) { startActivity(Intent(this, StyleActivity::class.java)) }
        look = column()
        page.addView(look, row(top = 0))
    }

    private fun buildLook(style: Style) {
        fun own(key: String) = prefs.own(key, style)
        val shape = group(look, R.string.look_title, style.title)
        choice(shape, badge(R.drawable.u_place, 215f, 9), R.string.position, own(Prefs.BOTTOM), R.string.position_top, R.string.position_bottom)
        when (style) {
            Style.COLOR, Style.HARMONY -> toggle(shape, badge(R.drawable.u_blur, 190f), R.string.glass, own(Prefs.GLASS), text = R.string.glass_text)
            Style.ONE -> {
                choices(shape, badge(R.drawable.u_card, 285f, 4), R.string.cards, listOf(R.string.cards_auto, R.string.cards_light, R.string.cards_dark), { prefs.number(own(Prefs.CARDS)) }) { prefs.set(own(Prefs.CARDS), it) }
                toggle(shape, badge(R.drawable.u_glow, 45f, 8), R.string.grey, own(Prefs.GREY), default = false)
            }
            Style.ORIGIN -> toggle(shape, badge(R.drawable.u_glow, 320f, 8), R.string.glow, own(Prefs.GLOW), text = R.string.glow_text)
            Style.IOS -> toggle(shape, badge(R.drawable.u_home, 230f, 8), R.string.still, own(Prefs.STILL), text = R.string.still_text)
        }
        link(group(look), badge(R.drawable.u_siri, 250f, 9), R.string.siri, R.string.siri_text) { startActivity(Intent(this, SiriPage::class.java)) }
        link(group(look), badge(R.drawable.u_camera, 25f, 4), R.string.eye_title, R.string.eye_text) { startActivity(Intent(this, CameraActivity::class.java)) }
        slider(shape, badge(R.drawable.u_width, 150f, 4), R.string.width, own(Prefs.WIDTH), 0, 80)
        slider(shape, badge(R.drawable.u_height, 25f, 9), R.string.shift_y, own(Prefs.SHIFT_Y), -20, 20)
        slider(shape, badge(R.drawable.u_side, 260f), R.string.shift_x, own(Prefs.SHIFT_X), -60, 60)

        val acts = group(look, R.string.behaviour_title, style.title)
        choice(acts, badge(R.drawable.u_tap, 335f, 8), R.string.tap, own(Prefs.TAP_OPENS_APP), R.string.tap_card, R.string.tap_app, default = prefs.tapsOpen(style))
        toggle(acts, badge(R.drawable.g_lock, 215f, 4), R.string.lock_island, own(Prefs.LOCK))
        toggle(acts, badge(R.drawable.g_call, 135f, 9), R.string.auto_open, own(Prefs.AUTO_OPEN), default = false)
        toggle(acts, badge(R.drawable.u_apps, 45f), R.string.panel, own(Prefs.PANEL), text = R.string.panel_text)
        toggle(acts, badge(R.drawable.u_hide, 285f, 9), R.string.hide_in_app, own(Prefs.HIDE_IN_APP), text = R.string.hide_in_app_text)
        toggle(acts, badge(R.drawable.u_full, 190f, 4), R.string.hide_fullscreen, own(Prefs.HIDE_FULLSCREEN), text = R.string.hide_fullscreen_text)
        toggle(acts, badge(R.drawable.g_vibrate, 15f, 8), R.string.haptics, own(Prefs.HAPTICS))
    }

    // endregion
    // region What to show

    private fun buildShow() {
        val (scroll, page) = sheet(bottom = 124)
        add(scroll)
        headline(page, R.string.sources_title, getString(R.string.sources_text))
        fun source(group: Group, icon: Int, hue: Float, lobes: Int, name: Int, key: String, text: Int = 0, default: Boolean = true) = toggle(group, badge(icon, hue, lobes), name, key, default, text)

        val going = group(page, R.string.sources_going)
        source(going, R.drawable.g_note, 325f, 9, R.string.src_music, Prefs.MUSIC)
        source(going, R.drawable.g_call, 135f, 0, R.string.src_calls, Prefs.CALLS)
        source(going, R.drawable.g_stopwatch, 215f, 4, R.string.src_timers, Prefs.TIMERS)
        source(going, R.drawable.g_nav, 200f, 8, R.string.src_navigation, Prefs.NAVIGATION)
        source(going, R.drawable.g_download, 170f, 9, R.string.src_progress, Prefs.PROGRESS)
        source(going, R.drawable.g_record, 0f, 0, R.string.src_recording, Prefs.RECORDING)

        val phone = group(page, R.string.sources_phone)
        source(phone, R.drawable.g_bolt, 140f, 8, R.string.src_charging, Prefs.CHARGING)
        source(phone, R.drawable.g_battery_low, 20f, 4, R.string.src_battery, Prefs.BATTERY)
        source(phone, R.drawable.g_headset, 220f, 0, R.string.src_headset, Prefs.HEADSET)
        source(phone, R.drawable.g_wifi, 195f, 9, R.string.src_wifi, Prefs.WIFI)
        source(phone, R.drawable.g_mute, 285f, 4, R.string.src_ringer, Prefs.RINGER)
        source(phone, R.drawable.g_moon, 255f, 8, R.string.src_quiet, Prefs.QUIET)
        source(phone, R.drawable.g_torch, 48f, 9, R.string.src_torch, Prefs.TORCH)

        val words = group(page, R.string.sources_messages)
        source(words, R.drawable.g_copy, 175f, 4, R.string.src_codes, Prefs.CODES)
        source(words, R.drawable.u_message, 235f, 0, R.string.src_messages, Prefs.MESSAGES, default = false)
        choices(words, badge(R.drawable.g_lock, 0f, 8), R.string.profiles, listOf(R.string.profiles_cover, R.string.profiles_uncover, R.string.mode_never),
            { prefs.number(Prefs.PROFILES) }) { prefs.set(Prefs.PROFILES, it) }

        val more = group(page, R.string.apps_heading)
        link(more, badge(R.drawable.u_apps, 215f, 9), R.string.apps_title, R.string.apps_text) { startActivity(Intent(this, AppsActivity::class.java)) }
        link(more, badge(R.drawable.g_heart, 340f, 4), R.string.favorites_title, R.string.favorites_text) { startActivity(Intent(this, FavoritesActivity::class.java)) }
    }

    // endregion
    // region Toolbar

    private class Tab(val button: LinearLayout, val icon: ImageView, val name: TextView)

    private fun add(page: View) {
        page.visibility = View.GONE
        pages += page
        root.addView(page, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
    }

    private fun buildToolbar() {
        // The page fades out below the toolbar.
        root.addView(View(this).apply {
            val color = getColor(R.color.page)
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP, intArrayOf(color, color.withAlpha(0.94f), color.withAlpha(0f)))
        }, FrameLayout.LayoutParams(MATCH_PARENT, px(124), Gravity.BOTTOM))
        toolbar = LinearLayout(this).apply {
            setPadding(px(8), px(8), px(8), px(8))
            background = shape(R.color.soft, 34f)
            elevation = 6 * dp
        }
        listOf(R.string.tab_bar to R.drawable.u_home, R.string.tab_style to R.drawable.u_style, R.string.tab_show to R.drawable.u_show).forEachIndexed { i, (name, icon) ->
            val image = ImageView(this).apply { setImageDrawable(getDrawable(icon)!!.mutate()) }
            val text = label(getString(name), 15f, R.color.on_accent, 600).apply { isSingleLine = true }
            val button = LinearLayout(this).apply {
                gravity = Gravity.CENTER
                setPadding(px(18), 0, px(18), 0)
                contentDescription = getString(name)
                addView(image, LinearLayout.LayoutParams(px(24), px(24)))
                addView(text, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = px(8) })
                setOnClickListener { open(i, animate = true) }
            }
            tabs += Tab(button, image, text)
            toolbar.addView(button, LinearLayout.LayoutParams(WRAP_CONTENT, px(52)).apply { if (i > 0) marginStart = px(4) })
        }
        root.addView(toolbar, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(14) })
    }

    private fun open(index: Int, animate: Boolean) {
        val moving = animate && index != tab && ValueAnimator.areAnimatorsEnabled()
        val forward = if (index >= tab) 1 else -1
        // A demonstration does not go on on a page out of sight.
        if (index != tab && !BarService.running) demo.clear()
        tab = index
        if (moving) TransitionManager.beginDelayedTransition(toolbar, TransitionSet().addTransition(ChangeBounds()).addTransition(Fade(Fade.IN)).setDuration(220))
        tabs.forEachIndexed { i, it ->
            val on = i == index
            it.button.isSelected = on
            it.button.background = ripple(shape(if (on) R.color.accent else android.R.color.transparent, 26f))
            it.icon.drawable.setTint(getColor(if (on) R.color.on_accent else R.color.on_soft))
            it.name.visibility = if (on) View.VISIBLE else View.GONE
        }
        pages.forEachIndexed { i, page ->
            page.animate().cancel()
            page.visibility = if (i == index) View.VISIBLE else View.GONE
            page.alpha = 1f
            page.translationX = 0f
            if (i == index && moving) {
                page.alpha = 0f
                page.translationX = forward * 28 * dp
                page.animate().alpha(1f).translationX(0f).setDuration(260).start()
            }
        }
    }

    // endregion

    private companion object {
        const val TAB = "tab"
    }
}
