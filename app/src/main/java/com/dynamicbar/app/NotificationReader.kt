package com.dynamicbar.app

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Bitmap
import android.graphics.drawable.Icon
import android.os.Build
import android.os.PersistableBundle
import android.os.SystemClock
import android.view.ContextThemeWrapper
import android.view.View
import android.view.ViewGroup
import android.widget.Chronometer
import android.widget.FrameLayout
import android.widget.ProgressBar
import android.widget.RemoteViews
import android.widget.TextView
import java.time.Duration
import java.time.Instant

/**
 * Works out what a notification is about. Apps say it in many ways: standard fields, the live
 * updates of Android 16, the metrics of Android 17, a layout of their own, or just words.
 */
class NotificationReader(private val context: Context, private val prefs: Prefs) {

    private val themed = ContextThemeWrapper(context, android.R.style.Theme_DeviceDefault)

    /** What a notification with its own layout shows. */
    private class Drawn(val clock: Chronometer?, val bar: ProgressBar?, val words: String)

    /** [fresh] is false for notifications that were already there. [follows] tells that the app was just busy with something. */
    fun read(id: String, pkg: String, n: Notification, fresh: Boolean, loud: Boolean, follows: Boolean = false): LiveItem? =
        understand(id, pkg, n, fresh, loud, follows)?.let { item ->
            // On the lock screen a message only says where it comes from, and not even that if the app wants it so.
            if (item.kind != Kind.MESSAGE || n.visibility == Notification.VISIBILITY_SECRET) item else item.copy(covered = cover(item, n))
        }

    /**
     * [item] without anything someone wrote: the app, that there is something, and what can be told from numbers alone.
     * Opening it leads to the app, where the phone asks for the lock of the folder it is in.
     */
    fun cover(item: LiveItem, n: Notification): LiveItem {
        val pkg = item.pkg.orEmpty()
        val name = appName(pkg, n)
        val icon = appIcon(pkg, n)
        val plain = item.copy(
            title = name, text = context.getString(R.string.covered), art = null, tracker = null, headline = false, badge = null,
            icon = icon.takeIf { item.glyph == 0 && item.mark == null },
            short = when {
                item.kind == Kind.MESSAGE -> sender(name)
                item.kind == Kind.CALL -> item.short
                item.progress != null && item.progress >= 0 -> "${(item.progress * 100).toInt()}%"
                else -> ""
            },
            // Buttons with a symbol of their own are understood; the others carry words of the app.
            actions = item.actions.filter { it.glyph != 0 && item.kind != Kind.MESSAGE },
        )
        return if (item.kind == Kind.MESSAGE) plain.copy(covered = plain.takeIf { n.visibility != Notification.VISIBILITY_SECRET }) else plain
    }

    private fun understand(id: String, pkg: String, n: Notification, fresh: Boolean, loud: Boolean, follows: Boolean): LiveItem? {
        val mode = prefs.mode(pkg)
        if (mode == Prefs.NEVER || n.extras.containsKey(Notification.EXTRA_MEDIA_SESSION)) return null

        fun field(key: String) = n.extras.getCharSequence(key)?.toString()?.trim().orEmpty()
        val ongoing = n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_FOREGROUND_SERVICE) != 0
        val critical = critical(n)
        val drawn = if (ongoing || CLOCK_APP.containsMatchIn(pkg)) drawn(n) else null
        // Parts of the system may go by another name, like the screen recorder does.
        val name = field(EXTRA_SUBSTITUTE_NAME).ifBlank { appName(pkg) }
        val title = field(Notification.EXTRA_TITLE).ifBlank { name }
        val text = field(Notification.EXTRA_TEXT).ifBlank { field(Notification.EXTRA_BIG_TEXT) }.ifBlank { field(Notification.EXTRA_SUB_TEXT) }
        val words = listOf(title, text, field(Notification.EXTRA_SUB_TEXT), field(Notification.EXTRA_INFO_TEXT), critical.orEmpty(), drawn?.words.orEmpty())
            .joinToString("\n")

        val large = n.getLargeIcon()?.let(::load)
        val system = isSystemPart(pkg)
        // The icon of a part of the system is just the Android logo; its notification has a symbol that says more.
        val mark = if (system && large == null) mark(pkg, n) else null
        val app = appIcon(pkg).takeIf { mark == null }
        val base = LiveItem(
            id, Kind.PROGRESS, title, text, pkg, icon = large ?: app, badge = app.takeIf { large != null && !system }, mark = mark,
            accent = if (n.color != 0) legible(n.color) else 0xFF6EA2FF.toInt(), open = n.contentIntent,
        )
        val hints = listOf(pkg, n.channelId.orEmpty(), symbolName(pkg, n), name).joinToString(" ")
        val recording = ongoing && !ENDED.containsMatchIn(words) && (RECORDER.containsMatchIn(hints) || RECORDING.containsMatchIn("$title\n$text"))
        val clock = clock(n, pkg, words, drawn, recording)
        val progress = progress(n, ongoing, words, drawn)
        val clockApp = CLOCK_APP.containsMatchIn(pkg)

        return when {
            n.category == Notification.CATEGORY_CALL -> base.takeIf { prefs.on(Prefs.CALLS) }?.copy(
                kind = Kind.CALL, clock = clock, accent = CALL_GREEN, actions = callActions(n),
                short = if (clock == null) context.getString(R.string.call_short) else "",
            )

            n.category == Notification.CATEGORY_NAVIGATION || ongoing && MAP_APP.containsMatchIn(pkg) && DISTANCE.containsMatchIn(words) ->
                base.takeIf { prefs.on(Prefs.NAVIGATION) }?.copy(
                    kind = Kind.NAVIGATION, short = critical ?: DISTANCE.find(words)?.value.orEmpty(), actions = actions(n),
                )

            // Ringing now: an alarm, or a timer that has run out.
            n.category == Notification.CATEGORY_ALARM && n.fullScreenIntent != null -> base.takeIf { prefs.on(Prefs.TIMERS) }?.copy(
                kind = Kind.ALARM, icon = null, badge = null, mark = null, glyph = R.drawable.g_alarm, accent = CLOCK_BLUE, short = TIME.find(words)?.value.orEmpty(), actions = roundActions(n),
            )

            recording -> base.takeIf { prefs.on(Prefs.RECORDING) }?.copy(
                kind = Kind.TIMER, icon = null, badge = null, mark = null, glyph = R.drawable.g_record, accent = CALL_RED, recorder = true, clock = clock,
                // Red is for the button that ends it; pausing is nothing special here.
                actions = roundActions(n).map { if (it.color == WATCH_BLUE) LiveAction(it.label, it.glyph, run = it.run) else it },
            )

            clock != null && (ongoing || clockApp) -> base.takeIf { prefs.on(Prefs.TIMERS) }
                ?.copy(kind = Kind.TIMER, clock = clock, actions = roundActions(n))
                ?.let { if (clockApp) it.copy(icon = null, badge = null, mark = null, glyph = R.drawable.g_stopwatch, accent = CLOCK_BLUE) else it }

            progress != null -> base.takeIf { prefs.on(Prefs.PROGRESS) }?.copy(
                progress = progress, actions = actions(n), badge = if (progress == LiveItem.BUSY && !system) app else base.badge,
                stops = way(n).first, tracker = way(n).second, headline = critical != null || ETA.containsMatchIn(title),
                short = critical ?: if (progress >= 0) "${(progress * 100).toInt()}%" else "",
            )

            critical != null || ongoing && pkg !in SYSTEM && (n.category in LIVE || ETA.containsMatchIn(words)) ->
                base.takeIf { prefs.on(Prefs.PROGRESS) }?.copy(
                    short = critical ?: ETA.find(words)?.value.orEmpty(), actions = actions(n), headline = critical != null || ETA.containsMatchIn(title),
                )

            system && ongoing && (SHARING.containsMatchIn("$hints\n$words") || HOTSPOT.containsMatchIn("$hints\n$words")) ->
                base.takeIf { prefs.on(Prefs.RECORDING) }?.copy(
                    kind = Kind.SYSTEM, actions = roundActions(n),
                    short = context.getString(if (HOTSPOT.containsMatchIn("$hints\n$words")) R.string.hotspot_short else R.string.sharing_short),
                )

            // The word that a download or a recording has ended.
            fresh && !ongoing && follows && prefs.on(Prefs.PROGRESS) ->
                base.copy(kind = Kind.MESSAGE, short = context.getString(R.string.done_short), actions = actions(n), ttlMs = 5000)

            mode == Prefs.ALWAYS && ongoing -> base.copy(actions = actions(n))

            ongoing || !fresh -> null

            prefs.on(Prefs.CODES) && code(words) != null -> code(words)!!.let { code ->
                val copy = LiveAction(context.getString(R.string.copy_code), color = PLAY_BLUE) { copyCode(code) }
                base.copy(kind = Kind.MESSAGE, title = code, text = "$title · $text", short = code, actions = listOf(copy), ttlMs = 15_000)
            }

            mode == Prefs.ALWAYS || prefs.on(Prefs.MESSAGES, false) && loud -> base.copy(
                kind = Kind.MESSAGE, short = sender(title), actions = (listOfNotNull(reply(n, title)) + actions(n)).take(3), ttlMs = 7000,
            )

            else -> null
        }
    }

    /** The few characters an Android 16 live update asks to show in the status bar. */
    private fun critical(n: Notification): String? =
        if (Build.VERSION.SDK_INT >= 36) n.shortCriticalText?.ifBlank { null } else null

    // region Time

    private fun clock(n: Notification, pkg: String, words: String, drawn: Drawn?, recording: Boolean): Clock? {
        metric(n)?.let { return it }
        val system = System.currentTimeMillis()
        val elapsed = SystemClock.elapsedRealtime()
        if (n.extras.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) && n.`when` > 0) {
            return Clock(n.`when` - system + elapsed, n.extras.getBoolean(Notification.EXTRA_CHRONOMETER_COUNT_DOWN))
        }
        drawn?.clock?.let { view ->
            // The layout does not say whether its clock is running, but the buttons do.
            val clock = Clock(view.base, view.isCountDown)
            return if (isPaused(n)) Clock(0, view.isCountDown, paused = clock.millis()) else clock
        }
        if (recording) {
            // A recorder that only writes the time, or not even that, still counts up.
            val written = TIME.find(words)?.let { parseTime(it.value) }
            return when {
                isPaused(n) -> Clock(0, false, paused = written ?: 0)
                written != null -> Clock(elapsed - written, false)
                else -> Clock(elapsed - (system - n.`when`).coerceIn(0, 86_400_000), false)
            }
        }
        // Paused, or an app that writes the time out again every second.
        val clockwork = CLOCK_APP.containsMatchIn(pkg) || n.category == Notification.CATEGORY_STOPWATCH
        if (!clockwork || n.category == Notification.CATEGORY_ALARM && n.fullScreenIntent != null) return null
        return TIME.find(words)?.let { Clock(0, true, paused = parseTime(it.value)) }
    }

    private fun isPaused(n: Notification): Boolean {
        val labels = n.actions.orEmpty().map { it.title?.toString().orEmpty() }
        return labels.any(RESUME::containsMatchIn) && labels.none(PAUSE::containsMatchIn)
    }

    /**
     * The timers and stopwatches of Android 17. Read by name because this app is built against
     * Android 16, where these public classes do not exist yet.
     */
    private fun metric(n: Notification): Clock? {
        if (n.extras.getString(Notification.EXTRA_TEMPLATE)?.endsWith("MetricStyle") != true) return null
        return runCatching {
            fun Any.ask(name: String): Any? = javaClass.getMethod(name).invoke(this)
            val style = Notification.Builder.recoverBuilder(context, n).style
            val values = (style.ask("getMetrics") as List<*>).mapNotNull { it?.ask("getValue") }
            val time = values.first { it.javaClass.simpleName == "TimeDifference" }
            val down = time.ask("isTimer") as Boolean
            val paused = time.ask("getPausedDuration") as Duration?
            val zero = time.ask("getZeroElapsedRealtime") as Long?
                ?: (time.ask("getZeroTime") as Instant?)?.let { it.toEpochMilli() - System.currentTimeMillis() + SystemClock.elapsedRealtime() }
            if (paused != null) Clock(0, down, paused = paused.toMillis()) else zero?.let { Clock(it, down) }
        }.getOrNull()
    }

    // endregion
    // region Progress

    /** From 0 to 1, [LiveItem.BUSY] when the end is not known, or null when nothing is going on. */
    private fun progress(n: Notification, ongoing: Boolean, words: String, drawn: Drawn?): Float? {
        val max = n.extras.getInt(Notification.EXTRA_PROGRESS_MAX)
        val now = n.extras.getInt(Notification.EXTRA_PROGRESS)
        val endless = n.extras.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE)
        if (max > 0 && !endless && now in 0 until max) return now.toFloat() / max
        if (!ongoing) return null

        drawn?.bar?.takeIf { !it.isIndeterminate && it.max > 0 && it.progress < it.max }?.let { return it.progress.toFloat() / it.max }
        val busy = endless || drawn?.bar?.isIndeterminate == true || n.category == Notification.CATEGORY_PROGRESS || TRANSFER.containsMatchIn(words)
        if (!busy) return null
        SIZES.find(words)?.let { m ->
            val (have, haveUnit, all, allUnit) = m.destructured
            val total = bytes(all, allUnit)
            val part = bytes(have, haveUnit.ifEmpty { allUnit })
            if (total > 0 && part <= total) return (part / total).toFloat()
        }
        PERCENT.find(words)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it < 100 }?.let { return it / 100f }
        return LiveItem.BUSY.takeIf { endless || drawn?.bar != null || n.category == Notification.CATEGORY_PROGRESS }
    }

    /** The stops of an Android 16 journey, and the picture that moves along it. */
    private fun way(n: Notification): Pair<List<Float>, Bitmap?> {
        if (Build.VERSION.SDK_INT < 36) return NO_WAY
        val style = runCatching { Notification.Builder.recoverBuilder(context, n).style as? Notification.ProgressStyle }.getOrNull() ?: return NO_WAY
        val max = style.progressMax.toFloat()
        if (max <= 0) return NO_WAY
        // Points are stops by themselves; without any, the parts of the way meet at them.
        val points = style.progressPoints.map { it.position / max }
            .ifEmpty { style.progressSegments.runningFold(0) { sum, part -> sum + part.length }.map { it / max } }
        return points.filter { it > 0.02f && it < 0.98f }.take(6) to style.progressTrackerIcon?.let(::load)
    }

    private fun bytes(number: String, unit: String): Double {
        val value = number.replace(',', '.').toDoubleOrNull() ?: return 0.0
        return value * when (unit.first().lowercaseChar()) { 'g' -> 1e6; 'm' -> 1e3; else -> 1.0 }
    }

    // endregion
    // region Own layouts

    private fun drawn(n: Notification): Drawn? {
        @Suppress("DEPRECATION")
        val layouts = listOfNotNull(n.contentView, n.bigContentView, n.headsUpContentView)
        var clock: Chronometer? = null
        var bar: ProgressBar? = null
        val words = StringBuilder()
        for (view in layouts.mapNotNull(::inflate)) {
            view.walk {
                when (it) {
                    is Chronometer -> clock = clock ?: it
                    is ProgressBar -> bar = bar ?: it
                    is TextView -> words.append(it.text).append('\n')
                }
            }
        }
        return if (layouts.isEmpty()) null else Drawn(clock, bar, words.toString())
    }

    /** Another app's layout may well not work in here; then the rest of the notification has to do. */
    private fun inflate(layout: RemoteViews): View? = runCatching { layout.apply(themed, FrameLayout(themed)) }.getOrNull()

    private fun View.walk(visit: (View) -> Unit) {
        if (visibility != View.VISIBLE) return
        visit(this)
        if (this is ViewGroup) for (i in 0 until childCount) getChildAt(i).walk(visit)
    }

    // endregion
    // region Messages

    private fun sender(title: String) = title.substringBefore(' ').take(10)

    /** The digits of a login code, when the words around them say that is what they are. */
    private fun code(words: String): String? {
        if (!CODE_WORDS.containsMatchIn(words)) return null
        return CODE.find(words)?.groupValues?.get(1)?.replace(Regex("[ -]"), "")?.takeIf { it.length in 4..8 }
    }

    private fun copyCode(code: String) {
        val clip = ClipData.newPlainText(context.getString(R.string.copy_code), code)
        // Keeps the code out of the preview that Android shows of the clipboard.
        if (Build.VERSION.SDK_INT >= 33) clip.description.extras = PersistableBundle().apply { putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true) }
        context.getSystemService(ClipboardManager::class.java).setPrimaryClip(clip)
    }

    private fun reply(n: Notification, title: String): LiveAction? {
        val action = n.actions.orEmpty().firstOrNull { a -> a.actionIntent != null && a.remoteInputs.orEmpty().any(RemoteInput::getAllowFreeFormInput) } ?: return null
        return LiveAction(context.getString(R.string.reply), color = PLAY_BLUE) {
            context.startActivity(ReplyActivity.intent(context, title, action.actionIntent, action.remoteInputs))
        }
    }

    // endregion
    // region Buttons

    private fun actions(n: Notification) = n.actions.orEmpty()
        // Replies need a keyboard, which the bar does not have.
        .filter { it.remoteInputs.isNullOrEmpty() && it.actionIntent != null && !it.title.isNullOrBlank() }
        .take(3)
        .map { a -> LiveAction(a.title.toString()) { BarService.launch(context, a.actionIntent) } }

    /** The buttons of clocks and recorders become round ones when all of them are understood. */
    private fun roundActions(n: Notification): List<LiveAction> {
        val plain = actions(n)
        val round = plain.mapNotNull { action ->
            val (glyph, color) = ROUND.firstOrNull { it.first.containsMatchIn(action.label) }?.second ?: return@mapNotNull null
            LiveAction(action.label, glyph, color, run = action.run)
        }
        return if (round.size == plain.size) round else plain
    }

    @Suppress("DEPRECATION")
    private fun callActions(n: Notification): List<LiveAction> {
        fun intent(key: String) = n.extras.getParcelable<PendingIntent>(key)
        val answer = intent(Notification.EXTRA_ANSWER_INTENT)
        val end = intent(Notification.EXTRA_DECLINE_INTENT) ?: intent(Notification.EXTRA_HANG_UP_INTENT)
        // Dialers without the call style only have labelled buttons.
        if (answer == null && end == null) return actions(n)
        return listOfNotNull(
            end?.let { LiveAction(context.getString(R.string.call_end), R.drawable.g_call_end, CALL_RED) { BarService.launch(context, it) } },
            answer?.let { LiveAction(context.getString(R.string.call_answer), R.drawable.g_call, CALL_GREEN) { BarService.launch(context, it) } },
        )
    }

    // endregion
    // region App

    private val parts = HashMap<String, Boolean>()

    /** Whether [pkg] is not an app one could open, but a piece of Android such as its interface or its download service. */
    private fun isSystemPart(pkg: String) = parts.getOrPut(pkg) { context.packageManager.getLaunchIntentForPackage(pkg) == null }

    private val marks = HashMap<String, Bitmap?>()

    private fun mark(pkg: String, n: Notification): Bitmap? {
        val icon = n.smallIcon ?: return null
        val draw = { runCatching { icon.loadDrawable(context)?.mutate()?.apply { setTint(0xFFFFFFFF.toInt()) }?.toBitmap(108) }.getOrNull() }
        return if (icon.type == Icon.TYPE_RESOURCE) marks.getOrPut("$pkg/${icon.resId}") { draw() } else draw()
    }

    /** What the developer called the symbol, for example ic_screenrecord. */
    private fun symbolName(pkg: String, n: Notification): String {
        val icon = n.smallIcon?.takeIf { it.type == Icon.TYPE_RESOURCE } ?: return ""
        return runCatching { context.packageManager.getResourcesForApplication(pkg).getResourceEntryName(icon.resId) }.getOrDefault("")
    }

    /** Colours meant for a light notification shade get lost on black. */
    private fun legible(color: Int): Int {
        val light = (0.299f * (color shr 16 and 255) + 0.587f * (color shr 8 and 255) + 0.114f * (color and 255)) / 255
        return lighten(color, if (light < 0.45f) 0.45f - light * 0.5f else 0f)
    }

    private val icons = HashMap<String, Bitmap?>()

    /** Apps that are only in another profile cannot be asked for, but their notifications bring along who they are. */
    @Suppress("DEPRECATION")
    private fun brought(n: Notification) = runCatching { n.extras.getParcelable<ApplicationInfo>(EXTRA_BUILT_BY) }.getOrNull()

    private fun appName(pkg: String, n: Notification) =
        appName(pkg).takeIf { it != pkg } ?: brought(n)?.let { runCatching { context.packageManager.getApplicationLabel(it).toString() }.getOrNull() } ?: pkg

    private fun appIcon(pkg: String, n: Notification) =
        appIcon(pkg) ?: brought(n)?.let { runCatching { context.packageManager.getApplicationIcon(it).toBitmap(144) }.getOrNull() }

    fun appIcon(pkg: String) = icons.getOrPut(pkg) { runCatching { context.packageManager.getApplicationIcon(pkg)?.toBitmap(144) }.getOrNull() }

    fun appName(pkg: String): String =
        runCatching { with(context.packageManager) { getApplicationLabel(getApplicationInfo(pkg, 0)).toString() } }.getOrDefault(pkg)

    private fun load(icon: Icon): Bitmap? = runCatching { icon.loadDrawable(context)?.toBitmap(144) }.getOrNull()

    // endregion

    companion object {
        val CALL_GREEN = 0xFF14C42E.toInt()
        val CALL_RED = 0xFFF4392F.toInt()
        val CLOCK_BLUE = 0xFF3D95FF.toInt()
        /** The round button that stops and starts a stopwatch. */
        val WATCH_BLUE = 0xFF45A5FF.toInt()
        private val PLAY_BLUE = 0xFF0778F0.toInt()
        private val NO_WAY = emptyList<Float>() to null

        private fun words(pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE)

        private val CLOCK_APP = words("clock|alarm|timer|stopwatch|orolog|svegli|record|registr")
        /** Names of recorders, their channels and their symbols. */
        private val RECORDER = words("record(er|ing)|screen_?record|(sound|voice|audio|call)_?rec|registra(tore|zion)")

        /** What they write while they work, and when they are done. */
        private val RECORDING = words("registrazione (dello |dell'|di |in |schermo|audio|voc|chiam)|sta registrando|recording (your |the |a )?(screen|audio|voice|sound|video|call|meeting|in |paused)|(screen|voice|audio|sound|call) record|now recording|paused recording")
        private val ENDED = words("salvat|saved|complet|elabora|processing|tocca per (vedere|visualizzare)|tap to (view|play|share)|recording (stopped|ended|finished)")
        private val SHARING = words("cast(ing)?\\b|trasmission|trasmett|mirroring|screen[ _]?shar|shar(e|ing) (your |the )?screen|presenting|condivi\\S* (lo |dello )?schermo|media_?projection")
        private val HOTSPOT = words("hotspot|tether")
        private const val EXTRA_BUILT_BY = "android.appInfo"
        private const val EXTRA_SUBSTITUTE_NAME = "android.substName"
        private val MAP_APP = words("maps|waze|navi|here\\.app|citymapper|osmand|moovit")
        private val SYSTEM = setOf("android", "com.android.systemui")
        private val LIVE = setOf(Notification.CATEGORY_STOPWATCH, Notification.CATEGORY_WORKOUT, Notification.CATEGORY_LOCATION_SHARING)

        private val TIME = Regex("""\b(?:\d{1,2}:)?\d{1,2}:\d{2}\b""")
        private val ETA = words("""\b\d{1,3}\s?(?:min|mins|minuti|minuto|minutes?)\b(?!\.? (?:ago|fa)\b)""")

        /** "350 m", "1,2 km", "0.5 mi" in the text of a navigation notification. */
        private val DISTANCE = Regex("""\d+(?:[.,]\d+)?\s?(?:km|m|mi|ft|yd)\b""")
        private val PERCENT = Regex("""\b(\d{1,3})(?:[.,]\d+)?\s?%""")
        private val SIZES = words("""([\d.,]+)\s?([kmg]b)?\s?(?:/|di|(?:out )?of|su)\s?([\d.,]+)\s?([kmg]b)\b""")
        private val TRANSFER = words("download|scaric|upload|caricament|install|aggiorn|updating|sincroniz|syncing|esporta|export|backup|copia|copying|invio|sending|trasfer|transfer|backing up|receiving|importing|extracting")

        private val CODE_WORDS = words("codice|code|otp|verific|password|pin\\b|2fa|accesso|login|log in|sign[ -]?in|one-time")
        private val CODE = Regex("(?<![\\d.,:/+$£€#])(\\d{4,8}|\\d{3}[ -]\\d{3})(?![\\d.,:/]\\d|\\d|\\s?[€$%])")

        private val PAUSE = words("paus|sospendi|suspend")
        private val RESUME = words("riprendi|resume|avvia|start|continu")
        private val ROUND = listOf(
            PAUSE to (R.drawable.g_pause to WATCH_BLUE),
            RESUME to (R.drawable.g_play to WATCH_BLUE),
            words("giro|\\blap|\\bsplit|parzial|intermedi") to (R.drawable.g_flag to 0),
            words("posticip|snooze|rimanda|ritarda|postpone|remind") to (R.drawable.g_snooze to 0),
            words("stop|interrompi|ferma|termina|disattiva hotspot|scollega|disconnect|turn off (the )?hotspot|\\bend\\b|finish") to (R.drawable.g_stop to CALL_RED),
            words("annulla|cancel|elimina|delete|discard|reset|ripristina|reimposta|azzera|clear|chiudi|close|ignora|dismiss|disattiva|spegni|turn off") to (R.drawable.g_close to 0),
        )

        fun parseTime(value: String): Long = value.split(':').fold(0L) { sum, part -> sum * 60 + part.toLong() } * 1000
    }
}
