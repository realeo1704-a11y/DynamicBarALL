package com.dynamicbar.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.speech.RecognitionListener
import android.speech.RecognitionService
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * Turns what is said into words. Phones differ a lot here: some have no recogniser chosen, some
 * lack the language on the phone, some never answer. So every recogniser there is gets its turn
 * until one works, and that one is asked first from then on. If none does, the app listens by
 * itself and has the AI service write down what was said.
 */
class Ears(private val context: Context, private val locale: Locale) {

    interface Hearer {
        fun onLevel(level: Float)
        /** Everything that was said; empty when nothing was. */
        fun onWords(words: String)
        /** Nobody could hear anything. [detail] tells which ways were tried and what they said. */
        fun onTrouble(text: Int, detail: String)
    }

    private class Way(val name: String, val make: (Context) -> SpeechRecognizer)

    private val main = Handler(Looper.getMainLooper())
    private val prefs = Prefs(context)
    private var recogniser: SpeechRecognizer? = null
    private var own: OwnEars? = null
    private var turn = 0
    private val said = ArrayList<String>()

    private fun ways(): List<Way> {
        val all = ArrayList<Way>()
        val chosen = runCatching { Settings.Secure.getString(context.contentResolver, "voice_recognition_service") }.getOrNull()?.let(ComponentName::unflattenFromString)
        if (chosen != null) all += Way("chosen") { SpeechRecognizer.createSpeechRecognizer(it) }
        val there = context.packageManager.queryIntentServices(Intent(RecognitionService.SERVICE_INTERFACE), 0).map { ComponentName(it.serviceInfo.packageName, it.serviceInfo.name) }
        for (one in there.sortedByDescending { it.packageName.startsWith("com.google.") }) if (one != chosen) all += Way(one.flattenToShortString()) { SpeechRecognizer.createSpeechRecognizer(it, one) }
        if (SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) all += Way("phone") { SpeechRecognizer.createOnDeviceSpeechRecognizer(it) }
        val best = prefs.store.getString(BEST, null)
        return all.sortedByDescending { it.name == best }
    }

    fun listen(hearer: Hearer) {
        stop()
        said.clear()
        attempt(++turn, ways(), 0, hearer)
    }

    private fun attempt(mine: Int, ways: List<Way>, at: Int, hearer: Hearer) {
        if (mine != turn) return
        silence()
        val way = ways.getOrNull(at) ?: return alone(mine, hearer)
        val one = runCatching { way.make(context) }.getOrNull() ?: return attempt(mine, ways, at + 1, hearer)
        recogniser = one
        var ready = 0L
        var spoke = false
        var part = ""
        fun here() = mine == turn && recogniser === one
        fun next(why: String) { if (here()) { said += "${way.name.substringAfterLast('/').substringAfterLast('.')} $why"; attempt(mine, ways, at + 1, hearer) } }
        fun done(words: String) {
            if (!here()) return
            if (words.isNotEmpty()) prefs.store.edit().putString(BEST, way.name).apply()
            silence()
            hearer.onWords(words)
        }
        val patience = Runnable { if (ready == 0L) next("silent") else done(part) }
        fun wait(ms: Long) { main.removeCallbacks(patience); main.postDelayed(patience, ms) }
        one.setRecognitionListener(object : RecognitionListener {
            private fun words(results: Bundle?) = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
            override fun onReadyForSpeech(params: Bundle?) { if (here()) { ready = SystemClock.uptimeMillis(); wait(HEAR) } }
            override fun onBeginningOfSpeech() { if (here()) { spoke = true; wait(HEAR) } }
            override fun onRmsChanged(db: Float) { if (here()) hearer.onLevel(((db + 1f) / 10f).coerceIn(0f, 1f)) }
            override fun onPartialResults(results: Bundle?) { if (here()) words(results).takeIf { it.isNotEmpty() }?.let { part = it; spoke = true; wait(HEAR) } }
            override fun onResults(results: Bundle?) { main.removeCallbacks(patience); done(words(results).ifEmpty { part }) }
            override fun onEndOfSpeech() { if (here()) wait(THINK) }
            override fun onError(error: Int) {
                main.removeCallbacks(patience)
                val quick = ready == 0L || (!spoke && SystemClock.uptimeMillis() - ready < 1200)
                when {
                    part.isNotEmpty() -> done(part)
                    // Nothing was said. When this comes at once, nobody has listened.
                    (error == SpeechRecognizer.ERROR_NO_MATCH || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) && !quick -> done("")
                    else -> next("$error")
                }
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })
        one.startListening(
            Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, locale.toLanguageTag())
                .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
                .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true),
        )
        wait(START)
    }

    /** No recogniser on this phone works: listen without one. */
    private fun alone(mine: Int, hearer: Hearer) {
        val scribe = Mind.of(context)?.let { Scribe.of(it, locale) }
        if (scribe == null) return hearer.onTrouble(R.string.siri_no_ears, said.joinToString())
        own = OwnEars(
            level = { v -> main.post { if (mine == turn) hearer.onLevel(v) } },
            heard = { wave ->
                main.post { if (mine == turn) { own?.stop(); own = null; hearer.onLevel(0f) } }
                if (wave == null) main.post { if (mine == turn) hearer.onWords("") }
                else thread {
                    val words = runCatching { scribe.write(wave) }
                    main.post { if (mine == turn) words.fold(hearer::onWords) { hearer.onTrouble((it as? BrainError)?.text ?: R.string.siri_no_ears, said.joinToString()) } }
                }
            },
        ).also { if (!it.start()) hearer.onTrouble(R.string.siri_no_microphone, said.joinToString()) }
    }

    private fun silence() {
        recogniser?.let { old -> recogniser = null; runCatching { old.cancel(); old.destroy() } }
        own?.stop()
        own = null
    }

    fun stop() { turn++; silence() }

    private companion object {
        const val BEST = "siri_ears"
        /** How long a recogniser may take to begin, to hear something, and to make sense of it. */
        const val START = 3500L
        const val HEAR = 9000L
        const val THINK = 7000L
    }
}

/** Reads aloud, and tells how loud it is just now so that the light can move with it. */
class Mouth(context: Context, private val locale: Locale) {

    private val main = Handler(Looper.getMainLooper())
    private var ready = false
    private var waiting: Pair<String, (Boolean) -> Unit>? = null
    private var done: ((Boolean) -> Unit)? = null
    private var turn = 0

    /** Loudness every [SLICE] milliseconds of what is being read. */
    private val levels = ArrayList<Float>()
    private var rate = 24_000
    private var sum = 0.0
    private var count = 0
    @Volatile private var since = 0L

    private val voice: TextToSpeech = TextToSpeech(context) { status -> main.post { start(status == TextToSpeech.SUCCESS) } }

    private fun start(works: Boolean) {
        ready = works
        val next = waiting
        waiting = null
        if (!works) { next?.second?.invoke(false); return }
        voice.setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        voice.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String) { since = SystemClock.uptimeMillis() }
            override fun onDone(id: String) = end(id)
            @Deprecated("Deprecated in Java") override fun onError(id: String) = end(id)
            override fun onError(id: String, code: Int) = end(id)
            override fun onStop(id: String, interrupted: Boolean) = Unit
            override fun onBeginSynthesis(id: String, sampleRate: Int, format: Int, channels: Int) {
                synchronized(levels) { rate = if (format == AudioFormat.ENCODING_PCM_16BIT) sampleRate * channels else 0 }
            }

            override fun onAudioAvailable(id: String, audio: ByteArray) = synchronized(levels) {
                if (rate == 0) return
                for (i in 0 until audio.size - 1 step 2) {
                    val v = ((audio[i + 1].toInt() shl 8) or (audio[i].toInt() and 0xFF)) / 32768.0
                    sum += v * v
                    if (++count >= rate * SLICE / 1000) { levels += (sqrt(sum / count) * 5.5).toFloat().coerceIn(0f, 1f); sum = 0.0; count = 0 }
                }
            }
        })
        next?.let { (text, then) -> speak(text, then) }
    }

    private fun end(id: String) = main.post {
        if (id != "siri$turn") return@post
        since = 0
        done?.also { done = null }?.invoke(true)
    }.let { }

    /** Reads [text]; [then] hears whether it could. */
    fun speak(text: String, then: (Boolean) -> Unit) {
        if (!ready) { waiting = text to then; return }
        synchronized(levels) { levels.clear(); sum = 0.0; count = 0 }
        since = 0
        turn++
        done = then
        val found = voice.setLanguage(locale)
        if (found < TextToSpeech.LANG_AVAILABLE || voice.speak(text.take(TextToSpeech.getMaxSpeechInputLength() - 1), TextToSpeech.QUEUE_FLUSH, null, "siri$turn") != TextToSpeech.SUCCESS) {
            done = null
            then(false)
        }
    }

    /** From 0 to 1. A voice that keeps its sound to itself gets an even movement. */
    fun level(): Float {
        val from = since
        if (from == 0L) return 0f
        val at = SystemClock.uptimeMillis() - from
        synchronized(levels) {
            if (levels.isEmpty()) return 0.45f
            return levels.getOrNull((at / SLICE).toInt()) ?: 0f
        }
    }

    fun quiet() {
        waiting = null
        done = null
        since = 0
        turn++
        if (ready) voice.stop()
    }

    fun close() { quiet(); voice.shutdown() }

    private companion object { const val SLICE = 40L }
}
