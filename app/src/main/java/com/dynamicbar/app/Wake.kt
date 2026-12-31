package com.dynamicbar.app

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.util.Base64
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Sound as a row of short moments, each described by the shape of its spectrum, the way speech
 * recognisers have looked at it for decades. Everything here is plain arithmetic on the phone; no
 * sound is kept or sent.
 */
object Sound {
    const val RATE = 16_000
    const val HOP = 160
    const val FRAME = 400
    private const val SIZE = 512
    const val BANDS = 28

    private val window = FloatArray(FRAME) { (0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
    private fun mel(f: Double) = 1127 * ln(1 + f / 700)
    private val centres = DoubleArray(BANDS + 2) { i ->
        val m = mel(100.0) + (mel(7200.0) - mel(100.0)) * i / (BANDS + 1)
        700 * (exp(m / 1127) - 1) * SIZE / RATE
    }
    /** How strong each band of the ear is in one moment of [wave] beginning at [at], as logarithms. */
    fun bands(wave: FloatArray, at: Int): FloatArray {
        val re = FloatArray(SIZE)
        val im = FloatArray(SIZE)
        for (i in 0 until FRAME) {
            val before = if (at + i > 0) wave[at + i - 1] else wave[0]
            re[i] = (wave[at + i] - 0.97f * before) * window[i]
        }
        fourier(re, im)
        return FloatArray(BANDS) { b ->
            val l = centres[b]; val c = centres[b + 1]; val r = centres[b + 2]
            var sum = 0.0
            for (k in max(1, l.toInt())..min(SIZE / 2, r.toInt() + 1)) {
                val w = if (k <= c) (k - l) / (c - l) else (r - k) / (r - c)
                if (w > 0) sum += w * (re[k] * re[k] + im[k] * im[k])
            }
            ln(sum + 1e-6).toFloat()
        }
    }

    fun loudness(bands: FloatArray): Float { var s = 0f; for (v in bands) s += v; return s / BANDS }

    private fun fourier(re: FloatArray, im: FloatArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j xor bit
            if (i < j) { val t = re[i]; re[i] = re[j]; re[j] = t; val u = im[i]; im[i] = im[j]; im[j] = u }
        }
        var len = 2
        while (len <= n) {
            val a = -2 * PI / len
            for (k in 0 until len / 2) {
                val wr = cos(a * k).toFloat(); val wi = sin(a * k).toFloat()
                var i = k
                while (i < n) {
                    val h = i + len / 2
                    val xr = re[h] * wr - im[h] * wi; val xi = re[h] * wi + im[h] * wr
                    re[h] = re[i] - xr; im[h] = im[i] - xi
                    re[i] += xr; im[i] += xi
                    i += len
                }
            }
            len = len shl 1
        }
    }

}

/**
 * A small net that turns a stretch of speech into 256 numbers. There are two: with [WHAT] they lie
 * close together when the same words were said, with [WHO] when the same person spoke. Both learned
 * that from the Speech Commands recordings of Google (CC BY 4.0), two thousand people saying
 * single words. They have never heard "Hey Siri", nor do they need to: the owner says it a few
 * times, and they compare.
 */
class Likeness private constructor(private val file: String, private val evenBands: Boolean) {

    private class Layer(val kind: Int, val width: Int, val stride: Int, val from: Int, val to: Int, val weights: FloatArray, val shift: FloatArray)

    private val layers: List<Layer> by lazy {
        val data = ByteBuffer.wrap(Likeness::class.java.getResourceAsStream(file)!!.use { it.readBytes() })
        List(data.getInt()) {
            val kind = data.getInt(); val width = data.getInt(); val stride = data.getInt(); val from = data.getInt(); val to = data.getInt()
            fun numbers(n: Int): FloatArray { val scale = data.getFloat(); return FloatArray(n) { data.getShort() * scale } }
            Layer(kind, width, stride, from, to, numbers(if (kind == EACH) width * from else width * from * to), numbers(to))
        }
    }

    /** The numbers of [count] moments of [frames] beginning with [start]. */
    fun of(frames: List<FloatArray>, start: Int = 0, count: Int = frames.size): FloatArray {
        // Whatever its length, it becomes 64 moments.
        var x = FloatArray(MOMENTS * Sound.BANDS)
        for (t in 0 until MOMENTS) {
            val at = t * (count - 1f) / (MOMENTS - 1)
            val i = min(at.toInt(), max(0, count - 2))
            val f = at - i
            val a = frames[start + i]; val b = frames[start + min(i + 1, count - 1)]
            for (k in 0 until Sound.BANDS) x[t * Sound.BANDS + k] = a[k] * (1 - f) + b[k] * f
        }
        // For the words the colour of voice and room is taken out of every band, for the person only the loudness.
        if (evenBands) for (k in 0 until Sound.BANDS) { var m = 0f; for (t in 0 until MOMENTS) m += x[t * Sound.BANDS + k]; m /= MOMENTS; for (t in 0 until MOMENTS) x[t * Sound.BANDS + k] -= m }
        else { val m = x.average().toFloat(); for (i in x.indices) x[i] -= m }
        var v = 0.0
        for (n in x) v += n * n
        val scale = 1 / (sqrt(v / x.size).toFloat() + 1e-3f)
        for (i in x.indices) x[i] *= scale

        var n = MOMENTS
        var before = x
        for ((at, layer) in layers.withIndex()) {
            if (layer.kind == EACH) before = x
            val y = run(layer, x, n)
            n = (n + layer.stride - 1) / layer.stride
            val inner = layer.kind == EACH
            val last = at == layers.size - 1
            // A block that keeps its size adds what it began with.
            if (layer.kind == MIX && !last && at > 0 && layers[at - 1].stride == 1 && layer.from == layer.to) for (i in y.indices) y[i] += before[i]
            if (!last || inner) for (i in y.indices) if (y[i] < 0) y[i] = 0f
            x = y
        }
        var s = 0f
        for (q in x) s += q * q
        s = 1 / sqrt(s + 1e-12f)
        return FloatArray(x.size) { x[it] * s }
    }

    private fun run(l: Layer, x: FloatArray, n: Int): FloatArray {
        val out = (n + l.stride - 1) / l.stride
        val lead = max(0, (out - 1) * l.stride + l.width - n) / 2
        val y = FloatArray(out * l.to)
        for (t in 0 until out) {
            val row = t * l.to
            for (o in 0 until l.to) y[row + o] = l.shift[o]
            for (k in 0 until l.width) {
                val s = t * l.stride - lead + k
                if (s < 0 || s >= n) continue
                val input = s * l.from
                if (l.kind == EACH) for (c in 0 until l.from) y[row + c] += x[input + c] * l.weights[k * l.from + c]
                else for (c in 0 until l.from) {
                    val v = x[input + c]
                    if (v == 0f) continue
                    val w = (k * l.from + c) * l.to
                    for (o in 0 until l.to) y[row + o] += v * l.weights[w + o]
                }
            }
        }
        return y
    }

    companion object {
        const val SIZE = 256
        private const val MOMENTS = 64
        /** Kinds of layers: every channel for itself, or all together. */
        private const val EACH = 1
        private const val MIX = 0

        val WHAT = Likeness("/words.net", evenBands = true)
        val WHO = Likeness("/voice.net", evenBands = false)

        /** 1 for the same, around 0 for nothing in common. */
        fun between(a: FloatArray, b: FloatArray): Float { var s = 0f; for (i in a.indices) s += a[i] * b[i]; return s }

        /** What lies in the middle of [all]. */
        fun middle(all: List<FloatArray>): FloatArray {
            val m = FloatArray(SIZE)
            for (a in all) for (i in m.indices) m[i] += a[i]
            val scale = 1 / sqrt(between(m, m) + 1e-12f)
            return FloatArray(SIZE) { m[it] * scale }
        }
    }
}

/** Tells speech from the room. A microphone that has only just been switched on gives nothing at all for a moment: that is not the room. */
class Room {
    private val last = FloatArray(250)
    private val sorted = FloatArray(250)
    private var count = 0
    private var floor = 0f
    /** How loud it is, slightly smoothed, above the room. */
    var above = 0f
        private set
    private var smooth = Float.NaN

    fun speaks(bands: FloatArray): Boolean {
        val loud = Sound.loudness(bands)
        if (loud < DEAD) { above = 0f; return false }
        smooth = if (smooth.isNaN()) loud else smooth * 0.5f + loud * 0.5f
        last[count++ % last.size] = loud
        if (count < 25 || count % 5 == 0) {
            val n = min(count, last.size)
            last.copyInto(sorted, 0, 0, n)
            sorted.sort(0, n)
            floor = sorted[n / 5]
        }
        above = smooth - floor
        return above > STEP
    }

    private companion object {
        const val DEAD = -13.2f
        const val STEP = 0.9f
    }
}

/** One time the phrase was said: how long, what it is like, and what the voice is like. */
class Saying(val length: Int, val words: FloatArray, val voice: FloatArray) {

    companion object {
        /** Cuts silence off both ends of [wave] and describes the rest, or null if there is too little or too much. */
        fun of(wave: FloatArray, most: Int = 190): Saying? {
            val (all, a, b) = trim(wave) ?: return null
            if (b - a !in 26..most) return null
            return of(all, a, b - a)
        }

        /** Everything in [wave], and where speech begins and ends in it. */
        fun trim(wave: FloatArray): Triple<List<FloatArray>, Int, Int>? {
            val count = (wave.size - Sound.FRAME) / Sound.HOP + 1
            if (count < 20) return null
            val all = List(count) { Sound.bands(wave, it * Sound.HOP) }
            val loud = all.map(Sound::loudness)
            val sorted = loud.sorted()
            val floor = sorted[count / 10]
            val top = sorted[(count * 0.94f).toInt().coerceAtMost(count - 1)]
            if (top - floor < 0.8f) return null
            val edge = floor + (top - floor) * 0.38f
            return Triple(all, max(0, loud.indexOfFirst { it > edge } - 3), min(count, loud.indexOfLast { it > edge } + 4))
        }

        fun of(frames: List<FloatArray>, start: Int, count: Int) = Saying(count, Likeness.WHAT.of(frames, start, count), Likeness.WHO.of(frames, start, count))
    }
}

/** Somebody's way of saying the phrase, learned from a few times. */
class VoicePrint(val sayings: List<Saying>) {

    /** Lengths between which the phrase was said. */
    private val short = sayings.minOf { it.length }
    private val long = sayings.maxOf { it.length }

    private fun others(i: Int) = sayings.filterIndexed { j, _ -> j != i }

    /** How alike the owner's own sayings are: whoever speaks evenly gets a stricter ear. */
    private val even = if (sayings.size < 2) 0.9f else sayings.indices.map { alike(others(it), sayings[it].words) }.average().toFloat()
    val limit = (even - WORDS_SLACK).coerceIn(WORDS_LEAST, WORDS_MOST)

    private val owner = Likeness.middle(sayings.map { it.voice })
    private val steady = if (sayings.size < 2) 0.8f else sayings.indices.map { i -> Likeness.between(Likeness.middle(others(i).map { it.voice }), sayings[i].voice) }.average().toFloat()
    val ownLimit = (steady - VOICE_SLACK).coerceIn(VOICE_LEAST, VOICE_MOST)

    private fun alike(those: List<Saying>, words: FloatArray) = those.map { Likeness.between(it.words, words) }.sortedDescending().take(2).average().toFloat()

    /** [phrase] is how alike the words were, [voice] how alike the person. */
    class Match(val phrase: Float, val limit: Float, val voice: Float, val ownLimit: Float, val start: Int, val length: Int) {
        val said get() = phrase >= limit
        val own get() = voice >= ownLimit
        val fits get() = said && own
    }

    /**
     * Looks for the phrase at the beginning of speech that starts at moment [from] of [frames].
     * What follows it in the same breath does not matter.
     */
    fun find(frames: List<FloatArray>, from: Int): Match? {
        var best = -1f
        var at = 0
        var length = 0
        for (start in intArrayOf(from - 7, from - 3, from + 1, from + 6)) {
            if (start < 0) continue
            var n = (short * 0.8f).toInt()
            while (n <= long * 1.25f && start + n <= frames.size) {
                val q = alike(sayings, Likeness.WHAT.of(frames, start, n))
                if (q > best) { best = q; at = start; length = n }
                n += max(3, n / 14)
            }
        }
        if (best < 0) return null
        return Match(best, limit, Likeness.between(owner, Likeness.WHO.of(frames, at, length)), ownLimit, at, length)
    }

    /**
     * The phrase out of a longer sentence that begins with it. Said in one breath with a request it
     * sounds different, so it is learned that way too.
     */
    fun cut(wave: FloatArray): Saying? {
        val (frames, from) = Saying.trim(wave) ?: return null
        val found = find(frames, from + 3)?.takeIf { it.phrase > STRANGE } ?: return null
        return Saying.of(frames, found.start, found.length)
    }

    /** How many moments have to have passed before [find] can tell. */
    val patience get() = (long * 1.25f).toInt() + 8

    fun pack(): String {
        val b = ByteBuffer.allocate(8 + sayings.size * (4 + 8 * Likeness.SIZE)).putInt(VERSION).putInt(sayings.size)
        for (s in sayings) { b.putInt(s.length); s.words.forEach(b::putFloat); s.voice.forEach(b::putFloat) }
        return Base64.encodeToString(b.array(), Base64.NO_WRAP)
    }

    companion object {
        /** How many times the phrase is asked for alone, and how many times in all. */
        const val ALONE = 3
        const val TIMES = 5
        private const val VERSION = 2

        /** Less alike than this it cannot be the same words. */
        const val STRANGE = 0.55f
        private const val WORDS_SLACK = 0.12f
        private const val WORDS_LEAST = 0.77f
        private const val WORDS_MOST = 0.84f
        private const val VOICE_SLACK = 0.15f
        private const val VOICE_LEAST = 0.60f
        private const val VOICE_MOST = 0.72f

        fun unpack(kept: String): VoicePrint? = runCatching {
            val b = ByteBuffer.wrap(Base64.decode(kept, Base64.NO_WRAP))
            check(b.getInt() == VERSION)
            VoicePrint(List(b.getInt()) { Saying(b.getInt(), words = FloatArray(Likeness.SIZE) { b.getFloat() }, voice = FloatArray(Likeness.SIZE) { b.getFloat() }) })
        }.getOrNull()
    }
}

/** Holds the last seconds of sound, finds where words may begin, and looks for the phrase there. */
class Lookout(private val print: VoicePrint) {
    private var wave = FloatArray(0)
    private val frames = ArrayList<FloatArray>()
    private val room = Room()
    private val heights = ArrayDeque<Float>()
    /** Where words may have begun, to be looked at once enough has followed. */
    private val starts = ArrayDeque<Int>()
    private var since = 100
    /** The best that was found so far, for the tests. */
    var last: VoicePrint.Match? = null
        private set

    /** Takes the next piece of sound; true if the phrase has just been said. */
    fun hear(piece: FloatArray): Boolean {
        wave += piece
        var found = false
        while (frames.size * Sound.HOP + Sound.FRAME <= wave.size) {
            val f = Sound.bands(wave, frames.size * Sound.HOP)
            frames += f
            val speaks = room.speaks(f)
            // A word begins where it gets louder, after silence or in the middle of talk.
            val low = heights.minOrNull() ?: 0f
            heights += room.above
            if (heights.size > 14) heights.removeFirst()
            since++
            if (speaks && since > 14 && room.above - low > RISE) { starts += frames.size - 1; since = 0 }
            while (starts.isNotEmpty() && frames.size - starts.first() >= print.patience) {
                val m = print.find(frames, starts.removeFirst()) ?: continue
                if (last.let { it == null || m.phrase > it.phrase }) last = m
                if (m.fits) { found = true; starts.clear() }
            }
        }
        val keep = (starts.firstOrNull() ?: frames.size) - 60
        if (keep > 200) {
            frames.subList(0, keep).clear()
            wave = wave.copyOfRange(keep * Sound.HOP, wave.size)
            for (i in starts.indices) starts[i] -= keep
        }
        return found
    }

    private companion object { const val RISE = 0.8f }
}

/** Cuts single sayings out of the sound of a microphone: one ends after [pause] moments of silence and may have [most] moments. */
class Catcher(private val pause: Int = 45, private val most: Int = 420) {
    private var wave = FloatArray(0)
    private var seen = 0
    private val room = Room()
    private var quiet = 0
    private var onset = -1

    /** Whether a saying is under way. */
    val speaking get() = onset >= 0

    /** The sound of a saying once it is over. */
    fun hear(piece: FloatArray): FloatArray? {
        wave += piece
        while (seen * Sound.HOP + Sound.FRAME <= wave.size) {
            val speaks = room.speaks(Sound.bands(wave, seen * Sound.HOP))
            seen++
            if (speaks) { if (onset < 0) onset = seen - 1; quiet = 0 } else quiet++
            if (onset >= 0 && (quiet > pause || seen - onset > most + pause)) {
                val length = seen - quiet - onset
                val cut = rest()
                onset = -1
                drop(seen - 30)
                // A click is no word.
                if (length >= 22) return cut
            } else if (onset < 0 && seen > 300) drop(seen - 60)
        }
        return null
    }

    /** What there is of a saying that is not over yet. */
    fun rest(): FloatArray? = if (onset < 0) null else wave.copyOfRange(max(0, onset - 25) * Sound.HOP, min(wave.size, (seen - quiet + 20) * Sound.HOP + Sound.FRAME))

    private fun drop(count: Int) {
        val n = count.coerceIn(0, seen)
        wave = wave.copyOfRange(n * Sound.HOP, wave.size)
        seen -= n
    }
}

/** The microphone, a tenth of a second at a time, on a thread of its own. */
class Microphone(private val take: (FloatArray) -> Unit) {
    @Volatile private var on = false
    private var thread: Thread? = null
    private var source: AudioRecord? = null

    /** Tells this microphone from those of other apps. */
    val session get() = source?.audioSessionId

    /** False when the phone does not let it listen. */
    @SuppressLint("MissingPermission") // Whoever starts it has asked.
    fun start(): Boolean {
        if (on) return true
        val size = max(AudioRecord.getMinBufferSize(Sound.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT), Sound.RATE)
        val record = runCatching { AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Sound.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size) }.getOrNull() ?: return false
        if (record.state != AudioRecord.STATE_INITIALIZED || runCatching { record.startRecording() }.isFailure) { record.release(); return false }
        on = true
        source = record
        thread = Thread({
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            val raw = ShortArray(Sound.RATE / 10)
            try {
                while (on) {
                    val n = record.read(raw, 0, raw.size)
                    if (n < 0) break
                    if (n > 0 && on) take(FloatArray(n) { raw[it] / 32768f })
                }
            } finally {
                runCatching { record.stop() }
                record.release()
            }
        }, "Microphone").also(Thread::start)
        return true
    }

    /** Returns once the microphone is free for somebody else. */
    fun stop() {
        on = false
        // Wakes the thread, which would otherwise wait for the next piece.
        runCatching { source?.stop() }
        thread?.join(400)
        thread = null
        source = null
    }
}

/** Waits for the phrase while the screen is on. */
class Wake(context: Context, private val called: () -> Unit) {
    private val store = context.getSharedPreferences(FILE, Context.MODE_PRIVATE)
    private val main = Handler(Looper.getMainLooper())
    private var microphone: Microphone? = null

    val session get() = microphone?.session

    fun start(): Boolean {
        if (microphone != null) return true
        val lookout = Lookout(load(store) ?: return false)
        val mine = arrayOfNulls<Microphone>(1)
        val next = Microphone { piece -> if (lookout.hear(piece)) main.post { if (microphone != null && microphone === mine[0]) called() } }
        mine[0] = next
        if (!next.start()) return false
        microphone = next
        return true
    }

    fun stop() { microphone?.stop(); microphone = null }

    companion object {
        /** Out of the backups, like the keys. */
        private const val FILE = "voice"
        private const val PRINT = "print2"

        private fun load(store: android.content.SharedPreferences) = store.getString(PRINT, null)?.let(VoicePrint::unpack)
        fun knows(context: Context) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).contains(PRINT)
        fun learn(context: Context, print: VoicePrint?) = context.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().apply { if (print == null) remove(PRINT) else putString(PRINT, print.pack()) }.apply()
    }
}
