package com.dynamicbar.app

import android.accessibilityservice.AccessibilityService
import android.app.ActivityOptions
import android.app.KeyguardManager
import android.app.PendingIntent
import android.app.WallpaperColors
import android.app.WallpaperManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Region
import android.hardware.display.DisplayManager
import android.media.MediaRouter2
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Display
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import kotlin.math.min

/**
 * Owns the window the bar is drawn in. An accessibility service is the only kind of app that may
 * draw over the status bar and the lock screen; this one never reads what is on screen, it only
 * learns which app is in front.
 */
class BarService : AccessibilityService(), BarView.Host {

    private lateinit var prefs: Prefs
    private lateinit var windows: WindowManager
    private lateinit var view: BarView
    private var style = Style.COLOR
    /** One invisible pixel that hears when an app goes full screen; the bar's own window hears nothing while hidden. */
    private lateinit var sentinel: View
    private var system: SystemSource? = null
    private var frosts: List<Frost> = emptyList()
    private var panel: QuickPanel? = null
    private val center = LiveCenter.shared
    private var foreground: String? = null
    private var immersive = false

    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> refresh() }
    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }

    override fun onServiceConnected() {
        prefs = Prefs(this)
        windows = getSystemService(WindowManager::class.java)
        style = prefs.style ?: Style.COLOR
        view = BarView.of(style, this, this)
        // Below the bar, so before it. Without it the bar is only a little less transparent.
        frosts = runCatching { List(3) { Frost(this, windows) } }.getOrDefault(emptyList())
        windows.addView(view, params)
        sentinel = View(this).apply {
            setOnApplyWindowInsetsListener { _, insets ->
                val status = WindowInsets.Type.statusBars()
                val hidden = insets.getInsetsIgnoringVisibility(status).top > 0 && !insets.isVisible(status)
                if (hidden != immersive) {
                    immersive = hidden
                    post(::refresh)
                }
                insets
            }
        }
        windows.addView(sentinel, overlay(1, 1, WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE).apply { title = "DynamicBarSentinel" })
        prefs.store.registerOnSharedPreferenceChangeListener(prefsListener)
        registerReceiver(screenReceiver, IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_SCREEN_OFF)
            addAction(Intent.ACTION_USER_PRESENT)
        })
        center.onChange = ::update
        getSystemService(WallpaperManager::class.java).addOnColorsChangedListener(wallpaperListener, Handler(Looper.getMainLooper()))
        val system = SystemSource(this, prefs, center).also { it.start() }
        this.system = system
        panel = QuickPanel(this, center, system, prefs, close = { view.collapse() }).also { system.onSwitch = it::refresh }
        running = true
        refresh()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val pkg = event.packageName?.toString() ?: return
        val name = event.className?.toString() ?: return
        // Only activities count: keyboards, dialogs, the shade and this bar report themselves too.
        // Those of apps Android hides from this one are told by the size of their window.
        val isActivity = runCatching { packageManager.getActivityInfo(ComponentName(pkg, name), 0) }.isSuccess ||
            (event.isFullScreen && pkg != "com.android.systemui")
        if (isActivity && pkg != foreground) {
            foreground = pkg
            view.collapse()
            refresh()
        }
    }

    override fun onInterrupt() = Unit

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        if (running) refresh()
    }

    override fun onDestroy() {
        if (running) {
            running = false
            center.onChange = null
            system?.stop()
            unregisterReceiver(screenReceiver)
            getSystemService(WallpaperManager::class.java).removeOnColorsChangedListener(wallpaperListener)
            prefs.store.unregisterOnSharedPreferenceChangeListener(prefsListener)
            windows.removeViewImmediate(view)
            windows.removeViewImmediate(sentinel)
            frosts.forEach(Frost::close)
        }
        super.onDestroy()
    }

    // region Window

    private fun overlay(width: Int, height: Int, extraFlags: Int) = WindowManager.LayoutParams(
        width, height,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        extraFlags or
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
            WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        // Placed by hand in screen coordinates, whatever the system bars do.
        fitInsetsTypes = 0
    }

    private val params = overlay(
        0, 0,
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,
    ).apply { title = "DynamicBar" }

    /** Another look is another view in the same place. */
    private fun restyle(new: Style) {
        view.collapse()
        style = new
        frosts.forEach(Frost::hide)
        windows.removeViewImmediate(view)
        view = BarView.of(new, this, this)
        view.origin.set(params.x, params.y)
        touchable = null
        windows.addView(view, params)
    }

    private fun refresh() {
        (prefs.style ?: Style.COLOR).let { if (it != style) restyle(it) }
        val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        val place = measure(locked)
        val landscape = place.screenWidth > place.screenHeight
        val hidden = !screenOn || !prefs.on(Prefs.ENABLED) ||
            (locked && !prefs.on(prefs.own(Prefs.LOCK))) ||
            (!locked && prefs.on(prefs.own(Prefs.HIDE_FULLSCREEN)) && (landscape || immersive))
        val spot = place.spot && !hidden && !landscape && !immersive

        val reach = min(place.screenHeight, (600 * resources.displayMetrics.density).toInt())
        val top = if (place.bottom) place.screenHeight - reach else 0
        room.set(0, top, place.screenWidth, top + reach)
        if (TOUCH_REGIONS) moveWindow(room)

        view.place(place.copy(spot = spot))
        this.locked = locked
        this.hidden = hidden
        hideInApp = prefs.on(prefs.own(Prefs.HIDE_IN_APP))
        glass = prefs.on(prefs.own(Prefs.GLASS))
        update()
    }

    private var locked = false
    private var hidden = true
    private var hideInApp = true
    private var glass = true

    /** Only the activities changed. This happens many times a second during a download, so it asks the system nothing. */
    private fun update() = view.show(
        when {
            hidden -> emptyList()
            // What someone wrote stays private until the phone is unlocked.
            locked -> center.visible().filter { it.kind != Kind.MESSAGE }
            else -> center.visible(foreground.takeIf { hideInApp })
        },
    )

    private fun measure(locked: Boolean): BarPlace {
        val density = resources.displayMetrics.density
        val metrics = windows.maximumWindowMetrics
        val bounds = metrics.bounds
        val insets = metrics.windowInsets
        val display = getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY)
        val hole = display.cutout?.boundingRectTop?.takeIf { !it.isEmpty }
        val chosen = prefs.dress(
            BarPlace(
                screenWidth = bounds.width(),
                screenHeight = bounds.height(),
                statusBottom = insets.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars()).top,
                navigationTop = insets.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars()).bottom,
                camera = hole?.let(::RectF),
                bottom = false,
                locked = locked,
                onDark = isDarkBehind(),
            ),
            density,
        )
        // At the bottom the empty centre would cover the buttons of the app below.
        if (!locked) return chosen.copy(spot = !chosen.bottom && prefs.on(prefs.own(Prefs.PANEL)))
        // Adjustments made for the camera at the top mean nothing at the bottom of the lock screen.
        return if (chosen.bottom) chosen else chosen.copy(bottom = true, shiftX = 0f, shiftY = 0f)
    }

    private val home by lazy {
        packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.packageName
    }

    /** Whether the wallpaper is dark; asked for once and again only when it changes. */
    private var darkWallpaper: Boolean? = null
    private val wallpaperListener = WallpaperManager.OnColorsChangedListener { _, _ ->
        darkWallpaper = null
        refresh()
    }

    /** A guess without looking at the screen: the wallpaper on the home screen, the dark theme elsewhere. */
    private fun isDarkBehind(): Boolean {
        if (foreground != home) return resources.configuration.isNightModeActive
        return darkWallpaper ?: run {
            val colors = getSystemService(WallpaperManager::class.java).getWallpaperColors(WallpaperManager.FLAG_SYSTEM)
            (colors == null || colors.colorHints and WallpaperColors.HINT_SUPPORTS_DARK_TEXT == 0).also { darkWallpaper = it }
        }
    }

    /** The whole area the bar may draw in, and the part of it the window covers now. */
    private val room = Rect()
    private val window = Rect()
    private var touchable: List<Rect>? = null

    private fun moveWindow(to: Rect) {
        if (params.x == to.left && params.y == to.top && params.width == to.width() && params.height == to.height()) return
        params.x = to.left
        params.y = to.top
        params.width = to.width()
        params.height = to.height()
        view.origin.set(to.left, to.top)
        windows.updateViewLayout(view, params)
        view.invalidate()
    }

    /**
     * The window is larger than the capsule so that it can grow without being resized. Touches
     * beside the capsule go through to the app below: from Android 13 by declaring the touchable
     * region, before that by shrinking the window whenever nothing moves.
     */
    override fun onAreas(areas: List<Rect>, settled: Boolean) {
        center.cardOpen = view.expanded
        view.visibility = if (areas.isEmpty() && settled) View.INVISIBLE else View.VISIBLE
        if (Build.VERSION.SDK_INT >= 33) {
            val local = areas.map { Rect(it).apply { offset(-room.left, -room.top) } }
            if (local == touchable) return
            val root = view.rootSurfaceControl
            if (root == null) {
                // Not attached yet: until then the whole window would take touches.
                view.post { onAreas(areas, settled) }
                return
            }
            root.setTouchableRegion(Region().apply { local.forEach { op(it, Region.Op.UNION) } })
            touchable = local
        } else {
            window.set(if (settled) areas.firstOrNull() ?: Rect() else room)
            moveWindow(window)
        }
    }

    /** One blurring window for each card that may be open at the same time. */
    override fun onGlass(panes: List<BarView.Pane>): Boolean {
        val wanted = if (glass) panes else emptyList()
        frosts.drop(wanted.size).forEach(Frost::hide)
        return wanted.isNotEmpty() && frosts.size >= wanted.size && wanted.zip(frosts).all { (pane, frost) -> frost.follow(pane.area, pane.radius) }
    }

    // endregion
    // region Actions

    override fun open(item: LiveItem, from: RectF) {
        val intent = item.open ?: item.pkg?.let { packageManager.getLaunchIntentForPackage(it) }?.let {
            PendingIntent.getActivity(this, it.hashCode(), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        } ?: return
        if (getSystemService(KeyguardManager::class.java).isKeyguardLocked) {
            startActivity(UnlockActivity.intent(this, intent))
        } else {
            // The app grows out of the capsule.
            val grow = ActivityOptions.makeScaleUpAnimation(
                view, (from.left - view.origin.x).toInt(), (from.top - view.origin.y).toInt(), from.width().toInt(), from.height().toInt(),
            )
            launch(this, intent, grow)
        }
    }

    override fun dismiss(item: LiveItem) = center.remove(item.id)

    override fun onSpot() {
        val panel = panel ?: return
        panel.show()
        view.openCard()
    }

    override fun onPullDown() {
        performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
    }

    override fun swipe(from: LiveItem, to: LiveItem, forward: Boolean) =
        if (forward) center.next(from.id) else center.previous(to.id, from.id)

    // endregion

    companion object {
        var running = false
            private set

        private val TOUCH_REGIONS = Build.VERSION.SDK_INT >= 33

        /** The system's list of speakers and headphones, or the Bluetooth settings where there is none. */
        fun chooseOutput(context: Context) {
            if (Build.VERSION.SDK_INT >= 34 && MediaRouter2.getInstance(context).showSystemOutputSwitcher()) return
            context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }

        fun launch(context: Context, intent: PendingIntent, options: ActivityOptions = ActivityOptions.makeBasic()) {
            if (Build.VERSION.SDK_INT >= 34) {
                options.pendingIntentBackgroundActivityStartMode = ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
            }
            try {
                intent.send(context, 0, null, null, null, null, options.toBundle())
            } catch (_: PendingIntent.CanceledException) {
                // The app withdrew it, together with the activity it belonged to.
            }
        }
    }
}
