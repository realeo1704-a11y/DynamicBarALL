package com.dynamicbar.app

import android.util.Base64
import org.json.JSONObject
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URLDecoder
import java.security.MessageDigest
import java.security.SecureRandom
import kotlin.concurrent.thread

/**
 * Signing in to OpenRouter in the browser, so that nobody has to copy a key. The browser comes
 * back to a door this phone opens to itself alone, for ten minutes. The code it brings is worth
 * nothing without the secret that never leaves the app.
 */
object SignIn {

    private var door: ServerSocket? = null

    /** The address to open in the browser. [done] gets the key, or null; not on the main thread. */
    fun begin(done: (String?) -> Unit): String? {
        runCatching { door?.close() }
        val secret = random()
        val path = random().take(20)
        val socket = runCatching { ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")) }.getOrNull() ?: return null
        socket.soTimeout = 10 * 60_000
        door = socket
        thread {
            val code = runCatching { wait(socket, path) }.getOrNull()
            val replaced = door !== socket
            runCatching { socket.close() }
            if (replaced) return@thread
            done(code?.let { runCatching { exchange(it, secret) }.getOrNull() })
        }
        return address(socket.localPort, path, secret)
    }

    fun address(port: Int, path: String, secret: String): String {
        fun q(value: String) = java.net.URLEncoder.encode(value, "UTF-8")
        return "https://openrouter.ai/auth?callback_url=${q("http://localhost:$port/$path")}&code_challenge=${challenge(secret)}&code_challenge_method=S256"
    }

    /** What may be known of the secret before the code is used. */
    fun challenge(secret: String): String = Base64.encodeToString(MessageDigest.getInstance("SHA-256").digest(secret.toByteArray()), Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    /** Lets browsers in until one brings a code to the right [path]. */
    fun wait(socket: ServerSocket, path: String): String? {
        while (true) socket.accept().use { guest ->
            guest.soTimeout = 5000
            val line = runCatching { guest.getInputStream().bufferedReader().readLine() }.getOrNull().orEmpty()
            val asked = line.split(' ').getOrNull(1).orEmpty()
            val right = asked.substringBefore('?') == "/$path"
            val fields = asked.substringAfter('?', "").split('&').associate { it.substringBefore('=') to runCatching { URLDecoder.decode(it.substringAfter('=', ""), "UTF-8") }.getOrDefault("") }
            val page = if (right) "<!doctype html><meta name=viewport content='width=device-width'><title>Dynamic Bar</title><body style='font:20px system-ui;text-align:center;padding-top:30vh'><a style='background:#00668b;color:#fff;padding:16px 28px;border-radius:30px;text-decoration:none' href='dynamicbar://siri'>Dynamic Bar</a><script>location.href='dynamicbar://siri'</script>" else ""
            runCatching {
                guest.getOutputStream().apply {
                    write("HTTP/1.1 ${if (right) "200 OK" else "404 Not Found"}\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: ${page.toByteArray().size}\r\nConnection: close\r\n\r\n$page".toByteArray())
                    flush()
                }
            }
            if (right) return fields["code"]?.takeIf { it.isNotEmpty() }
        }
    }

    private fun exchange(code: String, secret: String): String? =
        Brain.call("${Provider.OPENROUTER.url}/auth/keys", null, null, JSONObject().put("code", code).put("code_verifier", secret).put("code_challenge_method", "S256")).optString("key").takeIf { it.isNotEmpty() }

    private fun random(): String = ByteArray(48).also(SecureRandom()::nextBytes).let { Base64.encodeToString(it, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP) }
}
