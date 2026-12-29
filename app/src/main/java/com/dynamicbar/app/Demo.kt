package com.dynamicbar.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.os.SystemClock

/** Made-up activities to try the bar without waiting for a real one. */
class Demo(private val context: Context, private val center: () -> LiveCenter) {

    private val cover by lazy { Art.of(paintCover()) }
    private val badge by lazy { paintBadge() }

    fun music(playing: Boolean = true, positionMs: Long = 72_000) {
        val controls = object : MediaControls {
            private val now get() = center()[MUSIC]?.media?.position() ?: 0
            override fun toggle() = music(center()[MUSIC]?.media?.playing != true, now)
            override fun next() = music(true, 0)
            override fun previous() = music(true, 0)
            override fun seek(positionMs: Long) = music(center()[MUSIC]?.media?.playing == true, positionMs)
        }
        center().put(
            LiveItem(
                MUSIC, Kind.MUSIC, context.getString(R.string.demo_song), context.getString(R.string.demo_artist), art = cover, badge = badge,
                media = Media(
                    playing, positionMs, 214_000, SystemClock.elapsedRealtime(), 1f, controls,
                    extra = MediaExtra(null, R.drawable.g_heart) {}, output = {}, device = "Galaxy Buds", extra2 = MediaExtra(null, R.drawable.g_cast) {},
                ),
            ),
        )
    }

    fun stopwatch(since: Long = SystemClock.elapsedRealtime() - 34_000, paused: Long? = null) {
        val clock = Clock(since, false, paused)
        val toggle = if (paused == null) {
            LiveAction(context.getString(R.string.demo_pause), R.drawable.g_pause, NotificationReader.WATCH_BLUE) { stopwatch(since, clock.millis()) }
        } else {
            LiveAction(context.getString(R.string.demo_resume), R.drawable.g_play, NotificationReader.WATCH_BLUE) { stopwatch(SystemClock.elapsedRealtime() - paused) }
        }
        val lap = LiveAction(context.getString(R.string.demo_lap), R.drawable.g_flag) {}
        center().put(
            LiveItem(
                TIMER, Kind.TIMER, context.getString(R.string.try_stopwatch), glyph = R.drawable.g_stopwatch, accent = NotificationReader.CLOCK_BLUE,
                clock = clock, actions = listOf(toggle, lap),
            ),
        )
    }

    fun navigation() = center().put(
        LiveItem(
            NAVIGATION, Kind.NAVIGATION, context.getString(R.string.demo_street), context.getString(R.string.demo_street_text),
            short = "350 m", glyph = R.drawable.g_nav, accent = 0xFF3E8BFF.toInt(),
        ),
    )

    fun call() {
        val end = LiveAction(context.getString(R.string.call_end), R.drawable.g_call_end, NotificationReader.CALL_RED) { center().remove(CALL) }
        val base = LiveItem(
            CALL, Kind.CALL, context.getString(R.string.demo_caller), context.getString(R.string.demo_call_text),
            glyph = R.drawable.g_call, accent = NotificationReader.CALL_GREEN, short = context.getString(R.string.call_short),
        )
        val answer = LiveAction(context.getString(R.string.call_answer), R.drawable.g_call, NotificationReader.CALL_GREEN) {
            center().put(base.copy(short = "", clock = Clock(SystemClock.elapsedRealtime(), false), actions = listOf(end)))
        }
        center().put(base.copy(actions = listOf(end, answer)))
    }

    fun charge() = center().put(SystemSource.charging(context, 64))

    fun download() = center().put(
        LiveItem(
            DOWNLOAD, Kind.PROGRESS, context.getString(R.string.demo_file), context.getString(R.string.demo_file_text),
            short = "64%", glyph = R.drawable.g_download, accent = 0xFF38C6B4.toInt(), progress = 0.64f,
        ),
    )

    fun recorder(seconds: Long = 1806, running: Boolean = true) {
        val clock = Clock(SystemClock.elapsedRealtime() - seconds * 1000, false, paused = if (running) null else seconds * 1000)
        center().put(
            LiveItem(
                RECORDER, Kind.TIMER, context.getString(R.string.try_recorder), glyph = R.drawable.g_record, accent = NotificationReader.CALL_RED,
                clock = clock, recorder = true,
                actions = listOf(
                    LiveAction(context.getString(R.string.demo_pause), if (running) R.drawable.g_pause else R.drawable.g_play) { recorder(clock.millis() / 1000, !running) },
                    LiveAction(context.getString(R.string.try_clear), R.drawable.g_stop, NotificationReader.CALL_RED) { center().remove(RECORDER) },
                ),
            ),
        )
    }

    fun ride() = center().put(
        LiveItem(
            RIDE, Kind.PROGRESS, context.getString(R.string.demo_ride), context.getString(R.string.demo_ride_text), short = "3 min",
            glyph = R.drawable.g_car, accent = 0xFFFFC61A.toInt(), progress = 0.74f, stops = listOf(0.5f), headline = true,
        ),
    )

    fun busy() = center().put(
        LiveItem(
            BUSY, Kind.PROGRESS, context.getString(R.string.demo_busy), context.getString(R.string.demo_busy_text),
            glyph = R.drawable.g_download, accent = 0xFFB25BD0.toInt(), progress = LiveItem.BUSY,
        ),
    )

    fun clear() = center().removeAll("demo:")

    private fun paintCover(): Bitmap {
        val size = 320
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val s = size.toFloat()
        paint.shader = LinearGradient(0f, 0f, s, s, intArrayOf(0xFF2B1B6B.toInt(), 0xFFB23A7F.toInt(), 0xFFFF9A5A.toInt()), null, Shader.TileMode.CLAMP)
        canvas.drawRect(0f, 0f, s, s, paint)
        paint.shader = RadialGradient(s * 0.68f, s * 0.34f, s * 0.2f, 0xFFFFF1D6.toInt(), 0xFFFFC27A.toInt(), Shader.TileMode.CLAMP)
        canvas.drawCircle(s * 0.68f, s * 0.34f, s * 0.17f, paint)
        paint.shader = null
        for (i in 0..3) {
            paint.color = 0xFF1A1147.toInt().withAlpha(0.35f + i * 0.16f)
            canvas.drawOval(-s * 0.3f + i * s * 0.16f, s * (0.58f + i * 0.09f), s * (0.95f + i * 0.14f), s * 1.6f, paint)
        }
        return bitmap
    }

    private fun paintBadge(): Bitmap {
        val bitmap = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawPaint(Paint().apply { shader = LinearGradient(0f, 0f, 0f, 96f, 0xFFFF5A5F.toInt(), 0xFFE0243C.toInt(), Shader.TileMode.CLAMP) })
        context.getDrawable(R.drawable.g_note)?.apply { setBounds(18, 18, 78, 78) }?.draw(canvas)
        return bitmap
    }

    private companion object {
        const val MUSIC = "demo:music"
        const val TIMER = "demo:timer"
        const val NAVIGATION = "demo:navigation"
        const val CALL = "demo:call"
        const val DOWNLOAD = "demo:download"
        const val RECORDER = "demo:recorder"
        const val RIDE = "demo:ride"
        const val BUSY = "demo:busy"
    }
}
