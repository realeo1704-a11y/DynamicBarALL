package com.dynamicbar.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.TextView

/** Learns how its owner says "Hey Siri", and then tests whether it recognises them. */
class VoiceActivity : Page() {

    private lateinit var stage: SiriStage
    private lateinit var words: TextView
    private lateinit var note: TextView
    private lateinit var marks: LinearLayout
    private lateinit var button: TextView

    private val sayings = ArrayList<Saying>()
    private var print: VoicePrint? = null
    private var microphone: Microphone? = null
    private var misses = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val page = subpage(R.string.siri_learn, "")
        stage = SiriStage(this)
        page.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, px(230)).apply { topMargin = px(14) })
        words = label("", 28f, R.color.ink, 600).apply { gravity = Gravity.CENTER; accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        page.addView(words, row(top = 34))
        note = label("", 15f, R.color.ink2).apply { gravity = Gravity.CENTER }
        page.addView(note, row(top = 8))
        marks = LinearLayout(this).apply { gravity = Gravity.CENTER }
        page.addView(marks, LinearLayout.LayoutParams(MATCH_PARENT, px(44)).apply { topMargin = px(18) })
        button = pill("", strong = true) {}
        page.addView(button, LinearLayout.LayoutParams(MATCH_PARENT, px(52)).apply { topMargin = px(28); marginStart = px(24); marginEnd = px(24) })
        begin()
    }

    override fun onResume() {
        super.onResume()
        BarService.siri?.hushed = true
        stage.whenReady { stage.siri.listen() }
        if (print == null || misses >= 0) listen()
    }

    override fun onPause() {
        microphone?.stop()
        microphone = null
        BarService.siri?.hushed = false
        super.onPause()
    }

    private fun begin() {
        sayings.clear()
        print = null
        misses = 0
        words.text = getString(R.string.siri_say_it)
        note.text = getString(R.string.siri_say_hint)
        button.visibility = View.INVISIBLE
        mark()
    }

    private fun mark() {
        marks.removeAllViews()
        for (i in 0 until VoicePrint.TIMES) marks.addView(View(this).apply { background = shape(if (i < sayings.size) R.color.accent else R.color.line, 8f) }, LinearLayout.LayoutParams(px(if (i == sayings.size) 28 else 14), px(14)).apply { marginStart = px(4); marginEnd = px(4) })
    }

    private fun listen() {
        microphone?.stop()
        val catcher = Catcher()
        var lookout: Lookout? = null
        var dead = 0
        microphone = Microphone { piece ->
            // Android gives perfect silence to whoever may not listen just now.
            if (piece.all { it == 0f }) { if (++dead == 25) runOnUiThread { note.text = getString(R.string.siri_dead_microphone) } } else dead = 0
            var e = 0f
            for (v in piece) e += v * v
            val level = (kotlin.math.sqrt(e / piece.size) * 9f).coerceIn(0f, 1f)
            runOnUiThread { stage.siri.hear(if (level < 0.1f) 0f else level) }
            val known = print
            if (known == null) catcher.hear(piece)?.let { said -> runOnUiThread { learn(said) } }
            else {
                val on = lookout ?: Lookout(known).also { lookout = it }
                if (on.hear(piece)) runOnUiThread(::recognised)
                else if (catcher.hear(piece) != null) runOnUiThread { misses++; if (misses >= 3) note.text = getString(R.string.siri_not_you) }
            }
        }.also { if (!it.start()) { words.text = getString(R.string.siri_no_microphone); note.text = "" } }
    }

    private fun learn(wave: FloatArray) {
        if (print != null) return
        // First the phrase alone, then with a request after it, out of which it is cut.
        val saying = if (sayings.size < VoicePrint.ALONE) Saying.of(wave) else VoicePrint(sayings.take(VoicePrint.ALONE)).cut(wave)
        // All of them have to be the same words, or it would learn a cough.
        if (saying == null || (sayings.isNotEmpty() && sayings.maxOf { Likeness.between(it.words, saying.words) } < VoicePrint.STRANGE)) { note.text = getString(R.string.siri_say_again); return }
        sayings += saying
        mark()
        words.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        note.text = getString(R.string.siri_once_more)
        words.text = getString(when (sayings.size) { in 0 until VoicePrint.ALONE -> R.string.siri_say_it; VoicePrint.ALONE -> R.string.siri_say_weather; else -> R.string.siri_say_timer })
        if (sayings.size == VoicePrint.TIMES) {
            print = VoicePrint(sayings.toList())
            misses = 0
            words.text = getString(R.string.siri_test)
            note.text = getString(R.string.siri_test_text)
            show(R.string.siri_restart, ::begin)
        }
    }

    private fun recognised() {
        val known = print ?: return
        if (misses < 0) return
        misses = -1
        microphone?.stop()
        microphone = null
        Wake.learn(this, known)
        BarService.siri?.relearn()
        stage.siri.say(getString(R.string.siri_hello))
        words.text = getString(R.string.siri_known)
        note.text = ""
        words.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM)
        show(R.string.siri_done, ::finish)
    }

    private fun show(text: Int, run: () -> Unit) {
        button.text = getString(text)
        button.setOnClickListener { run() }
        button.visibility = View.VISIBLE
    }
}
