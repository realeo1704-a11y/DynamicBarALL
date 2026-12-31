package com.dynamicbar.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/**
 * The top of a phone with a working bar in it, in the look of the user or in a [fixed] one that
 * only shows itself. Needs no permission.
 */
@SuppressLint("ViewConstructor")
class PreviewStage(context: Context, private val prefs: Prefs, private val fixed: Style? = null, private val bare: Boolean = false) : FrameLayout(context), BarView.Host {

    val center = LiveCenter()
    private val dp = resources.displayMetrics.density
    private var style = fixed ?: prefs.style ?: Style.COLOR
    private var bar = BarView.of(style, context, this)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var touchable: List<Rect> = emptyList()
    private var camera = RectF()
    private var eye = Eye.AUTO

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, 28 * dp)
        }
        addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        center.onChange = { bar.show(center.visible()) }
    }

    fun update() {
        if (width == 0) return
        val wanted = fixed ?: prefs.style ?: Style.COLOR
        if (wanted != style) {
            style = wanted
            removeView(bar)
            bar = BarView.of(style, context, this)
            touchable = emptyList()
            // Laid out here, since what follows does not wait for the next frame.
            addView(bar, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        camera.set(width / 2f - 11 * dp, 9 * dp, width / 2f + 11 * dp, 31 * dp)
        eye = if (bare) Eye.AUTO else Eye.of(prefs)
        val seen = if (bare) camera else eye.place(RectF(camera), width.toFloat(), 40 * dp, dp, prefs.number(Prefs.EYE_WIDE), prefs.number(Prefs.EYE_HIGH))
        camera.set(seen ?: RectF())
        val place = BarPlace(width, height, (40 * dp).toInt(), (18 * dp).toInt(), seen?.let(::RectF), bottom = false, haptics = false, onDark = false, still = style == Style.IOS)
        bar.place(if (fixed != null) place else prefs.dress(place, dp))
        bar.show(center.visible())
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) = update()

    override fun onDraw(canvas: Canvas) {
        paint.shader = LinearGradient(0f, 0f, width.toFloat(), height.toFloat(), WALLS.getValue(style), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, width.toFloat(), height.toFloat(), paint)
        paint.shader = null
        // In a small picture the capsule needs all the room there is.
        if (bare) return
        paint.color = 0xE6FFFFFF.toInt()
        paint.textSize = 14 * dp
        paint.isFakeBoldText = true
        canvas.drawText("10:24", 24 * dp, 25 * dp, paint)
        val right = width - 24 * dp
        canvas.drawRoundRect(right - 24 * dp, 14 * dp, right, 26 * dp, 4 * dp, 4 * dp, paint)
        canvas.drawRoundRect(width / 2f - 56 * dp, height - 9 * dp, width / 2f + 56 * dp, height - 5 * dp, 2 * dp, 2 * dp, paint)
    }

    /** The camera is a hole in the glass: nothing the bar draws can cover it. */
    override fun dispatchDraw(canvas: Canvas) {
        super.dispatchDraw(canvas)
        paint.color = 0xFF000000.toInt()
        if (!camera.isEmpty) eye.draw(canvas, camera, paint)
    }

    /** A look on show leaves touches to what it lies on. */
    override fun dispatchTouchEvent(event: MotionEvent) = fixed == null && super.dispatchTouchEvent(event)

    override fun onInterceptTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked != MotionEvent.ACTION_DOWN) return false
        val onBar = touchable.any { it.contains(event.x.toInt(), event.y.toInt()) }
        // The page scrolls vertically; a drag that starts on the bar belongs to the bar.
        if (onBar) parent.requestDisallowInterceptTouchEvent(true) else bar.collapse()
        return !onBar
    }

    // region Show

    private val demo by lazy { Demo(context) { center } }
    private var turn = 0
    private val acts = listOf<Pair<Long, () -> Unit>>(
        1400L to { swipe() },
        1700L to { swipe() },
        1700L to { bar.openCard() },
        2600L to { bar.flick() },
        2600L to { bar.collapse() },
    )
    private val next = object : Runnable {
        override fun run() {
            acts[turn].second()
            turn = (turn + 1) % acts.size
            postDelayed(this, acts[turn].first)
        }
    }

    private fun swipe() = center.visible().firstOrNull()?.let { center.next(it.id) } ?: Unit

    /** Music and a stopwatch, and everything one can do with them, over and over. */
    fun perform() {
        rest()
        demo.music()
        demo.stopwatch()
        turn = 0
        if (ValueAnimator.areAnimatorsEnabled()) postDelayed(next, acts[0].first)
    }

    /** Only the capsule, as it stands on the phone all day. */
    fun pose() {
        demo.music()
        demo.stopwatch()
    }

    fun rest() {
        removeCallbacks(next)
        bar.collapse()
    }

    // endregion

    override fun open(item: LiveItem, from: RectF) = Unit
    override fun dismiss(item: LiveItem) = center.remove(item.id)
    override fun onSpot() = Unit
    override fun onPullDown() = Unit
    override fun swipe(from: LiveItem, to: LiveItem, forward: Boolean) =
        if (forward) center.next(from.id) else center.previous(to.id, from.id)

    override fun onAreas(areas: List<Rect>, settled: Boolean) { touchable = areas }
    override fun onGlass(panes: List<BarView.Pane>) = false

    private companion object {
        val WALLS = mapOf(
            Style.COLOR to intArrayOf(0xFF4E8FD0.toInt(), 0xFF9CC4D6.toInt(), 0xFFE6C98A.toInt()),
            Style.ONE to intArrayOf(0xFF9CCBEA.toInt(), 0xFF3E8FD6.toInt(), 0xFF1D5FAE.toInt()),
            Style.ORIGIN to intArrayOf(0xFF22A9D8.toInt(), 0xFF2CC3D2.toInt(), 0xFF3FE0C8.toInt()),
            Style.HARMONY to intArrayOf(0xFFDCC8A4.toInt(), 0xFFB98A5C.toInt(), 0xFF3A2A1E.toInt()),
            Style.IOS to intArrayOf(0xFFF6A15B.toInt(), 0xFFE0608A.toInt(), 0xFF4A3FA6.toInt()),
        )
    }
}
