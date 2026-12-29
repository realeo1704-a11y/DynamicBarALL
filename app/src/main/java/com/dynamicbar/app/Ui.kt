package com.dynamicbar.app

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.LinearLayout
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** The pieces the pages are made of: groups of rounded rows, coloured shapes, switches and sliders. */

private val EASE = PathInterpolator(0.2f, 0f, 0f, 1f)

private fun View.glide(from: Float, to: Float, ms: Long, set: (Float) -> Unit) = ValueAnimator.ofFloat(from, to).apply {
    duration = ms
    interpolator = EASE
    addUpdateListener { set(it.animatedValue as Float); invalidate() }
    start()
}

/** A symbol on a shape with soft lobes, in a light tone of [hue]; dark tones at night. */
class Badge(context: Context, icon: Int, hue: Float, private val lobes: Int, private val strong: Boolean = false) : Drawable() {
    private val night = !context.resources.getBoolean(R.bool.light_bars)
    private val glyph = context.getDrawable(icon)!!.mutate().apply {
        setTint(if (strong) context.getColor(R.color.on_accent) else if (night) Color.HSVToColor(floatArrayOf(hue, 0.22f, 1f)) else Color.HSVToColor(floatArrayOf(hue, 0.85f, 0.5f)))
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = if (strong) context.getColor(R.color.accent) else if (night) Color.HSVToColor(floatArrayOf(hue, 0.5f, 0.34f)) else Color.HSVToColor(floatArrayOf(hue, 0.2f, 1f))
    }
    private val path = Path()

    override fun draw(canvas: Canvas) {
        val x = bounds.exactCenterX()
        val y = bounds.exactCenterY()
        val r = min(bounds.width(), bounds.height()) / 2f
        val depth = if (lobes == 0) 0f else if (lobes <= 4) 0.1f else 0.045f
        path.rewind()
        for (i in 0..120) {
            val a = i / 120f * 2 * PI.toFloat() - PI.toFloat() / 2
            val at = r * (1 - depth + depth * cos(lobes * (a + PI.toFloat() / 2) + if (lobes <= 4) PI.toFloat() else 0f))
            if (i == 0) path.moveTo(x + at * cos(a), y + at * sin(a)) else path.lineTo(x + at * cos(a), y + at * sin(a))
        }
        path.close()
        canvas.drawPath(path, paint)
        val half = (r * 0.56f).toInt()
        glyph.setBounds(x.toInt() - half, y.toInt() - half, x.toInt() + half, y.toInt() + half)
        glyph.draw(canvas)
    }

    override fun setAlpha(alpha: Int) = Unit
    override fun setColorFilter(filter: ColorFilter?) = Unit
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/** Rows that belong together: round at the outside, nearly square where they meet. */
class Group(context: Context, private val ground: Int = R.color.card) : LinearLayout(context) {
    private val dp = resources.displayMetrics.density

    init { orientation = VERTICAL }

    fun put(view: View) {
        addView(view, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        settle()
    }

    /** Again after rows have come or gone. */
    fun settle() {
        val rows = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
        rows.forEachIndexed { i, row ->
            val top = if (i == 0) OUTER else INNER
            val bottom = if (i == rows.size - 1) OUTER else INNER
            fun sheet() = GradientDrawable().apply { cornerRadii = floatArrayOf(top, top, top, top, bottom, bottom, bottom, bottom).map { it * dp }.toFloatArray() }
            val mask = sheet().apply { setColor(Color.WHITE) }
            row.background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.line)), sheet().apply { setColor(context.getColor(ground)) }, mask)
            (row.layoutParams as LayoutParams).topMargin = if (i == 0) 0 else (3 * dp).toInt()
        }
        requestLayout()
    }

    private companion object {
        const val OUTER = 24f
        const val INNER = 6f
    }
}

/** A switch whose knob grows and gets a check mark when it is on. The row it stands in takes the taps. */
class Knob(context: Context, on: Boolean, private val inverse: Boolean = false) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val check = context.getDrawable(R.drawable.u_check)!!.mutate()
    private var at = if (on) 1f else 0f
    var on = on
        set(value) {
            if (field == value) return
            field = value
            if (isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) glide(at, if (value) 1f else 0f, 260) { at = it } else { at = if (value) 1f else 0f; invalidate() }
        }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension((52 * dp).toInt(), (32 * dp).toInt())

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val body = context.getColor(if (inverse) R.color.on_accent else R.color.accent)
        val thumb = context.getColor(if (inverse) R.color.accent else R.color.on_accent)
        val rest = context.getColor(R.color.track)
        paint.style = Paint.Style.FILL
        paint.color = blend(rest, body, at)
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, h / 2, h / 2, paint)
        if (at < 0.99f) {
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 2 * dp
            paint.color = context.getColor(R.color.ink2).withAlpha(0.7f * (1 - at))
            canvas.drawRoundRect(dp, dp, width - dp, h - dp, h / 2 - dp, h / 2 - dp, paint)
            paint.style = Paint.Style.FILL
        }
        val x = lerp(16 * dp, width - 16 * dp, at)
        paint.color = blend(context.getColor(R.color.ink2), thumb, at)
        canvas.drawCircle(x, h / 2, lerp(8f, 12f, at) * dp, paint)
        if (at > 0.4f) {
            val half = (8 * dp * at).toInt()
            check.setTint(body)
            check.setBounds(x.toInt() - half, (h / 2).toInt() - half, x.toInt() + half, (h / 2).toInt() + half)
            check.draw(canvas)
        }
    }
}

/** A thick track with a bar for a handle. Where values go both ways it fills from the middle. */
@SuppressLint("ViewConstructor")
class Rail(context: Context, private val low: Int, private val high: Int, value: Int, private val change: (Int) -> Unit, private val hold: (Boolean) -> Unit) : View(context) {
    private val dp = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()
    private var grip = 0f
    private var downX = 0f
    private var active = false
    var value = value
        set(new) {
            val next = new.coerceIn(low, high)
            if (next == field) return
            field = next
            stateDescription = next.toString()
            invalidate()
        }

    init {
        isFocusable = true
        stateDescription = value.toString()
    }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), (48 * dp).toInt())

    private fun place(value: Int) = lerp(6 * dp, width - 6 * dp, (value - low).toFloat() / (high - low))

    override fun onDraw(canvas: Canvas) {
        val y = height / 2f
        val x = place(value)
        val zero = place(max(low, min(0, high)))
        val gap = 6 * dp
        val rest = context.getColor(R.color.track)
        val full = context.getColor(R.color.accent)
        fun piece(from: Float, to: Float, startRound: Boolean, endRound: Boolean, color: Int) {
            if (to - from < 1) return
            val a = (if (startRound) 8 else 2) * dp
            val b = (if (endRound) 8 else 2) * dp
            path.rewind()
            path.addRoundRect(from, y - 8 * dp, to, y + 8 * dp, floatArrayOf(a, a, b, b, b, b, a, a), Path.Direction.CW)
            paint.color = color
            canvas.drawPath(path, paint)
        }
        val left = min(zero, x)
        val right = max(zero, x)
        val centred = low < 0
        if (centred) piece(0f, min(left, x - gap), true, false, rest)
        if (x > zero) piece(if (centred) zero + dp else 0f, x - gap, !centred, false, full) else piece(x + gap, zero - dp, false, false, full)
        piece(max(right, x + gap), width.toFloat(), false, true, rest)
        paint.color = full
        if (value != high) canvas.drawCircle(width - 8 * dp, y, 2 * dp, paint)
        if (centred && value != low) canvas.drawCircle(8 * dp, y, 2 * dp, paint)
        val half = lerp(2f, 1.2f, grip) * dp
        canvas.drawRoundRect(x - half, y - 20 * dp, x + half, y + 20 * dp, half, half, paint)
    }

    @SuppressLint("ClickableViewAccessibility") // There is nothing to click; screen readers use the scroll actions below.
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> { downX = event.x; active = false }
            MotionEvent.ACTION_MOVE -> {
                if (!active && abs(event.x - downX) > 6 * dp) {
                    active = true
                    parent.requestDisallowInterceptTouchEvent(true)
                    hold(true)
                    glide(grip, 1f, 160) { grip = it }
                }
                if (active) take(event.x)
            }
            MotionEvent.ACTION_UP -> { if (!active) { hold(true); take(event.x) }; end() }
            MotionEvent.ACTION_CANCEL -> if (active) end()
        }
        return true
    }

    private fun end() {
        active = false
        hold(false)
        glide(grip, 0f, 200) { grip = it }
    }

    private fun take(x: Float) {
        val share = ((x - 6 * dp) / (width - 12 * dp)).coerceIn(0f, 1f)
        var next = (low + share * (high - low)).roundToInt()
        // The middle holds on a little.
        if (low < 0 && abs(next) <= (high - low) / 40) next = 0
        if (next == value) return
        if (next == 0 || next == low || next == high) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        else if (Build.VERSION.SDK_INT >= 34) performHapticFeedback(HapticFeedbackConstants.SEGMENT_FREQUENT_TICK)
        value = next
        change(value)
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = "android.widget.SeekBar"
        info.rangeInfo = AccessibilityNodeInfo.RangeInfo(AccessibilityNodeInfo.RangeInfo.RANGE_TYPE_INT, low.toFloat(), high.toFloat(), value.toFloat())
        if (value < high) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (value > low) info.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, arguments: Bundle?): Boolean {
        val step = max(1, (high - low) / 20)
        when (action) {
            AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> value += step
            AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> value -= step
            else -> return super.performAccessibilityAction(action, arguments)
        }
        change(value)
        return true
    }
}

/** One of several connected buttons. The chosen one turns into a pill of the accent colour. */
@SuppressLint("ViewConstructor")
class Segment(context: Context, name: String, private val first: Boolean, private val last: Boolean) : Words(context) {
    private val dp = resources.displayMetrics.density
    private val shape = GradientDrawable()
    private var at = 0f
    var chosen = false
        set(value) {
            if (field == value) return
            field = value
            isSelected = value
            if (isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()) glide(at, if (value) 1f else 0f, 220) { at = it; dress() } else { at = if (value) 1f else 0f; dress() }
        }

    init {
        text = name
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, 600, false)
        gravity = android.view.Gravity.CENTER
        isSingleLine = true
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding((6 * dp).toInt(), 0, (6 * dp).toInt(), 0)
        background = RippleDrawable(ColorStateList.valueOf(context.getColor(R.color.line)), shape, null)
        dress()
    }

    private fun dress() {
        val full = 22 * dp
        val a = lerp(if (first) full else 8 * dp, full, at)
        val b = lerp(if (last) full else 8 * dp, full, at)
        shape.cornerRadii = floatArrayOf(a, a, b, b, b, b, a, a)
        shape.setColor(blend(context.getColor(R.color.track), context.getColor(R.color.accent), at))
        setTextColor(blend(context.getColor(R.color.ink2), context.getColor(R.color.on_accent), at))
    }
}

/** The text view of the framework: this app has no other. */
@SuppressLint("AppCompatCustomView")
open class Words(context: Context) : android.widget.TextView(context)

/** Shows [child] as if it had more room, only smaller. */
@SuppressLint("ViewConstructor")
class Small(context: Context, private val child: View, private val scale: Float, private val high: Int) : ViewGroup(context) {
    init { addView(child); child.pivotX = 0f; child.pivotY = 0f; child.scaleX = scale; child.scaleY = scale }

    override fun onMeasure(w: Int, h: Int) {
        val wide = MeasureSpec.getSize(w)
        child.measure(MeasureSpec.makeMeasureSpec((wide / scale).toInt(), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec((high / scale).toInt(), MeasureSpec.EXACTLY))
        setMeasuredDimension(wide, high)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) = child.layout(0, 0, child.measuredWidth, child.measuredHeight)

    override fun onInterceptTouchEvent(event: MotionEvent) = true
}
