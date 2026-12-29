package com.dynamicbar.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LiveTest {
    private val delayed = ArrayList<Runnable>()
    private val center = LiveCenter { _, r -> delayed += r }
    private fun item(id: String, kind: Kind, pkg: String? = null, ttl: Long = 0) = LiveItem(id, kind, id, pkg = pkg, ttlMs = ttl)
    private val order get() = center.visible().map { it.id }

    @Test fun `swiping left goes through every activity and comes back`() {
        center.put(item("music", Kind.MUSIC)); center.put(item("timer", Kind.TIMER)); center.put(item("file", Kind.PROGRESS))
        val seen = List(4) { order.first().also(center::next) }
        assertEquals(listOf("timer", "music", "file", "timer"), seen)
    }

    @Test fun `swiping right undoes swiping left`() {
        center.put(item("music", Kind.MUSIC)); center.put(item("timer", Kind.TIMER)); center.put(item("file", Kind.PROGRESS))
        val start = order
        center.next(order.first())
        center.previous(order.last(), order.first())
        assertEquals(start, order)
        center.previous(order.last(), order.first())
        assertEquals("file", order.first())
    }

    @Test fun `updates keep the place chosen by swiping`() {
        center.put(item("music", Kind.MUSIC)); center.put(item("timer", Kind.TIMER))
        center.next("timer")
        center.put(item("timer", Kind.TIMER))
        assertEquals(listOf("music", "timer"), order)
    }

    @Test fun `a passing status covers the rest and is gone once swiped or expired`() {
        center.put(item("music", Kind.MUSIC)); center.next("music")
        center.put(item("charge", Kind.STATUS, ttl = 10))
        assertEquals(listOf("charge", "music"), order)
        center.next("charge")
        assertEquals(listOf("music"), order)
        center.put(item("charge", Kind.STATUS, ttl = 10)); delayed.forEach(Runnable::run)
        assertEquals(listOf("music"), order)
    }

    @Test fun `a renewed item outlives the timer of the old one`() {
        center.put(item("ringer", Kind.STATUS, ttl = 10))
        val first = delayed.single()
        center.put(item("ringer", Kind.STATUS, ttl = 10))
        first.run()
        assertEquals(listOf("ringer"), order)
    }

    @Test fun `nothing expires while a card is open`() {
        center.put(item("message", Kind.MESSAGE, ttl = 10))
        center.cardOpen = true
        delayed.removeAt(0).run()
        assertEquals(listOf("message"), order)
        center.cardOpen = false
        delayed.removeAt(0).run()
        assertTrue(order.isEmpty())
    }

    @Test fun `an app on screen does not need its capsule`() {
        center.put(item("music", Kind.MUSIC, pkg = "player"))
        assertTrue(center.visible("player").isEmpty())
        assertEquals(1, center.visible("other").size)
    }

    @Test fun `downloads and timers stay while their app is on screen`() {
        center.put(item("file", Kind.PROGRESS, pkg = "browser")); center.put(item("timer", Kind.TIMER, pkg = "clock"))
        assertEquals(2, center.visible("browser").size)
        assertEquals(2, center.visible("clock").size)
    }

    @Test fun `springs overshoot when bouncy and always arrive`() {
        val bouncy = Spring(0f, 0.4f, 0.3f).apply { to(1f) }
        var peak = 0f
        repeat(240) { bouncy.step(1 / 60f); peak = maxOf(peak, bouncy.value) }
        assertTrue(peak > 1.02f)
        assertTrue(bouncy.atRest)
        assertEquals(1f, bouncy.value)
    }

    @Test fun `clock text`() {
        assertEquals("05:00", formatClock(300_000))
        assertEquals("1:01:01", formatClock(3_661_000))
    }
}
