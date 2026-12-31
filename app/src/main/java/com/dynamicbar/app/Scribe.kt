package com.dynamicbar.app

import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

/** Has the AI service write down a recording. Only for phones whose own speech recognition does not work. */
class Scribe private constructor(private val mind: Mind, private val locale: Locale, private val model: String?) {

    fun write(wave: FloatArray): String = (if (model != null) upload(wave) else ask(wave)).trim()

    /** OpenAI, Groq and Mistral take a file. */
    private fun upload(wave: FloatArray): String {
        val mark = "dynamicbar${wave.size}x${System.nanoTime()}"
        val out = ByteArrayOutputStream()
        fun text(value: String) = out.write(value.toByteArray())
        for ((name, value) in listOf("model" to model!!, "language" to locale.language)) text("--$mark\r\nContent-Disposition: form-data; name=\"$name\"\r\n\r\n$value\r\n")
        text("--$mark\r\nContent-Disposition: form-data; name=\"file\"; filename=\"speech.wav\"\r\nContent-Type: audio/wav\r\n\r\n")
        out.write(file(wave))
        text("\r\n--$mark--\r\n")
        return Brain.send("${mind.base}/audio/transcriptions", mind.provider, mind.key, out.toByteArray(), "multipart/form-data; boundary=$mark").optString("text")
    }

    /** Gemini listens as part of a conversation, and OpenRouter hands it on to one that does. */
    private fun ask(wave: FloatArray): String {
        val content = JSONArray()
            .put(JSONObject().put("type", "text").put("text", "Write down exactly what is said in this recording, in ${locale.getDisplayLanguage(Locale.ENGLISH)}. Answer with those words only."))
            .put(JSONObject().put("type", "input_audio").put("input_audio", JSONObject().put("data", Base64.encodeToString(file(wave), Base64.NO_WRAP)).put("format", "wav")))
        val body = JSONObject().put("model", if (mind.provider == Provider.OPENROUTER) listener() else mind.model).put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        return Brain.call("${mind.base}/chat/completions", mind.provider, mind.key, body).optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message")?.optString("content").orEmpty()
    }

    /** A model of OpenRouter that can hear. */
    private fun listener(): String {
        val list = Brain.call("${mind.base}/models", mind.provider, mind.key, null).optJSONArray("data") ?: return mind.model
        val hears = List(list.length()) { list.getJSONObject(it) }.filter { "audio" in it.optJSONObject("architecture")?.optJSONArray("input_modalities")?.toString().orEmpty() }.map { it.getString("id") }
        return hears.filter { Regex("google/gemini-[\\d.]+-flash").matches(it) }.maxWithOrNull(Brain::natural) ?: hears.firstOrNull { "gemini" in it } ?: hears.firstOrNull() ?: mind.model
    }

    companion object {
        /** Null for services that cannot hear. */
        fun of(mind: Mind, locale: Locale): Scribe? = when (mind.provider) {
            Provider.OPENAI -> Scribe(mind, locale, "gpt-4o-mini-transcribe")
            Provider.GROQ -> Scribe(mind, locale, "whisper-large-v3-turbo")
            Provider.MISTRAL -> Scribe(mind, locale, "voxtral-mini-latest")
            Provider.GEMINI, Provider.OPENROUTER -> Scribe(mind, locale, null)
            else -> null
        }

        /** [wave] as a WAV file. */
        fun file(wave: FloatArray): ByteArray {
            val b = ByteBuffer.allocate(44 + wave.size * 2).order(ByteOrder.LITTLE_ENDIAN)
            b.put("RIFF".toByteArray()).putInt(36 + wave.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(Sound.RATE).putInt(Sound.RATE * 2).putShort(2).putShort(16).put("data".toByteArray()).putInt(wave.size * 2)
            for (v in wave) b.putShort((v * 32767).toInt().coerceIn(-32768, 32767).toShort())
            return b.array()
        }
    }
}

/** Records one request: from the first word until it has been quiet for a moment. */
class OwnEars(private val level: (Float) -> Unit, private val heard: (FloatArray?) -> Unit) {
    private val catcher = Catcher(pause = 90, most = 1500)
    private var pieces = 0
    private var over = false

    private val microphone = Microphone { piece ->
        if (!over) {
            var e = 0f
            for (v in piece) e += v * v
            level((sqrt(e / piece.size) * 9f).coerceIn(0f, 1f))
            val wave = catcher.hear(piece)
            if (wave != null || ++pieces > 160 || (pieces > 70 && !catcher.speaking)) { over = true; heard(wave ?: catcher.rest()) }
        }
    }

    fun start() = microphone.start()
    fun stop() { over = true; microphone.stop() }
}
