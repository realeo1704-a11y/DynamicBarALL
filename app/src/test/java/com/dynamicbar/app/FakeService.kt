package com.dynamicbar.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.util.concurrent.ConcurrentLinkedDeque
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread

/** An AI service on this computer that gives prepared [answers] one after the other and remembers what it was [asked]. */
class FakeService : AutoCloseable {
    class Asked(val path: String, val headers: Map<String, String>, val body: JSONObject, val raw: ByteArray)

    val asked = CopyOnWriteArrayList<Asked>()
    val answers = ConcurrentLinkedDeque<Pair<Int, String>>()
    private val door = ServerSocket(0, 10, InetAddress.getByName("127.0.0.1"))
    val base = "http://127.0.0.1:${door.localPort}/v1"

    init {
        thread(isDaemon = true) {
            while (true) (runCatching { door.accept() }.getOrNull() ?: break).use { guest ->
                val input = guest.getInputStream()
                fun line() = buildString { while (true) { val c = input.read(); if (c < 0 || c == 10) break; if (c != 13) append(c.toChar()) } }
                val path = line().split(' ').getOrNull(1) ?: return@use
                val headers = generateSequence { line().ifEmpty { null } }.associate { it.substringBefore(':').lowercase() to it.substringAfter(':').trim() }
                val raw = input.readNBytes(headers["content-length"]?.toInt() ?: 0)
                asked += Asked(path, headers, JSONObject(raw.decodeToString().takeIf { it.startsWith("{") } ?: "{}"), raw)
                val (code, text) = answers.pollFirst() ?: (500 to "{}")
                runCatching { guest.getOutputStream().run { write("HTTP/1.1 $code X\r\nContent-Length: ${text.toByteArray().size}\r\nConnection: close\r\n\r\n$text".toByteArray()); flush() } }
            }
        }
    }

    /** Has the model say [text]. */
    fun says(text: String) { answers += 200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("content", text)))).toString() }

    /** Has the model use [tool]. */
    fun uses(tool: String, vararg input: Pair<String, Any>) {
        val call = JSONObject().put("id", "c${answers.size}").put("type", "function").put("function", JSONObject().put("name", tool).put("arguments", JSONObject(input.toMap()).toString()))
        answers += 200 to JSONObject().put("choices", JSONArray().put(JSONObject().put("message", JSONObject().put("tool_calls", JSONArray().put(call))))).toString()
    }

    /** What the last tool told the model in request number [n]. */
    fun told(n: Int): String = asked[n].body.getJSONArray("messages").let { it.getJSONObject(it.length() - 1).getString("content") }

    override fun close() = door.close()
}
