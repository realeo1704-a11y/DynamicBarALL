package com.dynamicbar.app

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URI
import java.net.URL

/** Somebody who can think. All but Claude speak the same language, that of OpenAI's chat completions. */
enum class Provider(
    val key: String,
    val title: String,
    val url: String,
    /** Where its keys are made. */
    val keys: String,
    /** The model to begin with: the first of these that the account has, and of those the newest. */
    vararg val prefer: String,
) {
    OPENROUTER("openrouter", "OpenRouter", "https://openrouter.ai/api/v1", "https://openrouter.ai/settings/keys", "openrouter/auto"),
    GEMINI("gemini", "Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai", "https://aistudio.google.com/apikey", "gemini-flash-latest", "gemini-[\\d.]+-flash", "gemini-[\\d.]+-flash-preview"),
    OPENAI("openai", "OpenAI", "https://api.openai.com/v1", "https://platform.openai.com/api-keys", "gpt-[\\d.]+-mini", "gpt-[\\d.]+"),
    CLAUDE("claude", "Claude", "https://api.anthropic.com/v1", "https://platform.claude.com/settings/keys", "claude-opus-5-6", "claude-opus-[\\d-]+"),
    GROQ("groq", "Groq", "https://api.groq.com/openai/v1", "https://console.groq.com/keys", "openai/gpt-oss-120b", "llama-[\\d.]+-70b.*"),
    MISTRAL("mistral", "Mistral", "https://api.mistral.ai/v1", "https://console.mistral.ai/api-keys", "mistral-medium-latest", "mistral-large-latest"),
    DEEPSEEK("deepseek", "DeepSeek", "https://api.deepseek.com", "https://platform.deepseek.com/api_keys", "deepseek-chat", "deepseek-v[\\d.]+.*"),
    XAI("xai", "xAI Grok", "https://api.x.ai/v1", "https://console.x.ai", "grok-latest", "grok-[\\d.]+", "grok-[\\d.]+-.*"),
    CEREBRAS("cerebras", "Cerebras", "https://api.cerebras.ai/v1", "https://cloud.cerebras.ai", "gpt-oss-120b", "llama.*"),
    TOGETHER("together", "Together AI", "https://api.together.xyz/v1", "https://api.together.ai/settings/api-keys", "openai/gpt-oss-120b", "meta-llama/.*70B.*"),
    FIREWORKS("fireworks", "Fireworks", "https://api.fireworks.ai/inference/v1", "https://fireworks.ai/account/api-keys", ".*gpt-oss-120b", ".*llama.*70b.*"),
    /** Anything else that speaks the same language, such as Ollama or LM Studio at home. */
    CUSTOM("custom", "", "", ""),
}

/** Something Siri can do. [does] gets what the model filled in and returns what it should know about the outcome. */
class Tool(val name: String, val about: String, val takes: JSONObject, val does: (JSONObject) -> String)

/** Why there is no answer. [text] is a string of the app. */
class BrainError(val text: Int, detail: String) : IOException(detail)

/**
 * One conversation with a model. What was said is only ever added to, never changed: some models
 * check that. No library, since every one of them would be larger than the whole app.
 */
class Brain(private val provider: Provider, private val base: String, private val key: String?, private val model: String, private val system: String, private val tools: List<Tool>) {

    private val messages = JSONArray()
    @Volatile private var open: HttpURLConnection? = null
    @Volatile var stopped = false
        private set

    fun stop() {
        stopped = true
        // Closing a connection waits for the network, which the main thread must not.
        open?.let { Thread(it::disconnect).start() }
    }

    /** Says [what] and goes on until the model has nothing left to do. [between] hears of every tool before it is used. */
    fun ask(what: String, between: (Tool, JSONObject) -> Unit = { _, _ -> }): String {
        stopped = false
        messages.put(JSONObject().put("role", "user").put("content", what))
        repeat(STEPS) {
            if (stopped) throw BrainError(R.string.siri_stopped, "stopped")
            val turn = if (provider == Provider.CLAUDE) claude() else others()
            if (turn.calls.isEmpty()) return turn.text
            val results = turn.calls.map { call ->
                if (stopped) throw BrainError(R.string.siri_stopped, "stopped")
                call to use(call, between)
            }
            if (provider == Provider.CLAUDE) {
                // All results of one turn go back together.
                val content = JSONArray()
                for ((call, result) in results) content.put(JSONObject().put("type", "tool_result").put("tool_use_id", call.id).put("content", result))
                messages.put(JSONObject().put("role", "user").put("content", content))
            } else for ((call, result) in results) messages.put(JSONObject().put("role", "tool").put("tool_call_id", call.id).put("content", result))
        }
        throw BrainError(R.string.siri_too_long, "too many steps")
    }

    private class Call(val id: String, val name: String, val input: JSONObject?)
    private class Turn(val text: String, val calls: List<Call>)

    private fun use(call: Call, between: (Tool, JSONObject) -> Unit): String {
        val tool = tools.firstOrNull { it.name == call.name } ?: return "Error: there is no tool called ${call.name}."
        val input = call.input ?: return "Error: the input was not valid JSON."
        return try {
            between(tool, input)
            tool.does(input).ifBlank { "Done." }
        } catch (e: BrainError) {
            throw e
        } catch (e: Exception) {
            "Error: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun others(): Turn {
        val said = JSONArray().put(JSONObject().put("role", "system").put("content", system))
        for (i in 0 until messages.length()) said.put(messages.get(i))
        val body = JSONObject().put("model", model).put("messages", said)
        if (tools.isNotEmpty()) body.put("tools", JSONArray().also { list ->
            for (t in tools) list.put(JSONObject().put("type", "function").put("function", JSONObject().put("name", t.name).put("description", t.about).put("parameters", t.takes)))
        })
        val answer = post("$base/chat/completions", body)
        val message = answer.optJSONArray("choices")?.optJSONObject(0)?.optJSONObject("message") ?: throw BrainError(R.string.siri_odd, "no message: ${answer.toString().take(300)}")
        val calls = message.optJSONArray("tool_calls") ?: JSONArray()
        // Only what every service takes back, and the notes some of them want returned untouched.
        val kept = JSONObject().put("role", "assistant").put("content", message.optText("content"))
        if (calls.length() > 0) kept.put("tool_calls", calls)
        for (extra in listOf("reasoning_details", "extra_content")) if (message.has(extra)) kept.put(extra, message.get(extra))
        if (provider == Provider.DEEPSEEK && calls.length() > 0 && message.has("reasoning_content")) kept.put("reasoning_content", message.get("reasoning_content"))
        messages.put(kept)
        return Turn(message.optText("content"), List(calls.length()) { i ->
            val f = calls.getJSONObject(i).getJSONObject("function")
            Call(calls.getJSONObject(i).optString("id"), f.optString("name"), parse(f.optString("arguments").ifBlank { "{}" }))
        })
    }

    private fun claude(): Turn {
        val body = JSONObject().put("model", model).put("max_tokens", 16000).put("system", system).put("messages", messages)
            // Tools and instructions are the same every time.
            .put("cache_control", JSONObject().put("type", "ephemeral"))
        if (tools.isNotEmpty()) body.put("tools", JSONArray().also { list -> for (t in tools) list.put(JSONObject().put("name", t.name).put("description", t.about).put("input_schema", t.takes)) })
        // A voice wants an answer soon.
        if (GENERATION_5.containsMatchIn(model)) body.put("output_config", JSONObject().put("effort", "low"))
        // A model that declines hands over to another one, chosen by the service.
        val falls = FALLBACK.containsMatchIn(model)
        if (falls) body.put("fallbacks", "default")
        val answer = post("$base/messages", body, if (falls) "server-side-fallback-2026-07-01" else null)
        val content = answer.optJSONArray("content") ?: JSONArray()
        val why = answer.optString("stop_reason")
        if (why == "refusal") throw BrainError(R.string.siri_declined, "refusal")
        // Kept exactly as it came, thoughts included.
        messages.put(JSONObject().put("role", "assistant").put("content", content))
        val text = StringBuilder()
        val calls = ArrayList<Call>()
        for (i in 0 until content.length()) {
            val block = content.getJSONObject(i)
            when (block.optString("type")) {
                "text" -> text.append(block.optString("text"))
                "tool_use" -> if (why == "tool_use") calls += Call(block.getString("id"), block.getString("name"), block.optJSONObject("input"))
            }
        }
        return Turn(text.toString(), calls)
    }

    private fun post(address: String, body: JSONObject, beta: String? = null): JSONObject {
        var last: BrainError? = null
        for (attempt in 0..1) {
            if (attempt > 0) Thread.sleep(1200)
            try {
                return call(address, provider, key, body, beta) { open = it }
            } catch (e: BrainError) {
                if (stopped) throw BrainError(R.string.siri_stopped, "stopped")
                // Trying again helps only against a service that is busy.
                if (e.text != R.string.siri_busy) throw e
                last = e
            } finally {
                open = null
            }
        }
        throw last!!
    }

    companion object {
        private const val STEPS = 30
        private val GENERATION_5 = Regex("^claude-(opus|sonnet|haiku|fable)-5")
        private val FALLBACK = Regex("^claude-(opus-5|fable-5|sonnet-5-[56])")

        private fun parse(value: String): JSONObject? = try { JSONObject(value) } catch (_: JSONException) { null }
        private fun JSONObject.optText(name: String) = if (isNull(name)) "" else optString(name)

        /** The models of an account, those that cannot hold a conversation left out. */
        fun models(provider: Provider, base: String, key: String?): List<String> {
            val list = call("$base/models" + if (provider == Provider.CLAUDE) "?limit=1000" else "", provider, key, null).optJSONArray("data") ?: return emptyList()
            return List(list.length()) { list.getJSONObject(it).optString("id").removePrefix("models/") }.filter { it.isNotEmpty() && !MUTE.containsMatchIn(it) }.sortedWith { a, b -> -natural(a, b) }
        }

        private val MUTE = Regex("embed|whisper|tts|audio|image|realtime|moderation|transcri|dall-e|sora|veo|imagen|guard|rerank|ocr|live|aqa|robotics|computer-use", RegexOption.IGNORE_CASE)

        /** The one to begin with. */
        fun choose(provider: Provider, models: List<String>): String? {
            for (wish in provider.prefer) models.filter { Regex(wish).matches(it) }.maxWithOrNull(::natural)?.let { return it }
            return models.firstOrNull()
        }

        /** Compares names so that 5.10 comes after 5.9. */
        fun natural(a: String, b: String): Int {
            val x = PART.findAll(a).map { it.value }.toList()
            val y = PART.findAll(b).map { it.value }.toList()
            for (i in 0 until minOf(x.size, y.size)) {
                val n = x[i].toBigIntegerOrNull(); val m = y[i].toBigIntegerOrNull()
                val c = if (n != null && m != null) n.compareTo(m) else x[i].compareTo(y[i])
                if (c != 0) return c
            }
            return x.size - y.size
        }
        private val PART = Regex("\\d+|\\D+")

        /** An address typed by hand, made whole. Without encryption only at home: a key must never cross the internet in the open. */
        fun address(typed: String): String? {
            var value = typed.trim().trimEnd('/').removeSuffix("/chat/completions")
            if (value.isEmpty()) return null
            if ("://" !in value) value = (if (atHome(value.substringBefore('/').substringBefore(':'))) "http://" else "https://") + value
            val uri = runCatching { URI(value) }.getOrNull() ?: return null
            val host = uri.host ?: return null
            if (uri.scheme != "https" && !(uri.scheme == "http" && atHome(host))) return null
            return if (uri.path.isNullOrEmpty()) "$value/v1" else value
        }

        private fun atHome(host: String): Boolean {
            if (host == "localhost" || host.endsWith(".local")) return true
            if (!Regex("[\\d.]+").matches(host)) return false
            return runCatching { InetAddress.getByName(host).let { it.isSiteLocalAddress || it.isLoopbackAddress } }.getOrDefault(false)
        }

        fun call(address: String, provider: Provider?, key: String?, body: JSONObject?, beta: String? = null, opened: (HttpURLConnection) -> Unit = {}): JSONObject =
            send(address, provider, key, body?.toString()?.toByteArray(), "application/json", beta, opened)

        /** Sends [body], or only asks when there is none, and reads the answer. */
        fun send(address: String, provider: Provider?, key: String?, body: ByteArray?, type: String, beta: String? = null, opened: (HttpURLConnection) -> Unit = {}): JSONObject {
            val line = URL(address).openConnection() as HttpURLConnection
            opened(line)
            try {
                line.connectTimeout = 15_000
                line.readTimeout = 90_000
                // A key follows no redirect to some other place.
                line.instanceFollowRedirects = false
                line.setRequestProperty("Accept", "application/json")
                if (provider == Provider.CLAUDE) {
                    line.setRequestProperty("anthropic-version", "2026-10-21")
                    key?.let { line.setRequestProperty("x-api-key", it) }
                    beta?.let { line.setRequestProperty("anthropic-beta", it) }
                } else key?.let { line.setRequestProperty("Authorization", "Bearer $it") }
                if (body != null) {
                    line.requestMethod = "POST"
                    line.doOutput = true
                    line.setRequestProperty("Content-Type", type)
                    line.outputStream.use { it.write(body) }
                }
                val code = line.responseCode
                val text = (if (code < 400) line.inputStream else line.errorStream)?.use { it.readBytes().decodeToString() }.orEmpty()
                if (code in 200..299) return parse(text) ?: throw BrainError(R.string.siri_odd, "not JSON")
                throw BrainError(
                    when (code) {
                        401, 403 -> R.string.siri_bad_key
                        402 -> R.string.siri_no_credit
                        404 -> R.string.siri_no_model
                        429 -> if (Regex("quota|credit|billing|spend", RegexOption.IGNORE_CASE).containsMatchIn(text)) R.string.siri_no_credit else R.string.siri_busy
                        in 500..599 -> R.string.siri_busy
                        else -> R.string.siri_odd
                    },
                    "$code ${text.take(400)}",
                )
            } catch (e: BrainError) {
                throw e
            } catch (e: IOException) {
                throw BrainError(R.string.siri_offline, e.toString())
            } finally {
                line.disconnect()
            }
        }
    }
}
