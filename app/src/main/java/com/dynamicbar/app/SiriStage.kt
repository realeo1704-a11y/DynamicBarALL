package com.dynamicbar.app

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.FrameLayout

/** Siri on a piece of wallpaper, for the settings: it listens there while the voice is being learned. */
@SuppressLint("ViewConstructor")
class SiriStage(context: Context) : FrameLayout(context), SiriView.Host {

    private val dp = resources.displayMetrics.density
    val siri = SiriView(context, this)
    private var wall: Bitmap? = null
    private var ready: (() -> Unit)? = null

    init {
        setWillNotDraw(false)
        clipToOutline = true
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, 28 * dp)
        }
        addView(siri, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
    }

    /** Runs [then] as soon as there is a size. */
    fun whenReady(then: () -> Unit) { if (wall != null) then() else ready = then }

    override fun onSizeChanged(w: Int, h: Int, oldW: Int, oldH: Int) {
        super.onSizeChanged(w, h, oldW, oldH)
        if (w == 0 || h == 0) return
        wall = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { paper(Canvas(it), w.toFloat(), h.toFloat()) }
        val pt = (w / 360f).coerceIn(0.9f * dp, 1.2f * dp) * 360 / 393
        val top = 14 * dp
        siri.place(
            BarPlace(w, h * 3, 0, 0, RectF(w / 2f - 11 * dp, top, w / 2f + 11 * dp, top + 22 * dp), bottom = false, haptics = false, still = true),
            RectF(w / 2f - 63 * pt, top, w / 2f + 63 * pt, top + 36.67f * pt),
        )
        siri.look(wall)
        ready?.also { ready = null }?.let { post(it) }
    }

    private fun paper(c: Canvas, w: Float, h: Float) {
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.shader = LinearGradient(0f, 0f, w, h, intArrayOf(0xFFF6A15B.toInt(), 0xFFE0608A.toInt(), 0xFF4A3FA6.toInt()), null, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, h, p)
        // Something for the glass to bend.
        for ((x, y, color) in listOf(Triple(0.22f, 0.62f, 0x66FFE3B8), Triple(0.55f, 0.75f, 0x55FFFFFF), Triple(0.86f, 0.40f, 0x668FB7FF))) {
            p.shader = RadialGradient(x * w, y * h, 0.24f * w, intArrayOf(color, color, color and 0xFFFFFF), floatArrayOf(0f, 0.72f, 0.75f), Shader.TileMode.CLAMP)
            c.drawCircle(x * w, y * h, 0.2f * w, p)
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        wall?.let { canvas.drawBitmap(it, 0f, 0f, null) }
        // The island Siri comes out of.
        if (siri.phase == SiriView.Phase.GONE) {
            val pt = (width / 360f).coerceIn(0.9f * dp, 1.2f * dp) * 360 / 393
            pill.set(width / 2f - 63 * pt, 14 * dp, width / 2f + 63 * pt, 14 * dp + 36.67f * pt)
            canvas.drawRoundRect(pill, pill.height() / 2, pill.height() / 2, black)
        }
    }
    private val pill = RectF()
    private val black = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFF000000.toInt() }

    override fun onInterceptTouchEvent(event: MotionEvent) = true
    override fun onClose() = Unit
    override fun onAnswer(yes: Boolean) = Unit
    override fun onArea(area: Rect) = Unit
    override fun onGone() = invalidate()
}
