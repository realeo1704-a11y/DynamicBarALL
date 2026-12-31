package com.dynamicbar.app

import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.media.AudioManager
import android.os.BatteryManager
import android.os.Looper
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ServiceController
import org.robolectric.annotation.Config

/** The service from start to end, on the oldest Android it supports and on the recent ones. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34, 36], application = Application::class)
class ServiceTest {
    private val center = LiveCenter.shared
    private lateinit var controller: ServiceController<BarService>
    private val service get() = controller.get()
    private val ids get() = center.visible().map { it.id }

    @Before fun start() {
        center.removeAll("")
        controller = Robolectric.buildService(BarService::class.java).create()
        BarService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(service)
        idle()
    }

    @After fun stop() {
        controller.destroy()
        assertFalse(BarService.running)
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun send(intent: Intent) { RuntimeEnvironment.getApplication().sendBroadcast(intent); idle() }

    @Test fun `runs and hears the phone`() {
        assertTrue(BarService.running)
        send(Intent(Intent.ACTION_POWER_CONNECTED))
        assertEquals(listOf("sys:charge"), ids)
        send(Intent(Intent.ACTION_BATTERY_LOW))
        assertTrue("sys:battery" in ids)
        send(Intent(Intent.ACTION_POWER_DISCONNECTED))
        assertFalse("sys:charge" in ids)
        send(Intent(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        assertTrue("sys:quiet" in ids)
    }

    @Test fun `full battery is told when it fills up, not when found full`() {
        fun level(status: Int) = send(Intent(Intent.ACTION_BATTERY_CHANGED).putExtra(BatteryManager.EXTRA_STATUS, status))
        level(BatteryManager.BATTERY_STATUS_FULL)
        assertFalse("sys:battery" in ids)
        level(BatteryManager.BATTERY_STATUS_CHARGING)
        level(BatteryManager.BATTERY_STATUS_FULL)
        assertTrue("sys:battery" in ids)
    }

    @Test fun `the empty centre opens the panel and every switch works`() {
        service.onSpot(); idle()
        val panel = center.visible().single()
        assertEquals(Kind.PANEL, panel.kind)
        assertEquals(5, panel.actions.size)
        val audio = RuntimeEnvironment.getApplication().getSystemService(AudioManager::class.java)
        audio.ringerMode = AudioManager.RINGER_MODE_NORMAL
        panel.actions[1].run(); idle()
        assertEquals(AudioManager.RINGER_MODE_VIBRATE, audio.ringerMode)
        panel.actions[0].run(); idle()
        // The volume follows the finger in the steps the phone has.
        val slider = center.visible().single().slider!!
        slider.set(1f); idle()
        assertEquals(audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), audio.getStreamVolume(AudioManager.STREAM_MUSIC))
        slider.set(0f); idle()
        assertEquals(0f, center.visible().single().slider!!.value)
        assertEquals(1, center.visible().single().apps.size)
        panel.actions[2].run(); idle()
        // The timer choice: handing it to the clock closes the panel.
        center.visible().single().actions[2].run(); idle()
        assertTrue(ids.isEmpty())
        val sent = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
        assertEquals("android.intent.action.SET_TIMER", sent.action)
        assertEquals(300, sent.getIntExtra("android.intent.extra.alarm.LENGTH", 0))
    }

    @Test fun `cards with a switch`() {
        send(Intent(android.os.PowerManager.ACTION_POWER_SAVE_MODE_CHANGED))
        assertTrue(center["sys:battery"]!!.toggle != null)
        send(Intent(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED))
        center["sys:quiet"]!!.toggle!!.flip(); idle()
        send(Intent(Intent.ACTION_BATTERY_LOW))
        assertTrue(center["sys:battery"]!!.alert)
    }

    @Test fun `the quick settings tile turns the bar off and on`() {
        val tile = Robolectric.buildService(BarTile::class.java).create().get()
        center.put(LiveItem("demo", Kind.PROGRESS, "file", progress = 0.5f)); idle()
        tile.onClick(); idle()
        assertFalse(Prefs(service).on(Prefs.ENABLED))
        tile.onClick(); idle()
        assertTrue(Prefs(service).on(Prefs.ENABLED))
    }

    @Test fun `open cards and preferences do not trip it`() {
        center.put(LiveItem("demo", Kind.PROGRESS, "file", progress = 0.5f)); idle()
        val prefs = Prefs(service)
        for (key in listOf(Prefs.BOTTOM, Prefs.GLASS, Prefs.PANEL, Prefs.LOCK, Prefs.TAP_OPENS_APP)) {
            prefs.set(key, !prefs.on(key)); idle()
        }
        service.onConfigurationChanged(service.resources.configuration); idle()
        assertEquals(listOf("demo"), ids)
    }

    @Test fun `every look runs, can be changed with a card open and has its own settings`() {
        val prefs = Prefs(service)
        center.put(LiveItem("demo", Kind.PROGRESS, "file", progress = 0.5f))
        center.put(LiveItem("watch", Kind.TIMER, "Cronometro", clock = Clock(0, false, null))); idle()
        for (style in listOf(Style.ONE, Style.ORIGIN, Style.HARMONY, Style.IOS, Style.COLOR, Style.HARMONY, Style.IOS, Style.ONE)) {
            bar.openCard(); idle()
            assertTrue(center.cardOpen)
            prefs.style = style; idle()
            val expected = when (style) { Style.COLOR -> BarView::class; Style.ONE -> OneBarView::class; Style.ORIGIN -> OriginBarView::class; Style.HARMONY -> HarmonyBarView::class; Style.IOS -> IslandBarView::class }
            assertEquals(expected, bar::class)
            assertFalse(center.cardOpen)
            assertEquals(setOf("demo", "watch"), ids.toSet())
        }
        prefs.set(prefs.own(Prefs.SHIFT_Y), 7)
        prefs.set(prefs.own(Prefs.BOTTOM), true); idle()
        prefs.style = Style.ORIGIN
        assertEquals(0, prefs.number(prefs.own(Prefs.SHIFT_Y)))
        assertFalse(prefs.on(prefs.own(Prefs.BOTTOM), false))
        prefs.style = Style.ONE
        assertEquals(7, prefs.number(prefs.own(Prefs.SHIFT_Y)))
        // What was set before there were looks still belongs to the first one.
        prefs.set(Prefs.WIDTH, 30)
        prefs.style = Style.COLOR; idle()
        assertEquals(30, prefs.number(prefs.own(Prefs.WIDTH)))
    }

    @Test fun `changing the look puts the quick panel away`() {
        service.onSpot(); idle()
        assertEquals(Kind.PANEL, center.visible().single().kind)
        Prefs(service).style = Style.ORIGIN; idle()
        assertTrue(ids.isEmpty())
        service.onSpot(); idle()
        assertTrue(bar.expanded)
        bar.collapse(); idle()
        assertTrue(ids.isEmpty())
    }

    @Test fun `on iOS a tap opens the app and the empty island stays`() {
        val prefs = Prefs(service)
        fun place() = BarView::class.java.getDeclaredField("place").apply { isAccessible = true }.get(bar) as BarPlace
        assertFalse(place().tapOpensApp || place().still)
        prefs.style = Style.IOS; idle()
        assertTrue(place().tapOpensApp && place().still)
        prefs.set(prefs.own(Prefs.STILL), false); idle()
        assertFalse(place().still)
        prefs.set(prefs.own(Prefs.STILL), true)
        prefs.set(prefs.own(Prefs.TAP_OPENS_APP), false); idle()
        assertTrue(!place().tapOpensApp && place().still)
        // Turned off is off, island or not.
        prefs.set(Prefs.ENABLED, false); idle()
        assertFalse(place().still)
    }

    private val bar get() = BarService::class.java.getDeclaredField("view").apply { isAccessible = true }.get(service) as BarView
}
