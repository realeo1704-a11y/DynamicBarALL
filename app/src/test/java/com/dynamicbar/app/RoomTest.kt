package com.dynamicbar.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.graphics.RectF
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** Picture, camera and text need room of their own, on every phone, in every look, for every activity, in every language. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "it-w412dp-h915dp-xhdpi", application = Application::class)
class RoomTest(private val style: Style, language: String) : BarView.Host {
    init { RuntimeEnvironment.setQualifiers("+$language") }

    private val context = RuntimeEnvironment.getApplication()
    private val center = LiveCenter { _, _ -> }
    private val demo = Demo(context) { center }

    override fun open(item: LiveItem, from: RectF) = Unit
    override fun dismiss(item: LiveItem) = Unit
    override fun onSpot() = Unit
    override fun onPullDown() = Unit
    override fun swipe(from: LiveItem, to: LiveItem, forward: Boolean) = Unit
    override fun onAreas(areas: List<Rect>, settled: Boolean) = Unit
    override fun onGlass(panes: List<BarView.Pane>) = false

    /** Holes as phones report them, in dp: centre and size, or none. */
    private val holes = mapOf(
        "22 dp" to RectF(195f, 14f, 217f, 36f),
        "small" to RectF(198f, 16f, 214f, 32f),
        "large" to RectF(191f, 8f, 221f, 38f),
        "with a wide margin" to RectF(181f, 0f, 231f, 50f),
        "with the strip above" to RectF(195f, 0f, 217f, 36f),
        "none" to null,
        *Eye.entries.filter { it.side == 0 && it != Eye.AUTO && it != Eye.NONE }.map { it.key to it.place(null, 412f, 50f, 1f) }.toTypedArray(),
    )

    /** The stretches of the capsule something is written on, left to right, in dp. */
    private fun written(bar: BarView): List<IntRange> {
        val bitmap = Bitmap.createBitmap(824, 200, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        repeat(110) {
            ShadowSystemClock.advanceBy(Duration.ofMillis(16))
            bitmap.eraseColor(Color.TRANSPARENT)
            bar.draw(canvas)
        }
        val marked = (0 until 824).filter { x ->
            (0 until 200).any { y -> bitmap.getPixel(x, y).let { Color.alpha(it) > 200 && maxOf(Color.red(it), Color.green(it), Color.blue(it)) > 90 } }
        }
        val runs = ArrayList<IntRange>()
        // Letters and bars of one text are closer than two dp.
        for (x in marked) if (runs.isNotEmpty() && x - runs.last().last <= 9) runs[runs.size - 1] = runs.last().first..x else runs += x..x
        return runs
    }

    @Test fun `nothing covers anything else`() {
        val activities = mapOf(
            "music" to { demo.music() }, "stopwatch" to { demo.stopwatch() }, "navigation" to { demo.navigation() }, "call" to { demo.call() },
            "charging" to { demo.charge() }, "download" to { demo.download() }, "recording" to { demo.recorder() }, "ride" to { demo.ride() },
        )
        val faults = ArrayList<String>()
        for ((phone, dp) in holes) for ((name, put) in activities) for (beside in listOf(false, true)) {
            center.onChange = null
            center.removeAll("")
            if (beside) center.put(LiveItem("other", Kind.TORCH, "Torcia", glyph = R.drawable.g_torch, accent = Color.YELLOW))
            put()
            val hole = dp?.let { RectF(it.left * 2, it.top * 2, it.right * 2, it.bottom * 2) }
            val bar = BarView.of(style, context, this)
            bar.measure(makeMeasureSpec(824, EXACTLY), makeMeasureSpec(1830, EXACTLY))
            bar.layout(0, 0, 824, 1830)
            bar.place(BarPlace(824, 1830, 100, 48, hole, bottom = false, haptics = false, onDark = false))
            bar.show(center.visible())
            val runs = written(bar)
            // Symbol, text, and the other activity where the look shows it.
            // On iOS two activities are two symbols, and nothing more.
            val expected = 2 + if (beside && (style == Style.ORIGIN || style == Style.HARMONY)) 1 else 0
            if (runs.size < expected) faults += "$phone, $name${if (beside) " beside another" else ""}: ${runs.map { "${it.first / 2}-${it.last / 2}" }}"
        }
        assertTrue(faults.joinToString("\n", prefix = "\n"), faults.isEmpty())
    }

    /** In HarmonyOS the text stands right beside the symbol, so it has to stay clear of it on the way as well. */
    @Test fun `text never runs into the symbol while things move`() {
        if (style != Style.HARMONY) return
        fun spring(bar: BarView, name: String) = (BarView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(bar) as Spring).value
        val bitmap = Bitmap.createBitmap(824, 120, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        for ((phone, dp) in holes) {
            center.onChange = null
            center.removeAll("")
            val hole = dp?.let { RectF(it.left * 2, it.top * 2, it.right * 2, it.bottom * 2) }
            val bar = BarView.of(style, context, this)
            bar.measure(makeMeasureSpec(824, EXACTLY), makeMeasureSpec(1830, EXACTLY))
            bar.layout(0, 0, 824, 1830)
            bar.place(BarPlace(824, 1830, 100, 48, hole, bottom = false, haptics = false, onDark = false))
            center.onChange = { bar.show(center.visible()) }
            fun watch(what: String) = repeat(75) { frame ->
                ShadowSystemClock.advanceBy(Duration.ofMillis(16))
                bitmap.eraseColor(Color.TRANSPARENT)
                bar.draw(canvas)
                // The strip between the edge of the disc and the text.
                val left = spring(bar, "centerX") - spring(bar, "width") / 2
                val from = (left + spring(bar, "height")).toInt()
                val y = spring(bar, "centerY").toInt()
                if (spring(bar, "body") > 0.9f) for (x in from + 1..from + 5) for (dy in -12..12) {
                    val pixel = bitmap.getPixel(x.coerceIn(0, 823), (y + dy).coerceIn(0, 119))
                    val light = maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel))
                    assertTrue("$phone, $what, frame $frame: $light at $x beside $from", Color.alpha(pixel) < 200 || light < 60)
                }
            }
            demo.music(); watch("music begins")
            demo.stopwatch(); watch("a stopwatch joins")
            center.next(center.visible().first().id); watch("swiped to the music")
            center.next(center.visible().first().id); watch("and back")
            demo.download(); watch("a download joins")
            center.remove("demo:timer"); watch("the stopwatch ends")
            center.remove("demo:download"); watch("the download ends")
        }
    }

    @Test fun `the hole is taken for what it is`() {
        fun near(expected: RectF, actual: RectF) = assertTrue("$actual instead of $expected", RectF(expected).apply { inset(-1f, -1f) }.contains(actual) && RectF(actual).apply { inset(-1f, -1f) }.contains(expected))
        val circle = RectF(376f, 28f, 420f, 72f)
        // A box with a margin and the exact outline in it; the same without an outline.
        near(circle, trueHole(RectF(348f, 0f, 448f, 100f), circle, 2f))
        near(RectF(374f, 26f, 422f, 74f), trueHole(RectF(348f, 0f, 448f, 100f), null, 2f))
        // A box that reaches up to the edge of the screen.
        near(circle, trueHole(RectF(376f, 0f, 420f, 72f), null, 2f))
        // An exact box stays, and an outline that belongs to more than this hole is of no use.
        near(circle, trueHole(circle, circle, 2f))
        near(circle, trueHole(circle, RectF(0f, 0f, 824f, 1830f), 2f))
        // Two cameras side by side.
        near(RectF(350f, 28f, 446f, 72f), trueHole(RectF(350f, 28f, 446f, 72f), null, 2f))
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0} {1}")
        fun looks() = Style.entries.flatMap { listOf(arrayOf<Any>(it, "it"), arrayOf<Any>(it, "en")) }
    }
}
