package com.dynamicbar.app

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Rect
import android.graphics.RectF
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View.MeasureSpec.EXACTLY
import android.view.View.MeasureSpec.makeMeasureSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowSystemClock
import java.time.Duration

/** What a finger can do with the bar, in every look. */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h780dp-xhdpi", application = Application::class)
class LooksTest(private val style: Style) : BarView.Host {
    private val context = RuntimeEnvironment.getApplication()
    private val center = LiveCenter { _, _ -> }
    private var opened: LiveItem? = null
    private var areas: List<Rect> = emptyList()
    private val canvas = Canvas(Bitmap.createBitmap(720, 1560, Bitmap.Config.ALPHA_8))
    private val bar = BarView.of(style, context, this).apply {
        measure(makeMeasureSpec(720, EXACTLY), makeMeasureSpec(1560, EXACTLY))
        layout(0, 0, 720, 1560)
        place(BarPlace(720, 1560, 84, 48, RectF(338f, 34f, 382f, 78f), bottom = false, haptics = false, spot = true))
    }

    init {
        center.onChange = { bar.show(center.visible()) }
        center.put(LiveItem("music", Kind.MUSIC, "Song", "Artist", media = Media(true, 0, 60_000, 0, 1f, NoControls)))
        center.put(LiveItem("watch", Kind.TIMER, "Stopwatch", glyph = R.drawable.g_stopwatch, clock = Clock(0, false, null)))
        // Until everything has come to rest: a drop takes its time.
        wait(150)
    }

    private object NoControls : MediaControls {
        override fun toggle() = Unit
        override fun next() = Unit
        override fun previous() = Unit
        override fun seek(positionMs: Long) = Unit
    }

    override fun open(item: LiveItem, from: RectF) { opened = item }
    override fun dismiss(item: LiveItem) = center.remove(item.id)
    override fun onSpot() = Unit
    override fun onPullDown() = Unit
    override fun swipe(from: LiveItem, to: LiveItem, forward: Boolean) = if (forward) center.next(from.id) else center.previous(to.id, from.id)
    override fun onAreas(areas: List<Rect>, settled: Boolean) { this.areas = areas }
    override fun onGlass(panes: List<BarView.Pane>) = false

    private fun wait(frames: Int) = repeat(frames) {
        ShadowSystemClock.advanceBy(Duration.ofMillis(16))
        bar.draw(canvas)
    }

    private fun touch(action: Int, x: Float, y: Float, start: Long) =
        MotionEvent.obtain(start, SystemClock.uptimeMillis(), action, x, y, 0).let { bar.dispatchTouchEvent(it); it.recycle() }

    private fun drag(x0: Float, y0: Float, x1: Float, y1: Float) {
        val start = SystemClock.uptimeMillis()
        touch(MotionEvent.ACTION_DOWN, x0, y0, start)
        for (i in 1..4) { wait(1); touch(MotionEvent.ACTION_MOVE, lerp(x0, x1, i / 4f), lerp(y0, y1, i / 4f), start) }
        touch(MotionEvent.ACTION_UP, x1, y1, start)
    }

    private fun tap(x: Float, y: Float) = SystemClock.uptimeMillis().let { touch(MotionEvent.ACTION_DOWN, x, y, it); wait(3); touch(MotionEvent.ACTION_UP, x, y, it) }
    private val front get() = center.visible().first().id

    @Test fun `opens and closes`() {
        tap(360f, 56f); wait(90)
        assertTrue(bar.expanded)
        assertEquals(if (style == Style.COLOR || style == Style.HARMONY) 2 else 1, areas.size)
        tap(360f, 1200f); wait(90)
        assertFalse(bar.expanded)
        assertEquals(2, center.visible().size)
    }

    @Test fun `swiping sideways changes the activity and back`() {
        val first = front
        drag(420f, 56f, 300f, 56f); wait(60)
        assertNotEquals(first, front)
        drag(300f, 56f, 420f, 56f); wait(60)
        assertEquals(first, front)
    }

    @Test fun `a single activity swiped away stays as a ring that a tap brings back`() {
        center.remove("watch"); wait(60)
        val whole = areas.single().width()
        drag(360f, 56f, 500f, 56f); wait(90)
        assertEquals(listOf("music"), center.visible().map { it.id })
        assertTrue(areas.single().width() < whole)
        tap(360f, 56f); wait(90)
        assertEquals(whole, areas.single().width())
        assertFalse(bar.expanded)
    }

    @Test fun `an activity that ends closes its card`() {
        tap(360f, 56f); wait(60)
        center.remove("watch"); wait(60)
        assertTrue(bar.expanded)
        center.remove("music"); wait(90)
        assertFalse(bar.expanded)
    }

    /** Every length and strength the picture depends on. */
    private fun pose(): List<Float> {
        val field = BarView::class.java.getDeclaredField("springs").apply { isAccessible = true }
        return (field.get(bar) as List<*>).map { (it as Spring).value }
    }

    /** Players and clocks report many times a second. None of that may disturb a movement. */
    @Test fun `news in the middle of a movement change nothing`() {
        fun film(news: Boolean): List<List<Float>> {
            fun play(frames: Int) = List(frames) {
                if (news) center.put(LiveItem("music", Kind.MUSIC, "Song", "Artist", media = Media(true, it * 16L, 60_000, 0, 1f, NoControls)))
                wait(1)
                pose()
            }
            tap(360f, 56f)
            val opening = play(70)
            tap(360f, 1200f)
            val closing = play(80)
            return opening + closing
        }
        val calm = film(news = false)
        val busy = film(news = true)
        calm.zip(busy).forEachIndexed { i, (a, b) ->
            a.zip(b).forEachIndexed { k, (x, y) -> assertEquals("frame $i, value $k", x, y, 1.5f) }
        }
    }

    /** Players take themselves away for an instant when the song changes. */
    @Test fun `something that comes back while the bar is leaving is shown`() {
        for (gap in listOf(1, 4, 8, 12, 16, 25)) {
            center.removeAll("")
            wait(gap)
            center.put(LiveItem("music", Kind.MUSIC, "Song", "Artist", media = Media(true, 0, 60_000, 0, 1f, NoControls)))
            wait(90)
            assertEquals(1, areas.size)
            val body = BarView::class.java.getDeclaredField("body").apply { isAccessible = true }.get(bar) as Spring
            assertEquals("after $gap frames", 1f, body.value)
        }
    }

    @Test fun `the drop and the cards of a deck`() {
        when (style) {
            Style.COLOR -> Unit
            Style.ONE -> {
                tap(360f, 56f); wait(60)
                val low = areas.single().height()
                drag(360f, 150f, 360f, 260f); wait(90)
                assertEquals("music", front)
                assertTrue(bar.expanded && areas.single().height() > low)
                // Too short a pull only moves the card, which then goes back.
                drag(360f, 150f, 360f, 190f); wait(60)
                assertEquals("music", front)
                assertTrue(bar.expanded)
            }
            Style.HARMONY -> {
                assertEquals(2, areas.size)
                val (drop, capsule) = areas.sortedByDescending { it.left }
                // The capsule reaches just past the camera, the drop hangs on its right.
                assertTrue(capsule.contains(360, 56) && drop.exactCenterX() > 410)
                tap(drop.exactCenterX(), drop.exactCenterY()); wait(90)
                assertEquals(2, areas.size)
                assertTrue(areas.all { it.top > 78 })
                drag(360f, 160f, 360f, 90f); wait(90)
                assertFalse(bar.expanded)
                assertEquals("watch", front)
            }
            Style.ORIGIN -> {
                assertEquals(2, areas.size)
                val drop = areas.minBy { it.left }
                tap(drop.exactCenterX(), drop.exactCenterY()); wait(90)
                assertTrue(bar.expanded)
                // The capsule still belongs to the other one, but the card is the music's.
                assertEquals("watch", front)
                tap(areas.single().exactCenterX(), areas.single().top + 40f)
                assertEquals("music", opened?.id)
            }
            Style.IOS -> {
                assertEquals(2, areas.size)
                val (drop, island) = areas.sortedByDescending { it.left }
                // The island keeps its right end by the camera and grows to the left; the drop is wider than high.
                assertTrue(island.contains(360, 56) && 360 - island.left > island.right - 360)
                assertTrue(drop.left > 360 && drop.width() > drop.height())
                tap(drop.exactCenterX(), drop.exactCenterY()); wait(90)
                assertTrue(bar.expanded)
                assertEquals("watch", front)
                // The card grows downwards from the very place of the island.
                assertEquals(island.top + 16f, areas.single().top.toFloat(), 2f)
                tap(areas.single().left + 40f, areas.single().top + 40f)
                assertEquals("music", opened?.id)
            }
        }
    }

    /** The iPhone's island does not go away, unless its owner wants it to. */
    @Test fun `the empty island stays only on iOS`() {
        fun left(still: Boolean): Int {
            bar.place(BarPlace(720, 1560, 84, 48, RectF(338f, 34f, 382f, 78f), bottom = false, haptics = false, still = still))
            center.put(LiveItem("music", Kind.MUSIC, "Song", "Artist", media = Media(true, 0, 60_000, 0, 1f, NoControls))); wait(60)
            center.removeAll(""); wait(120)
            return areas.size
        }
        assertEquals(if (style == Style.IOS) 1 else 0, left(still = true))
        assertEquals(0, left(still = false))
    }

    companion object {
        @JvmStatic @ParameterizedRobolectricTestRunner.Parameters(name = "{0}")
        fun looks() = Style.entries.map { arrayOf<Any>(it) }
    }
}
