package com.dynamicbar.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RenderEffect
import android.graphics.RenderNode
import android.graphics.Shader
import android.graphics.text.LineBreaker
import android.os.SystemClock
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** What lies on the card below Siri's words. With [yes] it asks before something is done. */
class SiriCard(val title: String, val sub: String = "", val icon: Bitmap? = null, val text: String = "", val yes: String? = null, val no: String? = null)

/**
 * Siri on the island: a drop of glass while it listens, six turning dots while it works, a card
 * with its words, and buttons where it needs a yes. Sizes in points and all springs were measured
 * in Apple's film, see [SiriGlass].
 */
class SiriView(context: Context, private val host: Host) : View(context) {

    interface Host {
        /** The glass was touched or pushed away. */
        fun onClose()
        /** One of the two buttons. */
        fun onAnswer(yes: Boolean)
        /** Where it takes touches: nowhere once it has gone. */
        fun onArea(area: Rect)
        /** It has slipped back into the island. */
        fun onGone()
    }

    enum class Phase { GONE, LISTEN, THINK, SAY }

    var phase = Phase.GONE
        private set

    private var pt = 1f
    private var place: BarPlace? = null
    private val island = RectF()
    private lateinit var glass: SiriGlass
    private val fonts = Fonts.get(context, Style.IOS)

    private val springs = ArrayList<Spring>()
    private fun spring(start: Float, response: Float, bounce: Float, epsilon: Float = 0.002f) = Spring(start, response, bounce, epsilon).also { springs += it }
    private val centre = spring(0f, 0.3f, 0.12f, 0.2f)
    private val top = spring(0f, 0.3f, 0f, 0.2f)
    private val width = spring(0f, 0.3f, 0.12f, 0.2f)
    private val height = spring(0f, 0.3f, 0.12f, 0.2f)
    /** 0 is a pill, 1 an egg; 0 is a pill, 1 a card. */
    private val egg = spring(0f, 0.3f, 0f)
    private val slab = spring(0f, 0.36f, 0f)
    private val clear = spring(0f, 0.3f, 0f)
    private val dots = spring(0f, 0.36f, 0.1f)
    private val words = spring(0f, 0.32f, 0f)
    private val note = spring(0f, 0.32f, 0f)
    private val loud = spring(0f, 0.16f, 0f)
    private val calm = spring(0f, 0.3f, 0f)
    private val seen = spring(0f, 0.25f, 0f)
    private val pushed = spring(0f, 0.2f, 0f)

    private class Step(var wait: Float, val run: () -> Unit)
    private val script = ArrayList<Step>()
    private fun play(vararg steps: Pair<Float, () -> Unit>) {
        script.clear()
        steps.mapTo(script) { Step(it.first, it.second) }
        invalidate()
    }

    private var said = ""
    private var card: SiriCard? = null
    private var doing = ""
    /** Words and card on their way out, until the new ones have come. */
    private var spoken: StaticLayout? = null
    private var inner: StaticLayout? = null
    /** Somebody is speaking to it, or it speaks itself. */
    private var hearing = false
    private var clock = 0f
    private var last = 0L

    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val image = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val path = Path()
    private val yesBox = RectF()
    private val noBox = RectF()

    /** Whether it is on the screen in any way. */
    val busy get() = phase != Phase.GONE || !height.atRest

    // region States

    /** [from] is the island as it is now, which Siri grows out of and goes back into. */
    fun place(p: BarPlace, from: RectF) {
        place = p
        island.set(from)
        val q = (p.screenWidth / 360f).coerceIn(0.9f * dp, 1.2f * dp) * 360 / 393
        if (q != pt || !::glass.isInitialized) { pt = q; glass = SiriGlass(pt) }
    }

    /** A picture of the screen, for the glass to look through. */
    fun look(bitmap: Bitmap?) {
        if (!::glass.isInitialized) return
        glass.behind = bitmap
        seen.to(if (bitmap != null) 1f else 0f)
        invalidate()
    }

    fun listen() {
        val p = place ?: return
        hearing = true
        // Asked for more while its card is open, it listens from there.
        if (phase == Phase.SAY) { calm.to(1f); return invalidate() }
        begin()
        phase = Phase.LISTEN
        script.clear()
        centre.to(island.centerX(), 0.3f, 0f)
        top.to(max(island.top - 9 * pt, 2 * pt), 0.3f, 0f)
        width.to(min(162.5f * pt, p.screenWidth * 0.8f), 0.3f, 0.12f)
        height.to(124.5f * pt, 0.3f, 0.12f)
        egg.to(1f, 0.3f, 0f)
        slab.to(0f, 0.3f, 0f)
        clear.to(1f, 0.34f, 0f)
        calm.to(1f, 0.4f, 0f)
        dots.to(0f, 0.2f, 0f)
        words.to(0f, 0.2f, 0f)
        note.to(0f, 0.2f, 0f)
        settle()
    }

    /** Working on it; [what] tells on what, in a few words, or is empty. */
    fun think(what: String = "") {
        val p = place ?: return
        begin()
        val before = phase
        phase = Phase.THINK
        hearing = false
        loud.to(0f, 0.2f, 0f)
        calm.to(0f, 0.12f, 0f)
        words.to(0f, 0.16f, 0f)
        val wide = what.isNotEmpty()
        centre.to(if (wide) p.screenWidth / 2f else island.centerX(), 0.36f, 0f)
        top.to(island.top, 0.36f, 0f)
        width.to(min(if (wide) 371 * pt else 248 * pt, p.screenWidth - 12 * pt), 0.36f, if (before == Phase.LISTEN) -0.08f else 0.1f)
        height.to(if (wide) 100 * pt else 64 * pt, 0.36f, if (before == Phase.LISTEN) -0.08f else 0.1f)
        egg.to(0f, 0.28f, 0f)
        slab.to(0f, 0.36f, 0f)
        clear.to(0f, 0.2f, 0f)
        if (what != doing) {
            if (note.value > 0.1f) {
                note.to(0f, 0.14f, 0f)
                play(0.12f to { doing = what; if (wide) note.to(1f, 0.3f, 0f) })
            } else {
                doing = what
                play(0.08f to { if (wide) note.to(1f, 0.32f, 0f) })
            }
        } else script.clear()
        if (before != Phase.THINK) { dots.snap(0f); play(0.2f to { dots.to(1f, 0.36f, 0.15f) }, 0.21f to { if (wide) note.to(1f, 0.32f, 0f) }) }
        settle()
    }

    /** Its words, with or without something below them. */
    fun say(what: String, below: SiriCard? = null) {
        if (place == null) return
        begin()
        val open = phase == Phase.SAY
        phase = Phase.SAY
        hearing = false
        loud.to(0f, 0.2f, 0f)
        calm.to(0f, 0.2f, 0f)
        dots.to(0f, 0.2f, 0f)
        note.to(0f, 0.16f, 0f)
        egg.to(0f, 0.3f, 0f)
        if (open) {
            words.to(0f, 0.14f, 0f)
            play(0.12f to { write(what, below); spread() }, 0.2f to { words.to(1f, 0.34f, 0f) })
        } else {
            words.snap(0f)
            write(what, below)
            // First it gets wider, a moment later taller.
            spread()
            play(0.14f to { words.to(1f, 0.4f, 0f) })
        }
        settle()
    }

    /** Words that are still being written. */
    fun hear(level: Float) {
        loud.to(level.coerceIn(0f, 1f), if (level > loud.value) 0.12f else 0.3f, 0f)
        invalidate()
    }

    /** It speaks its answer aloud, or has finished. */
    fun speaking(on: Boolean) {
        if (phase != Phase.SAY) return
        calm.to(if (on || hearing) 1f else 0f, 0.4f, 0f)
        if (!on) loud.to(0f, 0.3f, 0f)
        invalidate()
    }

    fun deaf() {
        hearing = false
        loud.to(0f, 0.3f, 0f)
        if (phase == Phase.SAY) calm.to(0f, 0.3f, 0f)
        invalidate()
    }

    fun leave() {
        if (phase == Phase.GONE) return
        phase = Phase.GONE
        hearing = false
        script.clear()
        loud.to(0f, 0.15f, 0f)
        calm.to(0f, 0.12f, 0f)
        words.to(0f, 0.16f, 0f)
        note.to(0f, 0.14f, 0f)
        dots.to(0f, 0.16f, 0f)
        egg.to(0f, 0.28f, 0f)
        slab.to(0f, 0.36f, 0f)
        clear.to(0f, 0.2f, 0f)
        centre.to(island.centerX(), 0.36f, 0f)
        top.to(island.top, 0.36f, 0f)
        width.to(island.width(), 0.36f, 0.06f)
        height.to(island.height(), 0.36f, 0f)
        settle()
    }

    private fun begin() {
        visibility = VISIBLE
        if (phase != Phase.GONE || !height.atRest && height.value > 0) return
        centre.snap(island.centerX()); top.snap(island.top); width.snap(island.width()); height.snap(island.height())
        for (s in listOf(egg, slab, clear, dots, words, note, loud, calm, seen, pushed)) s.snap(0f)
        if (glass.behind != null) seen.to(1f)
        said = ""; doing = ""; card = null; spoken = null; inner = null
        clock = 0f
        last = 0
    }

    private fun settle() {
        if (!android.animation.ValueAnimator.areAnimatorsEnabled()) {
            script.toList().also { script.clear() }.forEach { it.run() }
            springs.forEach(Spring::finish)
        }
        report()
        invalidate()
    }

    private val area = Rect()
    private fun report() {
        if (phase == Phase.GONE) area.setEmpty() else {
            val w = width.target; val x = centre.target
            area.set((x - w / 2).toInt(), top.target.toInt(), (x + w / 2).toInt(), (top.target + height.target).toInt())
        }
        host.onArea(Rect(area))
    }

    // endregion
    // region Words

    private fun full() = min(371 * pt, (place?.screenWidth ?: 0) - 12 * pt)

    private fun lay(value: String, width: Float, lines: Int): StaticLayout =
        StaticLayout.Builder.obtain(value, 0, value.length, TextPaint(text), max(1, width.toInt()))
            .setMaxLines(lines).setEllipsize(TextUtils.TruncateAt.END).setIncludePad(false)
            .setLineSpacing(0f, 1f).setBreakStrategy(LineBreaker.BREAK_STRATEGY_SIMPLE).build()

    private fun write(what: String, below: SiriCard?) {
        said = what
        card = below
        style(TITLE, fonts.regular)
        val room = (place?.screenHeight ?: 2000) * 0.5f
        spoken = if (what.isEmpty()) null else lay(what, full() - 70 * pt, max(3, (room / (LEAD * pt)).toInt() - if (below != null) 4 else 0))
        inner = below?.text?.takeIf { it.isNotEmpty() }?.let {
            style(17f, fonts.regular)
            lay(it, full() - (if (below.yes != null) 85 else 116) * pt, if (below.yes != null) 5 else 3)
        }
    }

    private fun style(size: Float, face: android.graphics.Typeface, color: Int = WHITE) {
        text.textSize = size * pt
        text.typeface = face
        text.color = color
    }

    private fun spokenHeight() = (spoken?.lineCount ?: 0) * LEAD * pt
    private fun cardTop() = if (spoken == null) 48 * pt else 36 * pt + spokenHeight() + 26 * pt
    private fun fieldHeight() = (inner?.lineCount ?: 0) * 21.7f * pt + 23 * pt
    private fun cardHeight(c: SiriCard) = when {
        c.yes != null -> (if (inner != null) 86 * pt + fieldHeight() + 8.5f * pt else 86 * pt) + 44 * pt + 15 * pt
        else -> max(86 * pt, 43 * pt + (inner?.lineCount ?: 0) * 21.7f * pt + (if (c.title.isNotEmpty() && inner != null) 21 * pt else 0f))
    }

    private fun spread() {
        val p = place ?: return
        val c = card
        val h = if (c != null) cardTop() + cardHeight(c) + 17 * pt else 36 * pt + spokenHeight() + 36 * pt
        centre.to(p.screenWidth / 2f, 0.36f, 0.1f)
        top.to(island.top, 0.36f, 0f)
        width.to(full(), 0.36f, 0.28f)
        height.to(max(h, 84 * pt), 0.44f, 0.32f)
        slab.to(1f, 0.36f, 0f)
        clear.to(1f, 0.5f, 0f)
        report()
        invalidate()
    }

    // endregion
    // region Drawing

    private fun moving() = script.isNotEmpty() || springs.any { !it.atRest }

    override fun onDraw(canvas: Canvas) {
        if (!::glass.isInitialized) return
        val now = SystemClock.uptimeMillis()
        val dt = if (last == 0L) 0f else ((now - last) / 1000f).coerceIn(0f, 0.064f)
        last = now
        for (step in script.toList()) { step.wait -= dt; if (step.wait <= 0f && script.remove(step)) step.run() }
        springs.forEach { it.step(dt) }
        clock += dt * (1f + 1.5f * loud.value)
        if (phase == Phase.GONE && !moving()) {
            if (visibility == VISIBLE) { visibility = INVISIBLE; glass.behind = null; host.onGone() }
            return
        }
        val g = glass
        val w = max(width.value, 1f)
        val h = max(height.value, 1f)
        g.box.set(centre.value - w / 2, top.value, centre.value + w / 2, top.value + h)
        val pill = min(w, h) / 2
        val e = egg.value.coerceIn(0f, 1f)
        val s = slab.value.coerceIn(0f, 1f)
        g.roundX = lerp(lerp(pill, w / 2, e), min(62 * pt, w / 2), s)
        g.roundY = lerp(pill, min(62 * pt, h / 2), s)
        g.full = lerp(lerp(2.1f, 2.3f, e), 2.7f, s)
        g.horizon = if (s > 0.5f || phase == Phase.SAY) 1f else 0.565f
        g.foot = if (s > 0.02f || phase == Phase.SAY) lerp(18f, 34f, s) else if (e < 0.5f && phase != Phase.LISTEN) 34f else 0f
        g.clear = if (phase == Phase.THINK) max(clear.value, 0.35f * dots.value.coerceIn(0f, 1f)) else clear.value
        g.swing = if (g.foot > 0) 42f else 24f
        g.loud = loud.value.coerceAtLeast(0f)
        g.calm = calm.value.coerceIn(0f, 1f) * (1 - (loud.value * 4).coerceIn(0f, 1f))
        g.time = clock
        g.seen = seen.value.coerceIn(0f, 1f)

        g.drawGlass(canvas, 1f)
        g.trace(path)
        canvas.save()
        canvas.clipPath(path)
        if (dots.value > 0.01f) ring(canvas)
        if (note.value > 0.01f && doing.isNotEmpty()) canvas.soft(g.box, (1 - note.value) * 7 * pt) { c ->
            style(17.5f, fonts.regular, 0xFFEBEBF5.toInt().withAlpha(0.62f * note.value))
            val room = w - 150 * pt
            val shown = TextUtils.ellipsize(doing, text, room, TextUtils.TruncateAt.END).toString()
            c.drawText(shown, g.box.centerX() - text.measureText(shown) / 2, g.box.centerY() + 5.5f * pt, text)
        }
        val t = words.value.coerceIn(0f, 1f)
        if (t > 0.01f) canvas.soft(g.box, (1 - t) * 9 * pt) { c -> letter(c, t) }
        canvas.restore()
        g.drawLight(canvas, 1f)
        if (moving() || phase == Phase.LISTEN || phase == Phase.THINK || calm.target > 0 || loud.target > 0) postInvalidateOnAnimation()
    }

    /** Six dots on a slow ring; whichever has its turn is larger, and the turn runs the other way. */
    private fun ring(canvas: Canvas) {
        val t = dots.value
        val box = glass.box
        val wide = ((box.width() - 248 * pt) / (123 * pt)).coerceIn(0f, 1f)
        val x = box.left + lerp(31f, 51f, wide) * pt
        val y = box.centerY()
        val far = 13.4f * pt * lerp(0.2f, 1f, t.coerceAtMost(1.1f))
        for (k in 0 until 6) {
            val a = 2 * PI.toFloat() * k / 6 + clock * 0.6f
            val r = (4.7f + 1.1f * cos(a + clock * 3.1f)) * pt * lerp(0.3f, 1f, t.coerceIn(0f, 1f))
            val cx = x + far * cos(a)
            val cy = y + far * sin(a)
            // Bright points a little out of focus, with a bluish glow.
            val halo = r * 2.3f
            paint.color = WHITE
            paint.shader = RadialGradient(cx, cy, halo, intArrayOf(WHITE.withAlpha(t), WHITE.withAlpha(t), 0xFFC9E2FF.toInt().withAlpha(0.42f * t), 0xFF9CC8FF.toInt().withAlpha(0.13f * t), 0x009CC8FF), floatArrayOf(0f, 0.30f, 0.48f, 0.68f, 1f), Shader.TileMode.CLAMP)
            canvas.drawCircle(cx, cy, halo, paint)
            paint.shader = null
        }
    }

    /** Everything written on the card, laid out for its full width. */
    private fun letter(c: Canvas, alpha: Float) {
        val left = (place?.screenWidth ?: 0) / 2f - full() / 2
        val y0 = glass.box.top
        spoken?.let { l ->
            style(TITLE, fonts.regular)
            lines(c, l, left + 35.5f * pt, y0 + 36 * pt + 18f * pt, LEAD * pt, WHITE.withAlpha(alpha))
        }
        val k = card ?: return
        val box = RectF(left + 15.5f * pt, y0 + cardTop(), left + full() - 15.5f * pt, y0 + cardTop() + cardHeight(k))
        fill(c, box, 38 * pt, 0xFF202022.toInt(), alpha)
        val ask = k.yes != null
        val picture = k.icon
        var x = box.left + 20 * pt
        if (picture != null) {
            val size = if (ask) 52 * pt else 47 * pt
            val at = RectF(box.left + 15.5f * pt, box.top + 17 * pt, box.left + 15.5f * pt + size, box.top + 17 * pt + size)
            if (!ask) at.offset(3 * pt, box.centerY() - at.centerY())
            image.alpha = (255 * alpha).toInt()
            c.save()
            path.rewind()
            path.addSmoothRect(at, at.width() * 0.25f)
            c.clipPath(path)
            c.drawBitmap(picture, null, at, image)
            c.restore()
            x = at.right + 14 * pt
        }
        val room = box.right - 18 * pt - x
        fun line(value: String, size: Float, face: android.graphics.Typeface, y: Float, color: Int) {
            style(size, face, color)
            c.drawText(TextUtils.ellipsize(value, text, room, TextUtils.TruncateAt.END).toString(), x, y, text)
        }
        val grey = 0xFFEBEBF5.toInt().withAlpha(0.6f * alpha)
        if (ask) {
            line(k.title, 17f, fonts.semi, box.top + (if (k.sub.isEmpty()) 49f else 38.5f) * pt, WHITE.withAlpha(alpha))
            if (k.sub.isNotEmpty()) line(k.sub, 15f, fonts.regular, box.top + 59 * pt, grey)
            var y = box.top + 86 * pt
            inner?.let { l ->
                val field = RectF(box.left + 15.5f * pt, y, box.right - 15.5f * pt, y + fieldHeight())
                fill(c, field, 14 * pt, 0xFF323135.toInt(), alpha)
                style(17f, fonts.regular)
                lines(c, l, field.left + 11.5f * pt, y + 27.5f * pt, 21.7f * pt, WHITE.withAlpha(alpha))
                y = field.bottom + 8.5f * pt
            }
            val half = (box.width() - 31 * pt - 8.7f * pt) / 2
            noBox.set(box.left + 15.5f * pt, y, box.left + 15.5f * pt + half, y + 44 * pt)
            yesBox.set(box.right - 15.5f * pt - half, y, box.right - 15.5f * pt, y + 44 * pt)
            button(c, noBox, k.no.orEmpty(), 0xFF3B3A3F.toInt(), alpha)
            button(c, yesBox, k.yes.orEmpty(), 0xFF1491FF.toInt(), alpha)
        } else {
            val l = inner
            val rows = (if (k.title.isNotEmpty()) 21 * pt else 0f) + (l?.lineCount ?: 0) * 21.7f * pt
            var y = box.centerY() - rows / 2
            if (k.title.isNotEmpty()) { line(k.title, 17f, fonts.semi, y + 16 * pt, WHITE.withAlpha(alpha)); y += 21 * pt }
            if (l != null) { style(16.5f, fonts.regular); lines(c, l, x, y + 16 * pt, 21.7f * pt, if (k.title.isEmpty()) WHITE.withAlpha(alpha) else grey) }
        }
    }

    private fun button(c: Canvas, box: RectF, name: String, color: Int, alpha: Float) {
        val on = if (pressed === box) pushed.value else 0f
        paint.shader = null
        paint.color = color.withAlpha(alpha * (1 - 0.3f * on))
        c.drawRoundRect(box, box.height() / 2, box.height() / 2, paint)
        style(17f, fonts.medium, WHITE.withAlpha(alpha))
        val shown = TextUtils.ellipsize(name, text, box.width() - 20 * pt, TextUtils.TruncateAt.END).toString()
        c.drawText(shown, box.centerX() - text.measureText(shown) / 2, box.centerY() + 6 * pt, text)
    }

    private fun fill(c: Canvas, box: RectF, radius: Float, color: Int, alpha: Float) {
        path.rewind()
        path.addSmoothRect(box, radius)
        paint.shader = null
        paint.color = color.withAlpha(alpha)
        c.drawPath(path, paint)
    }

    /** The lines of [l] at a pitch of our own: Apple's is tighter than that of the font. */
    private fun lines(c: Canvas, l: StaticLayout, x: Float, baseline: Float, pitch: Float, color: Int) {
        text.color = color
        val value = l.text
        for (i in 0 until l.lineCount) {
            val hidden = l.getEllipsisCount(i)
            val from = l.getLineStart(i)
            val row = if (hidden > 0) value.subSequence(from, from + l.getEllipsisStart(i)).toString().trimEnd() + "…" else value.subSequence(from, l.getLineEnd(i)).toString().trimEnd()
            c.drawText(row, x, baseline + i * pitch, text)
        }
    }

    private fun Canvas.soft(box: RectF, radius: Float, draw: (Canvas) -> Unit) {
        if (radius < 0.6f || !isHardwareAccelerated) return draw(this)
        val node = RenderNode("siri")
        node.setPosition(box.left.toInt(), box.top.toInt(), box.right.toInt() + 1, box.bottom.toInt() + 1)
        node.setRenderEffect(RenderEffect.createBlurEffect(radius, radius, Shader.TileMode.DECAL))
        val inside = node.beginRecording()
        inside.translate(-box.left.toInt().toFloat(), -box.top.toInt().toFloat())
        draw(inside)
        node.endRecording()
        drawRenderNode(node)
    }

    // endregion
    // region Touch

    private var pressed: RectF? = null
    private var downY = 0f
    private var over = false

    @android.annotation.SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        val x = event.x + origin.first
        val y = event.y + origin.second
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                over = false
                downY = y
                val asks = phase == Phase.SAY && card?.yes != null
                pressed = if (!asks) null else if (yesBox.contains(x, y)) yesBox else if (noBox.contains(x, y)) noBox else null
                if (pressed != null) { pushed.snap(1f); invalidate() }
            }
            MotionEvent.ACTION_MOVE -> if (!over && downY - y > 24 * dp) { over = true; host.onClose() }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                val box = pressed
                pushed.to(0f)
                pressed = null
                if (over || event.actionMasked == MotionEvent.ACTION_CANCEL) return true
                when {
                    box != null -> if (box.contains(x, y)) { performHapticFeedback(HapticFeedbackConstants.CONFIRM); host.onAnswer(box === yesBox) }
                    phase != Phase.SAY && abs(y - downY) < ViewConfiguration.get(context).scaledTouchSlop -> host.onClose()
                }
            }
            MotionEvent.ACTION_OUTSIDE -> if (phase == Phase.SAY || phase == Phase.LISTEN) host.onClose()
        }
        return true
    }

    /** Where the window starts on the screen. */
    var origin = 0f to 0f

    // endregion

    private val dp get() = resources.displayMetrics.density

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        /** Size and pitch of its words. */
        const val TITLE = 18.5f
        const val LEAD = 22.8f
    }
}
