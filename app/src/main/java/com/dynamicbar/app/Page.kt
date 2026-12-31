package com.dynamicbar.app

import android.app.Activity
import android.os.LocaleList
import android.app.LocaleManager
import android.annotation.TargetApi
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
import android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A page of rounded groups with rows for preferences. */
abstract class Page : Activity() {

    protected val dp by lazy { resources.displayMetrics.density }
    protected lateinit var prefs: Prefs
    /** Fills the window inside the system bars. */
    protected lateinit var root: FrameLayout

    /** A row changed a preference. */
    protected open fun onPreference() = Unit

    /** A finger is on one of the sliders, or has just left it. */
    protected open fun onSliding(active: Boolean) = Unit

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = 0
        window.navigationBarColor = 0
        window.isNavigationBarContrastEnforced = false
        root = FrameLayout(this).apply {
            setBackgroundColor(getColor(R.color.page))
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED
            }
        }
        setContentView(root)
        if (resources.getBoolean(R.bool.light_bars)) {
            val light = APPEARANCE_LIGHT_STATUS_BARS or APPEARANCE_LIGHT_NAVIGATION_BARS
            window.insetsController?.setSystemBarsAppearance(light, light)
        }
    }

    // region Structure

    /** A scrolling column. */
    protected fun sheet(bottom: Int = 32): Pair<ScrollView, LinearLayout> {
        val page = column().apply { setPadding(px(16), px(8), px(16), px(bottom)) }
        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipToPadding = false
            addView(page)
        }
        return scroll to page
    }

    /** A page of its own below another one: a round button leads back. */
    protected fun subpage(title: Int, text: String): LinearLayout {
        val (scroll, page) = sheet()
        root.addView(scroll)
        val back = ImageView(this).apply {
            setImageDrawable(getDrawable(R.drawable.u_back)!!.mutate().apply { setTint(getColor(R.color.ink)) })
            contentDescription = getString(R.string.back)
            setPadding(px(11), px(11), px(11), px(11))
            background = ripple(shape(R.color.card, 24f))
            setOnClickListener { finish() }
        }
        page.addView(back, LinearLayout.LayoutParams(px(46), px(46)).apply { topMargin = px(6) })
        headline(page, title, text)
        return page
    }

    protected fun headline(page: LinearLayout, title: Int, text: String): TextView {
        page.addView(label(getString(title), 36f, R.color.ink, 700).apply { letterSpacing = -0.02f; setPadding(px(6), 0, 0, 0); isAccessibilityHeading = true }, row(top = 18))
        val below = label(text, 15f, R.color.ink2).apply { setPadding(px(6), 0, px(6), 0) }
        page.addView(below, row(top = 4))
        return below
    }

    protected fun group(page: LinearLayout, title: Int = 0, note: Int = 0): Group {
        if (title != 0) {
            val name = if (note == 0) getString(title) else "${getString(title)} · ${getString(note)}"
            page.addView(label(name, 14f, R.color.accent, 600).apply { setPadding(px(10), 0, 0, 0); isAccessibilityHeading = true }, row(top = 26))
        }
        return Group(this).also { page.addView(it, row(top = if (title != 0) 10 else 14)) }
    }

    // endregion
    // region Rows

    /** Symbol, title and explanation, with [end] on the right. */
    protected fun item(icon: View?, title: String, text: String = "", end: View? = null): LinearLayout = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = px(70)
        setPadding(px(14), px(12), px(16), px(12))
        if (icon != null) addView(icon, LinearLayout.LayoutParams(px(44), px(44)).apply { marginEnd = px(14) })
        addView(column().apply {
            addView(label(title, 16f, R.color.ink, 500))
            if (text.isNotEmpty()) addView(label(text, 13f, R.color.ink2), row(top = 2))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        if (end != null) addView(end, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply { marginStart = px(12) })
    }

    protected fun badge(icon: Int, hue: Float, lobes: Int = 0, strong: Boolean = false) = ImageView(this).apply { setImageDrawable(Badge(context, icon, hue, lobes, strong)) }

    protected fun toggle(group: Group, icon: View?, title: Int, key: String, default: Boolean = true, text: Int = 0): Knob {
        val knob = Knob(this, prefs.on(key, default))
        val line = item(icon, getString(title), if (text == 0) "" else getString(text), knob)
        switchable(line, knob) { prefs.set(key, it); onPreference() }
        group.put(line)
        return knob
    }

    /** Makes a whole row flip its [knob], and tells screen readers so. */
    protected fun switchable(line: View, knob: Knob, set: (Boolean) -> Unit) {
        line.setOnClickListener {
            knob.on = !knob.on
            line.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            set(knob.on)
        }
        line.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.className = "android.widget.Switch"
                info.isCheckable = true
                @Suppress("DEPRECATION") // Its successor needs Android 16.
                info.isChecked = knob.on
            }
        }
    }

    protected fun link(group: Group, icon: View?, title: Int, text: Int, run: () -> Unit) {
        val arrow = ImageView(this).apply { setImageDrawable(getDrawable(R.drawable.u_forward)!!.mutate().apply { setTint(getColor(R.color.ink2)) }); minimumWidth = px(22); minimumHeight = px(22) }
        group.put(item(icon, getString(title), getString(text), arrow).apply { setOnClickListener { run() } })
    }

    /** Who made this, and where to find them. */
    protected fun author(group: Group) = link(group, badge(R.drawable.u_video, 0f, 9), R.string.made_by, R.string.made_by_text) { go(Intent(Intent.ACTION_VIEW, android.net.Uri.parse("https://www.youtube.com/@L_3o-n0t"))) }

    /** Two options side by side, for a preference that is off for the first and on for the second. */
    protected fun choice(group: Group, icon: View, title: Int, key: String, off: Int, on: Int, default: Boolean = false) =
        choices(group, icon, title, listOf(off, on), { if (prefs.on(key, default)) 1 else 0 }) { prefs.set(key, it == 1) }

    protected fun choices(group: Group, icon: View, title: Int, names: List<Int>, chosen: () -> Int, choose: (Int) -> Unit) {
        val block = column().apply { setPadding(0, 0, 0, px(14)) }
        block.addView(item(icon, getString(title)).apply { minimumHeight = px(62); setPadding(px(14), px(12), px(16), px(8)) })
        block.addView(segments(names, chosen, choose), row(top = 0).apply { marginStart = px(14); marginEnd = px(14) })
        group.put(block)
    }

    protected fun segments(names: List<Int>, chosen: () -> Int, choose: (Int) -> Unit): LinearLayout {
        val line = LinearLayout(this)
        val buttons = names.mapIndexed { i, name -> Segment(this, getString(name), i == 0, i == names.size - 1) }
        fun paint() = buttons.forEachIndexed { i, button -> button.chosen = i == chosen() }
        buttons.forEachIndexed { i, button ->
            button.setOnClickListener { choose(i); paint(); onPreference() }
            line.addView(button, LinearLayout.LayoutParams(0, px(44), 1f).apply { if (i > 0) marginStart = px(3) })
        }
        paint()
        return line
    }

    protected fun slider(group: Group, icon: View, title: Int, key: String, low: Int, high: Int) {
        val shown = label("", 14f, R.color.on_soft, 600).apply {
            gravity = Gravity.CENTER
            minWidth = px(48)
            setPadding(px(10), px(5), px(10), px(5))
            background = shape(R.color.soft, 14f)
        }
        fun tell(value: Int) { shown.text = if (value > 0 && low < 0) "+$value" else value.toString() }
        tell(prefs.number(key))
        val rail = Rail(this, low, high, prefs.number(key), { prefs.set(key, it); tell(it); onPreference() }, ::onSliding)
        rail.contentDescription = getString(title)
        val block = column().apply { setPadding(0, 0, 0, px(10)) }
        block.addView(item(icon, getString(title), "", shown).apply { minimumHeight = px(60); setPadding(px(14), px(12), px(16), px(4)) })
        block.addView(rail, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { marginStart = px(16); marginEnd = px(16) })
        // A tap on the number puts it back.
        shown.contentDescription = getString(R.string.reset)
        shown.setOnClickListener { rail.value = 0; prefs.set(key, 0); tell(0); onPreference() }
        group.put(block)
    }

    // endregion
    // region Choices

    /** Android keeps the choice and starts the page again; before Android 13 the app speaks the language of the phone. */
    @TargetApi(33)
    protected fun languages(group: Group) {
        val manager = getSystemService(LocaleManager::class.java)
        val tags = listOf("", "en", "it")
        choices(group, badge(R.drawable.u_language, 215f, 9), R.string.language, listOf(R.string.language_auto, R.string.language_en, R.string.language_it),
            { tags.indexOf(manager.applicationLocales.takeIf { !it.isEmpty }?.get(0)?.language.orEmpty()).coerceAtLeast(0) }) {
            manager.applicationLocales = LocaleList.forLanguageTags(tags[it])
        }
    }

    /** All looks, each with its own capsule on it. What comes back shows which one is in use. */
    protected fun styles(page: LinearLayout, chosen: () -> Unit): () -> Unit {
        val paint = ArrayList<() -> Unit>()
        Style.entries.chunked(2).forEachIndexed { y, two ->
            val line = LinearLayout(this)
            two.forEachIndexed { x, style ->
                val show = PreviewStage(this, prefs, style, bare = true)
                val name = label(getString(style.title), 15f, R.color.ink, 600).apply { isSingleLine = true }
                val check = badge(R.drawable.u_check, 0f, 9, strong = true)
                val card = column().apply {
                    setPadding(px(6), px(6), px(6), px(6))
                    addView(Small(context, show, 0.74f, px(74)))
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        setPadding(px(8), px(8), px(4), px(6))
                        addView(name, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
                        addView(check, LinearLayout.LayoutParams(px(24), px(24)))
                    }, LinearLayout.LayoutParams(MATCH_PARENT, px(44)))
                    setOnClickListener { prefs.style = style; chosen() }
                }
                show.pose()
                paint += {
                    val on = style == (prefs.style ?: Style.COLOR)
                    // The chosen one is filled with the accent colour.
                    card.background = ripple(shape(if (on) R.color.soft else R.color.card, 28f))
                    card.isSelected = on
                    name.setTextColor(getColor(if (on) R.color.on_soft else R.color.ink))
                    check.visibility = if (on) View.VISIBLE else View.INVISIBLE
                }
                line.addView(card, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (x > 0) marginStart = px(8) })
            }
            page.addView(line, row(top = if (y == 0) 18 else 8))
        }
        return { paint.forEach { it() } }
    }

    /** Every kind of front camera, and two sliders for those that are still different. */
    protected fun cameras(page: LinearLayout) {
        val pictures = ArrayList<Pair<Eye, EyePicture>>()
        fun paint() = Eye.of(prefs).let { now -> pictures.forEach { (eye, picture) -> picture.chosen = eye == now; (picture.parent as View).isSelected = eye == now } }
        Eye.entries.chunked(4).forEachIndexed { y, four ->
            val line = LinearLayout(this)
            for (x in 0 until 4) {
                val eye = four.getOrNull(x)
                val cell: View = if (eye == null) View(this) else column().apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    contentDescription = getString(eye.title)
                    val picture = EyePicture(context, eye)
                    pictures += eye to picture
                    addView(picture, LinearLayout.LayoutParams(MATCH_PARENT, px(58)))
                    addView(label(getString(eye.title), 11.5f, R.color.ink2, 500).apply { gravity = Gravity.CENTER; maxLines = 2 }, LinearLayout.LayoutParams(MATCH_PARENT, px(34)).apply { topMargin = px(5) })
                    setOnClickListener { prefs.store.edit().putString(Prefs.EYE, eye.key).apply(); paint(); onPreference() }
                }
                line.addView(cell, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { if (x > 0) marginStart = px(8) })
            }
            page.addView(line, row(top = if (y == 0) 18 else 4))
        }
        paint()
        val box = group(page)
        slider(box, badge(R.drawable.u_width, 150f, 4), R.string.eye_wider, Prefs.EYE_WIDE, -20, 60)
        slider(box, badge(R.drawable.u_height, 25f, 9), R.string.eye_higher, Prefs.EYE_HIGH, -15, 25)
        box.settle()
    }

    // endregion
    // region Pieces

    /** A button in the accent colour, or in a softer one. */
    protected fun pill(text: String, strong: Boolean = false, run: () -> Unit) = label(text, 14f, if (strong) R.color.on_accent else R.color.on_soft, 600).apply {
        gravity = Gravity.CENTER
        isSingleLine = true
        setPadding(px(18), 0, px(18), 0)
        minHeight = px(42)
        background = ripple(shape(if (strong) R.color.accent else R.color.soft, 21f))
        setOnClickListener { run() }
    }

    protected fun label(value: String, size: Float, color: Int, weight: Int = 400) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(getColor(color))
        if (weight != 400) typeface = Typeface.create(Typeface.DEFAULT, weight, false)
    }

    protected fun column() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    protected fun row(top: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = px(top) }
    protected fun shape(color: Int, radius: Float) = GradientDrawable().apply { setColor(getColor(color)); cornerRadius = radius * dp }
    protected fun ripple(shape: GradientDrawable) = RippleDrawable(ColorStateList.valueOf(getColor(R.color.line)), shape, null)
    protected fun px(value: Int) = (value * dp).toInt()

    protected fun go(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    // endregion
}
