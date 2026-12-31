package com.dynamicbar.app

import android.app.Application
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.app.RemoteInput
import android.content.Intent
import android.content.res.Resources
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.RemoteViews
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import kotlin.math.abs

/** Notifications built the way real clocks, browsers, shops and dialers build theirs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class NotificationReaderTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val prefs by lazy { Prefs(context) }
    private val reader by lazy { NotificationReader(context, prefs) }

    private fun builder(title: String, text: String = "", ongoing: Boolean = true) = Notification.Builder(context, "c")
        .setSmallIcon(android.R.drawable.ic_dialog_info).setContentTitle(title).setContentText(text).setOngoing(ongoing)

    private fun tap(name: String): PendingIntent = PendingIntent.getActivity(context, name.hashCode(), Intent(name), PendingIntent.FLAG_IMMUTABLE)
    private fun button(name: String) = Notification.Action.Builder(null, name, tap(name)).build()

    private fun read(b: Notification.Builder, pkg: String = "some.app", fresh: Boolean = true, loud: Boolean = true, follows: Boolean = false) =
        reader.read("id", pkg, b.build(), fresh, loud, follows)

    private fun system(name: String, type: String) = Resources.getSystem().getIdentifier(name, type, "android").also { check(it != 0) { name } }
    private fun drawnClock(leftMs: Long) = RemoteViews("android", system("notification_template_part_chronometer", "layout")).apply {
        val id = system("chronometer", "id")
        setChronometer(id, SystemClock.elapsedRealtime() + leftMs, null, true)
        setChronometerCountDown(id, true)
    }

    private fun assertClock(item: LiveItem?, ms: Long, paused: Boolean = false) {
        assertEquals(Kind.TIMER, item?.kind)
        assertEquals(paused, item!!.clock!!.paused != null)
        assert(abs(item.clock!!.millis() - ms) < 1500) { "${item.clock!!.millis()} instead of $ms" }
    }

    // Timers

    @Test fun `timer with the standard countdown`() =
        assertClock(read(builder("Pasta").setUsesChronometer(true).setChronometerCountDown(true).setWhen(System.currentTimeMillis() + 90_000).setShowWhen(true)), 90_000)

    @Test fun `timer drawn by the clock app under the progress category`() {
        val b = builder("Timer").setCategory(Notification.CATEGORY_PROGRESS).setStyle(Notification.DecoratedCustomViewStyle())
            .setCustomContentView(drawnClock(240_000)).addAction(button("Pausa")).addAction(button("+1 min"))
        assertClock(read(b, "com.google.android.deskclock"), 240_000)
    }

    @Test fun `drawn timer that is paused stands still`() {
        val b = builder("Timer").setCategory(Notification.CATEGORY_PROGRESS).setCustomContentView(drawnClock(60_000))
            .addAction(button("Riprendi")).addAction(button("Annulla"))
        val item = read(b, "com.android.deskclock")
        assertClock(item, 60_000, paused = true)
        assertEquals(listOf(R.drawable.g_play, R.drawable.g_close), item!!.actions.map { it.glyph })
    }

    @Test fun `timer that rewrites its text every second`() {
        assertClock(read(builder("Timer in corso", "04:59"), "com.coloros.alarmclock"), 299_000, paused = true)
        assertClock(read(builder("Timer", "1:02:03", ongoing = false), "com.sec.android.app.clockpackage"), 3_723_000, paused = true)
    }

    @Test @Config(sdk = [36]) fun `live update timer of Android 16`() {
        val b = builder("Timer").setCategory(Notification.CATEGORY_PROGRESS).setUsesChronometer(true).setChronometerCountDown(true)
            .setWhen(System.currentTimeMillis() + 120_000).setShowWhen(true).setStyle(Notification.ProgressStyle().setProgress(40))
        assertClock(read(b, "com.best.deskclock"), 120_000)
    }

    /** Built by name, like the reader does, as this project compiles against Android 16. */
    private fun metric(factory: String, value: Any, type: Class<*>): Notification.Builder {
        val time = Class.forName("android.app.Notification\$Metric\$TimeDifference")
        val metric = Class.forName("android.app.Notification\$Metric")
        val style = Class.forName("android.app.Notification\$MetricStyle")
        val difference = time.getMethod(factory, type, Int::class.java).invoke(null, value, time.getField("FORMAT_CHRONOMETER").getInt(null))
        val one = metric.getConstructor(Class.forName("android.app.Notification\$Metric\$MetricValue"), CharSequence::class.java).newInstance(difference, "Timer")
        val s = style.getConstructor().newInstance()
        style.getMethod("addMetric", metric).invoke(s, one)
        return builder("Timer").setStyle(s as Notification.Style)
    }

    @Test @Config(sdk = [37]) fun `metric timer of Android 17`() {
        val zero = SystemClock.elapsedRealtime() + 180_000
        val running = read(metric("forTimer", zero, Long::class.java), "com.google.android.deskclock")
        assertClock(running, 180_000)
        assertEquals(true, running!!.clock!!.countDown)
        assertClock(read(metric("forPausedTimer", Duration.ofSeconds(75), Duration::class.java), "com.google.android.deskclock"), 75_000, paused = true)
        assertEquals(false, read(metric("forStopwatch", SystemClock.elapsedRealtime() - 5000, Long::class.java), "com.google.android.deskclock")!!.clock!!.countDown)
    }

    @Test fun `a paused countdown stands still`() {
        val clock = Clock(0, true, paused = 90_000)
        assertEquals("01:30", formatClock(clock))
        assertEquals(90_000L, clock.millis(now = 5_000_000))
    }

    @Test fun `ringing alarm`() {
        val item = read(builder("Sveglia", "07:30").setCategory(Notification.CATEGORY_ALARM).setFullScreenIntent(tap("ring"), true)
            .addAction(button("Posticipa")).addAction(button("Disattiva")), "com.google.android.deskclock")
        assertEquals(Kind.ALARM, item?.kind)
        assertEquals(listOf(R.drawable.g_snooze, R.drawable.g_close), item!!.actions.map { it.glyph })
    }

    /** As SystemUI builds it: its own icon is the Android logo, the name of the recorder is only an extra. */
    private fun androidRecorder(title: String) = Notification.Builder(context, "screen_record").setSmallIcon(android.R.drawable.presence_video_online)
        .setContentTitle(title).setOngoing(true).setUsesChronometer(true).setWhen(System.currentTimeMillis() - 12_000).setShowWhen(true)
        .addExtras(android.os.Bundle().apply { putString("android.substName", "Registratore schermo") }).addAction(button("Interrompi"))

    @Test @Config(sdk = [31, 34, 36]) fun `screen recording of Android itself`() {
        for (title in listOf("Registrazione dello schermo", "Registrazione schermo e audio", "Recording screen", "")) {
            val item = read(androidRecorder(title), "com.android.systemui")!!
            assertEquals(title, true, item.recorder)
            assertEquals(R.drawable.g_record, item.glyph)
            assertNull("the Android logo", item.icon)
            assertNull(item.mark)
            assertEquals("00:12", formatClock(item.clock!!))
            assertEquals(listOf(R.drawable.g_stop), item.actions.map { it.glyph })
        }
    }

    @Test fun `recorders of other makers`() {
        // Known by channel, by name or by what they write; with a clock, with the time in words, or without any.
        assertEquals(true, read(builder("Registrazione schermo", "00:41"), "com.samsung.android.app.smartcapture")!!.recorder)
        assertEquals("00:41", formatClock(read(builder("Registrazione schermo", "00:41"), "com.samsung.android.app.smartcapture")!!.clock!!))
        assertEquals(true, read(builder("In corso"), "com.miui.screenrecorder")!!.recorder)
        assertEquals(true, read(builder("Tocca per fermare"), "com.oplus.screenrecorder")!!.recorder)
        assertEquals(true, read(builder("Recording audio…"), "org.fossify.voice")!!.recorder)
        val paused = read(builder("In pausa", "01:05").addAction(button("Riprendi")).addAction(button("Stop")), "com.android.soundrecorder")!!
        assertEquals(65_000L, paused.clock!!.paused)
    }

    @Test fun `a saved recording is told, a sign-up is not a recording`() {
        val saved = builder("Registrazione schermo salvata", "Tocca per visualizzarla", ongoing = false)
        assertEquals(Kind.MESSAGE, read(saved, "com.android.systemui", follows = true)?.kind)
        assertNull(read(saved, "com.android.systemui"))
        assertNull(read(builder("Elaborazione registrazione schermo salvata"), "com.android.systemui")?.takeIf { it.recorder })
        assertNull(read(builder("Completa la registrazione", "Conferma la tua email", ongoing = false), "a.shop"))
    }

    @Test fun `parts of the system show the symbol of the notification`() {
        // None of these packages can be opened, which is what tells a part of the system.
        val hotspot = read(builder("Hotspot attivo", "1 dispositivo connesso"), "com.android.networkstack.tethering")!!
        assertEquals(Kind.SYSTEM, hotspot.kind)
        assertNotNull(hotspot.mark)
        assertNull(hotspot.icon)
        assertEquals(Kind.SYSTEM, read(builder("Condividi lo schermo", "Trasmissione a Salotto TV"), "com.android.systemui")!!.kind)
        assertNotNull(read(builder("film.mkv").setProgress(100, 40, false), "com.android.providers.downloads")!!.mark)
    }

    @Test fun `apps keep their own icon`() {
        val app = android.content.ComponentName("a.player", "a.player.Main")
        shadowOf(context.packageManager).run {
            addActivityIfNotPresent(app)
            addIntentFilterForActivity(app, android.content.IntentFilter(Intent.ACTION_MAIN).apply { addCategory(Intent.CATEGORY_LAUNCHER) })
            setApplicationIcon("a.player", android.graphics.drawable.ColorDrawable(0xFF1DB954.toInt()))
        }
        val item = read(builder("Podcast").setProgress(100, 40, false), "a.player")!!
        assertNull(item.mark)
        assertNotNull(item.icon)
    }

    @Test fun `recorder shows its wave`() {
        val item = read(builder("Registrazione").setUsesChronometer(true).setWhen(System.currentTimeMillis() - 65_000).setShowWhen(true)
            .addAction(button("Pausa")).addAction(button("Interrompi")), "com.coloros.soundrecorder")!!
        assertEquals(true, item.recorder)
        assertEquals("01:05", formatClock(item.clock!!))
        assertEquals(listOf(R.drawable.g_pause, R.drawable.g_stop), item.actions.map { it.glyph })
    }

    @Test @Config(sdk = [36]) fun `journey of Android 16 with stops and arrival time`() {
        val style = Notification.ProgressStyle()
            .addProgressSegment(Notification.ProgressStyle.Segment(60)).addProgressSegment(Notification.ProgressStyle.Segment(40)).setProgress(75)
        val item = read(builder("Arriva tra 3 min", "Fiat Panda").setStyle(style), "a.taxi")!!
        assertEquals(0.75f, item.progress!!, 0.001f)
        assertEquals(listOf(0.6f), item.stops)
        assertEquals(true, item.headline)
        style.addProgressPoint(Notification.ProgressStyle.Point(25)).addProgressPoint(Notification.ProgressStyle.Point(50))
        assertEquals(listOf(0.25f, 0.5f), read(builder("Consegna").setStyle(style), "a.food")!!.stops)
    }

    // Downloads

    @Test fun `download with a standard bar`() {
        val item = read(builder("film.mkv").setProgress(200, 60, false), "com.android.providers.downloads")
        assertEquals(Kind.PROGRESS, item?.kind)
        assertEquals(0.3f, item!!.progress!!, 0.001f)
        assertEquals("30%", item.short)
    }

    @Test fun `download whose bar has no end`() =
        assertEquals(LiveItem.BUSY, read(builder("In attesa").setProgress(0, 0, true), "com.android.chrome")!!.progress!!, 0f)

    @Test fun `download told only in words`() {
        assertEquals(0.45f, read(builder("Download di app", "45%"), "a.shop")!!.progress!!, 0.001f)
        assertEquals(0.5f, read(builder("Scaricamento", "512 MB di 1,0 GB"), "a.shop")!!.progress!!, 0.02f)
        assertEquals(0.25f, read(builder("Uploading", "10/40 MB"), "a.cloud")!!.progress!!, 0.001f)
    }

    @Test fun `download bar drawn by the app`() {
        val bar = RemoteViews("android", system("notification_template_progressbar", "layout")).apply { setProgressBar(android.R.id.progress, 100, 70, false) }
        assertEquals(0.7f, read(builder("Aggiornamento").setCustomContentView(bar), "a.game")!!.progress!!, 0.001f)
    }

    @Test fun `the end of a download is told once`() {
        val done = builder("film.mkv", "Download completato", ongoing = false)
        assertEquals(Kind.MESSAGE, read(done, "com.android.chrome", follows = true)?.kind)
        assertNull(read(done, "com.android.chrome"))
        assertNull(read(done, "com.android.chrome", fresh = false, follows = true))
    }

    // The rest

    @Test fun `call, directions and arrival time`() {
        val person = Person.Builder().setName("Marco").build()
        val call = builder("Marco", "Chiamata in arrivo").setCategory(Notification.CATEGORY_CALL).setFullScreenIntent(tap("fs"), true)
            .setStyle(Notification.CallStyle.forIncomingCall(person, tap("no"), tap("yes")))
        assertEquals(listOf(R.drawable.g_call_end, R.drawable.g_call), read(call)!!.actions.map { it.glyph })
        assertEquals("1,2 km", read(builder("Via Roma", "tra 1,2 km gira a sinistra").setCategory(Notification.CATEGORY_NAVIGATION))!!.short)
        assertEquals("12 min", read(builder("Il tuo ordine è in arrivo", "Arriva tra 12 min"), "a.food")!!.short)
    }

    @Test fun `login codes can be copied`() {
        val item = read(builder("Banca", "Il tuo codice di verifica è 482 913. Non condividerlo", ongoing = false), "a.sms")!!
        assertEquals("482913", item.short)
        item.actions.single().run()
        val clip = context.getSystemService(android.content.ClipboardManager::class.java).primaryClip!!
        assertEquals("482913", clip.getItemAt(0).text)
        assertEquals("12345678", read(builder("G", "12345678 is your verification code", ongoing = false), "a.sms")!!.short)
        for (text in listOf("Codice sconto: spendi 1500 € e risparmi", "Ci vediamo alle 18:30", "Chiama il 3331234567 per il codice", "Password cambiata")) {
            assertNull(text, read(builder("Negozio", text, ongoing = false), "a.sms"))
        }
        prefs.set(Prefs.CODES, false)
        assertNull(read(builder("Banca", "Codice 482913", ongoing = false), "a.sms"))
    }

    @Test fun `messages can be answered`() {
        prefs.set(Prefs.MESSAGES, true)
        val target = PendingIntent.getBroadcast(context, 1, Intent("answer").setPackage(context.packageName), PendingIntent.FLAG_MUTABLE)
        val answer = Notification.Action.Builder(null, "Rispondi", target).addRemoteInput(RemoteInput.Builder("text").build()).build()
        val item = read(builder("Anna Rossi", "A che ora?", ongoing = false).addAction(answer).addAction(button("Già letto")), "a.chat")!!
        assertEquals(listOf(context.getString(R.string.reply), "Già letto"), item.actions.map { it.label })
        assertEquals("Anna", item.short)
        item.actions.first().run()

        val screen = Robolectric.buildActivity(ReplyActivity::class.java, shadowOf(context).nextStartedActivity).setup()
        val root = screen.get().findViewById<ViewGroup>(android.R.id.content)
        fun <T : View> find(type: Class<T>, from: View = root): T? = if (type.isInstance(from)) type.cast(from) else
            (from as? ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(type, g.getChildAt(it)) } }
        find(EditText::class.java)!!.setText("Alle 8")
        find(ImageView::class.java)!!.performClick()
        val sent = shadowOf(context).broadcastIntents.last { it.action == "answer" }
        assertEquals("Alle 8", RemoteInput.getResultsFromIntent(sent).getCharSequence("text").toString())
        assertEquals(true, screen.get().isFinishing)
    }

    // The same on phones that speak English

    @Test fun `English timers, stopwatches and alarms`() {
        val timer = builder("Timer").setCategory(Notification.CATEGORY_PROGRESS).setCustomContentView(drawnClock(60_000))
        assertClock(read(timer.addAction(button("Resume")).addAction(button("Reset")), "com.google.android.deskclock"), 60_000, paused = true)
        val watch = builder("Stopwatch").setUsesChronometer(true).setWhen(System.currentTimeMillis() - 65_000).setShowWhen(true)
            .addAction(button("Pause")).addAction(button("Lap"))
        val running = read(watch, "com.google.android.deskclock")!!
        assertEquals("01:05", formatClock(running.clock!!))
        assertEquals(listOf(R.drawable.g_pause, R.drawable.g_flag), running.actions.map { it.glyph })
        val alarm = read(builder("Alarm", "7:30 AM").setCategory(Notification.CATEGORY_ALARM).setFullScreenIntent(tap("ring"), true)
            .addAction(button("Snooze")).addAction(button("Dismiss")), "com.google.android.deskclock")!!
        assertEquals(Kind.ALARM, alarm.kind)
        assertEquals("7:30", alarm.short)
        assertEquals(listOf(R.drawable.g_snooze, R.drawable.g_close), alarm.actions.map { it.glyph })
    }

    @Test fun `English recordings, and what is not one`() {
        for (title in listOf("Recording screen and audio", "Screen recording in progress", "Recording your screen", "Voice recording", "Recording paused")) {
            assertEquals(title, true, read(builder(title), "a.tool")?.recorder)
        }
        for (title in listOf("Screen recording saved", "Processing screen recording", "Recording stopped")) {
            assertNull(title, read(builder(title), "com.android.systemui")?.takeIf { it.recorder })
        }
        assertEquals(Kind.MESSAGE, read(builder("Screen recording saved", "Tap to view", ongoing = false), "com.android.systemui", follows = true)?.kind)
        assertNull(read(builder("Record store", "New records are in", ongoing = false), "a.shop"))
    }

    @Test fun `English hotspot and screen sharing`() {
        val hotspot = read(builder("Hotspot on", "1 device connected").addAction(button("Turn off hotspot")), "com.android.networkstack.tethering")!!
        assertEquals(Kind.SYSTEM, hotspot.kind)
        assertEquals(listOf(R.drawable.g_stop), hotspot.actions.map { it.glyph })
        for (title in listOf("Sharing your screen", "Screen sharing", "Casting screen")) assertEquals(title, Kind.SYSTEM, read(builder(title), "com.android.systemui")?.kind)
    }

    @Test fun `English downloads, directions and arrivals`() {
        assertEquals(0.5f, read(builder("Downloading", "512 MB of 1.0 GB"), "a.shop")!!.progress!!, 0.02f)
        assertEquals(0.25f, read(builder("Backing up photos", "10 MB out of 40 MB"), "a.cloud")!!.progress!!, 0.001f)
        assertEquals("0.5 mi", read(builder("Main Street", "in 0.5 mi turn left").setCategory(Notification.CATEGORY_NAVIGATION))!!.short)
        assertEquals("12 min", read(builder("Your order is on its way", "Arriving in 12 min"), "a.food")!!.short)
        assertEquals("1 minute", read(builder("Your driver is close", "1 minute away"), "a.taxi")!!.short)
        assertNull("old news is not an arrival", read(builder("21° and sunny", "Updated 5 min ago"), "a.weather"))
        assertNull(read(builder("21° e sereno", "Aggiornato 5 min fa"), "a.weather"))
    }

    @Test fun `English login codes`() {
        for (text in listOf("Your verification code is 482913", "Your sign-in code: 482 913. Don't share it", "482913 is your one-time password for a payment of \$1500")) {
            assertEquals(text, "482913", read(builder("Bank", text, ongoing = false), "a.sms")?.short)
        }
        for (text in listOf("Discount code inside: spend \$1500 and save", "See you at 18:30", "Call 3331234567 for the code", "Password changed")) {
            assertNull(text, read(builder("Shop", text, ongoing = false), "a.sms"))
        }
    }

    @Test fun `English background noise stays out`() {
        assertNull(read(builder("VPN on", "Connected to London"), "a.vpn"))
        assertNull(read(builder("USB debugging connected", "Tap to turn off USB debugging"), "android"))
        assertNull(read(builder("Charging", "35 min until full"), "android"))
        assertNull(read(builder("Anna", "See you at 18:30", ongoing = false), "a.chat"))
    }

    @Test fun `background noise stays out`() {
        assertNull(read(builder("VPN attiva", "Connesso a Milano"), "a.vpn"))
        assertNull(read(builder("Batteria 85%", "Temperatura 31 °C"), "a.battery"))
        assertNull(read(builder("Debug USB attivo", "Tocca per disattivare"), "android"))
        assertNull(read(builder("Ricarica", "35 min alla carica completa"), "android"))
        assertNull(read(builder("Anna", "Ci vediamo alle 18:30", ongoing = false), "a.chat"))
    }

    @Test fun `the user decides for each app`() {
        val message = builder("Anna", "ciao", ongoing = false)
        val vpn = builder("VPN attiva")
        prefs.setMode("a.chat", Prefs.ALWAYS); prefs.setMode("a.vpn", Prefs.ALWAYS)
        assertEquals(Kind.MESSAGE, read(message, "a.chat")?.kind)
        assertNotNull(read(vpn, "a.vpn"))
        prefs.setMode("a.vpn", Prefs.NEVER)
        assertNull(read(vpn.setProgress(10, 5, false), "a.vpn"))
    }
}
