package com.dynamicbar.app

import android.app.Application
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlin.math.PI
import kotlin.math.sin

/** What Siri says to the services, what it understands, and what it never does without asking. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SiriTest {

    private val service = FakeService()
    private val asked get() = service.asked
    private val answers get() = service.answers
    private val base get() = service.base

    @After fun stop() = service.close()

    private val used = ArrayList<String>()
    private val tool = Tool("search", "Searches", JSONObject().put("type", "object").put("properties", JSONObject())) { used += it.optString("query"); "found ${it.optString("query")}" }

    // region Services

    @Test fun `any service that speaks like OpenAI runs a tool and answers`() {
        answers += 200 to """{"choices":[{"message":{"role":"assistant","content":null,"extra_content":{"google":{"sign":"x"}},"tool_calls":[{"id":"c1","type":"function","extra_content":{"k":1},"function":{"name":"search","arguments":"{\"query\":\"cats\"}"}}]}}]}"""
        answers += 200 to """{"choices":[{"message":{"role":"assistant","content":"Here they are."}}]}"""
        val seen = ArrayList<String>()
        val brain = Brain(Provider.GEMINI, base, "secret", "m", "be brief", listOf(tool))
        assertEquals("Here they are.", brain.ask("find cats") { t, input -> seen += t.name + input.optString("query") })
        assertEquals(listOf("cats"), used)
        assertEquals(listOf("searchcats"), seen)
        assertEquals("/v1/chat/completions", asked[0].path)
        assertEquals("Bearer secret", asked[0].headers["authorization"])
        val first = asked[0].body.getJSONArray("messages")
        assertEquals(listOf("system", "user"), List(first.length()) { first.getJSONObject(it).getString("role") })
        val second = asked[1].body.getJSONArray("messages")
        assertEquals(listOf("system", "user", "assistant", "tool"), List(second.length()) { second.getJSONObject(it).getString("role") })
        assertEquals("c1", second.getJSONObject(3).getString("tool_call_id"))
        assertEquals("found cats", second.getJSONObject(3).getString("content"))
        // Notes a service wants back untouched.
        assertEquals("x", second.getJSONObject(2).getJSONObject("extra_content").getJSONObject("google").getString("sign"))
        assertEquals(1, second.getJSONObject(2).getJSONArray("tool_calls").getJSONObject(0).getJSONObject("extra_content").getInt("k"))
    }

    @Test fun `Claude gets its own format, all results together and its thoughts back`() {
        answers += 200 to """{"stop_reason":"tool_use","content":[{"type":"thinking","thinking":"","signature":"s"},{"type":"tool_use","id":"t1","name":"search","input":{"query":"a"}},{"type":"tool_use","id":"t2","name":"search","input":{"query":"b"}}]}"""
        answers += 200 to """{"stop_reason":"end_turn","content":[{"type":"text","text":"Done."}]}"""
        assertEquals("Done.", Brain(Provider.CLAUDE, base, "secret", "claude-opus-5-6", "be brief", listOf(tool)).ask("go"))
        assertEquals("/v1/messages", asked[0].path)
        assertEquals("secret", asked[0].headers["x-api-key"])
        assertNull(asked[0].headers["authorization"])
        assertNotNull(asked[0].headers["anthropic-version"])
        assertEquals("low", asked[0].body.getJSONObject("output_config").getString("effort"))
        assertFalse(asked[0].body.has("temperature"))
        val second = asked[1].body.getJSONArray("messages")
        assertEquals(3, second.length())
        assertEquals("s", second.getJSONObject(1).getJSONArray("content").getJSONObject(0).getString("signature"))
        val results = second.getJSONObject(2).getJSONArray("content")
        assertEquals(listOf("t1", "t2"), List(results.length()) { results.getJSONObject(it).getString("tool_use_id") })
    }

    @Test fun `what goes wrong is told in words the user can do something with`() {
        fun trouble(vararg with: Pair<Int, String>): Int {
            answers.clear(); answers += with
            return try { Brain(Provider.OPENAI, base, "k", "m", "", emptyList()).ask("hi"); 0 } catch (e: BrainError) { e.text }
        }
        assertEquals(R.string.siri_bad_key, trouble(401 to "{}"))
        assertEquals(R.string.siri_no_credit, trouble(402 to "{}"))
        assertEquals(R.string.siri_no_credit, trouble(429 to """{"error":{"code":"insufficient_quota"}}"""))
        assertEquals(R.string.siri_no_model, trouble(404 to "{}"))
        assertEquals(R.string.siri_busy, trouble(529 to "{}", 529 to "{}"))
        assertEquals(R.string.siri_odd, trouble(200 to "hello"))
        // Busy once is no reason to give up.
        assertEquals(0, trouble(503 to "{}", 200 to """{"choices":[{"message":{"content":"ok"}}]}"""))
        val closed = ServerSocket(0).use { it.localPort }
        try { Brain(Provider.OPENAI, "http://127.0.0.1:$closed", "k", "m", "", emptyList()).ask("hi"); fail() } catch (e: BrainError) { assertEquals(R.string.siri_offline, e.text) }
    }

    @Test fun `a tool that fails or does not exist is reported to the model, not to the user`() {
        answers += 200 to """{"choices":[{"message":{"tool_calls":[{"id":"1","function":{"name":"nothing","arguments":"{}"}},{"id":"2","function":{"name":"bad","arguments":"{}"}},{"id":"3","function":{"name":"bad","arguments":"{oops"}}]}}]}"""
        answers += 200 to """{"choices":[{"message":{"content":"Sorry."}}]}"""
        val bad = Tool("bad", "", JSONObject()) { throw IllegalStateException("no app on this phone can do that") }
        assertEquals("Sorry.", Brain(Provider.GROQ, base, "k", "m", "", listOf(bad)).ask("go"))
        val told = asked[1].body.getJSONArray("messages").let { m -> List(3) { m.getJSONObject(m.length() - 3 + it).getString("content") } }
        assertTrue(told.all { it.startsWith("Error") } && "no app on this phone" in told[1])
    }

    @Test fun `it does not go round in circles for ever`() {
        repeat(40) { answers += 200 to """{"choices":[{"message":{"tool_calls":[{"id":"1","function":{"name":"search","arguments":"{}"}}]}}]}""" }
        try { Brain(Provider.XAI, base, "k", "m", "", listOf(tool)).ask("go"); fail() } catch (e: BrainError) { assertEquals(R.string.siri_too_long, e.text) }
    }

    @Test fun `a sensible model is chosen from the list of the account`() {
        answers += 200 to JSONObject().put("data", JSONArray(listOf("models/gemini-2.5-flash", "models/gemini-3.10-flash", "models/gemini-3.9-flash", "models/gemini-3-pro", "models/gemini-embedding-001", "models/gemini-3.1-flash-image-preview").map { JSONObject().put("id", it) })).toString()
        val list = Brain.models(Provider.GEMINI, base, "k")
        assertFalse(list.any { "embed" in it || "image" in it || "/" in it })
        assertEquals("gemini-3.10-flash", Brain.choose(Provider.GEMINI, list))
        assertEquals("gpt-5.4-mini", Brain.choose(Provider.OPENAI, listOf("gpt-4.1-mini", "gpt-5.4-mini", "gpt-5.5", "gpt-5-mini")))
        assertEquals("claude-opus-5-6", Brain.choose(Provider.CLAUDE, listOf("claude-haiku-5-5", "claude-opus-5-5", "claude-opus-5-6")))
        assertEquals("only", Brain.choose(Provider.MISTRAL, listOf("only")))
        assertNull(Brain.choose(Provider.MISTRAL, emptyList()))
    }

    @Test fun `a key never travels in the open except at home`() {
        assertEquals("http://192.168.1.5:11434/v1", Brain.address("192.168.1.5:11434"))
        assertEquals("http://localhost:1234/v1", Brain.address("http://localhost:1234/"))
        assertEquals("https://ai.example.com/v1", Brain.address("ai.example.com"))
        assertEquals("https://ai.example.com/api/v2", Brain.address("https://ai.example.com/api/v2/chat/completions"))
        assertNull(Brain.address("http://ai.example.com"))
        assertNull(Brain.address("http://8.8.8.8/v1"))
        assertNull(Brain.address(""))
        for (p in Provider.entries) if (p != Provider.CUSTOM) assertTrue(p.url.startsWith("https://") && p.keys.startsWith("https://"))
    }

    // endregion
    // region Signing in

    @Test fun `signing in takes only the code that comes to its own door`() {
        // The example of RFC 7636.
        assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", SignIn.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
        val address = SignIn.address(4711, "abc", "secret")
        assertTrue(address.startsWith("https://openrouter.ai/auth?callback_url=http%3A%2F%2Flocalhost%3A4711%2Fabc&") && "code_challenge_method=S256" in address && "secret" !in address)
        ServerSocket(0, 4, InetAddress.getByName("127.0.0.1")).use { door ->
            fun visit(path: String) = Socket("127.0.0.1", door.localPort).use { s -> s.getOutputStream().write("GET $path HTTP/1.1\r\nHost: x\r\n\r\n".toByteArray()); s.getInputStream().bufferedReader().readLine() }
            val lines = ArrayList<String>()
            val visitor = thread { lines += visit("/other?code=evil"); lines += visit("/abc?code=good%2Fone") }
            assertEquals("good/one", SignIn.wait(door, "abc"))
            visitor.join()
            assertTrue("404" in lines[0] && "200" in lines[1])
        }
    }

    // endregion
    // region Caution

    @Test fun `it asks before anything that cannot be taken back`() {
        for (label in listOf("Invia", "Send", "Paga 12,99 €", "Buy now", "Elimina", "Delete chat", "Conferma ordine", "Pubblica", "Chiama Marco", "Consenti", "Uninstall", "Log out", "Iscriviti", "")) assertTrue(label, Risk.of(label))
        for (label in listOf("Cerca", "Home", "Riproduci", "Impostazioni", "Search", "Back", "Shorts", "Accanto", "Post office hours".replace("Post ", ""))) assertFalse(label, Risk.of(label))
        // The title of a video is no button, whatever it says; a long button still is one.
        val title = "How to buy your first house and never pay too much for it"
        assertFalse(Risk.of(title, button = false))
        assertTrue(Risk.of(title, button = true))
        assertTrue(Risk.seeks("Cerca su YouTube") && Risk.seeks("search_edit_text") && !Risk.seeks("Scrivi un messaggio"))
    }

    @Test fun `links nobody asked for are not opened silently`() {
        assertTrue(Hands.familiar("www.youtube.com", ""))
        assertTrue(Hands.familiar("it.wikipedia.org", ""))
        assertTrue(Hands.familiar("www.repubblica.it", "apri il sito di Repubblica"))
        assertFalse(Hands.familiar("evil.example.com", "cerca le ricette"))
        assertFalse(Hands.familiar("youtube.com.evil.net", "apri youtube"))
        assertFalse(Hands.familiar("sites.google.com", "che tempo fa"))
    }

    @Test fun `it understands yes and no, and doubts are no yes`() {
        for (yes in listOf("Sì", "sì grazie", "ok vai", "Certo", "procedi", "invialo", "Yes", "go ahead", "Sounds good, thanks")) assertEquals(yes, true, Siri.yesOrNo(yes))
        for (no in listOf("No", "no, aspetta", "annulla", "sì anzi no", "don't", "Cancel", "non ancora")) assertEquals(no, false, Siri.yesOrNo(no))
        for (what in listOf("che tempo fa", "", "silenzio", "yesterday")) assertNull(what, Siri.yesOrNo(what))
    }

    @Test fun `apps are found the way people name them`() {
        val apps = listOf("a" to "YouTube", "b" to "YouTube Music", "c" to "WhatsApp", "d" to "Google Maps", "e" to "Fotocamera", "f" to "Caffè")
        fun find(name: String) = Hands.match(name, apps)?.first
        assertEquals("a", find("youtube")); assertEquals("b", find("You Tube Music")); assertEquals("c", find("Whatsapp Messenger")); assertEquals("d", find("maps"))
        assertEquals("f", find("caffe")); assertNull(find("Telegram")); assertNull(find(" "))
    }

    @Test fun `answers are read without decoration`() {
        assertEquals("Ecco tre idee: Pasta al forno Risotto Vedi qui.", Siri.tidy("**Ecco** tre idee:\n\n- Pasta al forno\n- *Risotto*\n\nVedi [qui](https://x.y)."))
        assertEquals("2 * 3 = 6", Siri.tidy("2 * 3 = 6"))
    }

    // endregion
    // region Voice

    /** Something like a word: three sounds with different resonances on a voice of [pitch] hertz. */
    private fun word(pitch: Float, sounds: List<Pair<Float, Float>>, speed: Float = 1f, seed: Long = 1): FloatArray {
        val random = java.util.Random(seed)
        val each = (3600 / speed).toInt()
        val wave = FloatArray(8000 + each * sounds.size + 12000) { (random.nextGaussian() * 0.0006).toFloat() }
        var phase = 0.0
        for ((k, sound) in sounds.withIndex()) for (i in 0 until each) {
            phase += 2 * PI * pitch * (1 + 0.02 * sin(i / 900.0)) / Sound.RATE
            var v = 0.0
            for (h in 1..24) { val f = h * pitch; val near = { c: Float, w: Float -> 1 / (1 + ((f - c) / w) * ((f - c) / w)) }; v += sin(phase * h) * (near(sound.first, 110f) + 0.7f * near(sound.second, 160f)) }
            wave[8000 + k * each + i] += (0.06 * v * sin(PI * (i + 1) / (each + 1)).coerceAtLeast(0.25)).toFloat()
        }
        return wave
    }

    private val hey = listOf(400f to 2200f, 280f to 2400f, 300f to 2300f, 900f to 1300f, 280f to 2300f)
    private val other = listOf(700f to 1100f, 500f to 900f, 800f to 1200f, 350f to 800f, 600f to 1700f)

    private fun hears(print: VoicePrint, wave: FloatArray): Boolean {
        val lookout = Lookout(print)
        return (wave.indices step 1600).any { lookout.hear(wave.copyOfRange(it, minOf(wave.size, it + 1600))) }
    }

    @Test fun `it knows the phrase and the voice, and remembers them`() {
        val print = VoicePrint(listOf(1f, 0.94f, 1.06f, 1.02f).mapIndexed { i, s -> Saying.of(word(120f, hey, s, i.toLong()))!! })
        val kept = VoicePrint.unpack(print.pack())!!
        for (p in listOf(print, kept)) {
            assertTrue(hears(p, word(121f, hey, 0.98f, 9)))
            assertFalse("other words", hears(p, word(120f, other, 1f, 9)))
            assertFalse("another voice", hears(p, word(215f, hey, 1f, 9)))
            assertFalse("silence", hears(p, FloatArray(40_000) { (sin(it / 50.0) * 0.0004).toFloat() }))
        }
        assertNull(VoicePrint.unpack("nonsense"))
        assertNull(Saying.of(FloatArray(16_000)))
    }

    /** A microphone that has only just been switched on gives nothing at all for a moment. Taken for the silence of the room, it made everything after it sound like speech. */
    @Test fun `it learns and recognises from a microphone that starts with nothing`() {
        val room = java.util.Random(5)
        fun live(vararg said: FloatArray): FloatArray {
            val all = FloatArray(4000) + said.fold(FloatArray(0)) { a, b -> a + b }
            for (i in 4000 until all.size) all[i] += (room.nextGaussian() * 0.004).toFloat()
            return all
        }
        val catcher = Catcher()
        val lesson = live(*Array(4) { word(120f, hey, 1f + 0.03f * it, it.toLong()) })
        val caught = (lesson.indices step 1600).mapNotNull { catcher.hear(lesson.copyOfRange(it, minOf(lesson.size, it + 1600))) }.mapNotNull { Saying.of(it) }
        assertEquals(4, caught.size)
        val print = VoicePrint(caught)
        assertTrue(hears(print, live(word(121f, hey, 0.98f, 9))))
        assertFalse(hears(print, live(word(120f, other, 1f, 9))))
        // In the middle of talk as well.
        assertTrue(hears(print, live(word(120f, other, 1f, 9).copyOf(26_000), word(120f, hey, 1.02f, 8).copyOfRange(7600, 34_000))))
    }

    @Test fun `a phone without speech recognition has the service write down what was said`() {
        val wave = FloatArray(1600) { 0.25f }
        answers += 200 to """{"text":" che ore sono "}"""
        assertEquals("che ore sono", Scribe.of(Mind(Provider.GROQ, base, "k", "m"), java.util.Locale.ITALIAN)!!.write(wave))
        val sent = asked[0].raw.toString(Charsets.ISO_8859_1)
        assertEquals("/v1/audio/transcriptions", asked[0].path)
        assertTrue(asked[0].headers["content-type"]!!.startsWith("multipart/form-data; boundary=") && "name=\"language\"\r\n\r\nit" in sent && "name=\"model\"\r\n\r\nwhisper" in sent && "RIFF" in sent)
        answers += 200 to """{"choices":[{"message":{"content":"ciao"}}]}"""
        assertEquals("ciao", Scribe.of(Mind(Provider.GEMINI, base, "k", "gemini"), java.util.Locale.ITALIAN)!!.write(wave))
        val audio = asked[1].body.getJSONArray("messages").getJSONObject(0).getJSONArray("content").getJSONObject(1).getJSONObject("input_audio")
        assertEquals("wav", audio.getString("format"))
        assertEquals(44 + 3200, android.util.Base64.decode(audio.getString("data"), 0).size)
        // OpenRouter has many models, few of which hear.
        answers += 200 to """{"data":[{"id":"a/b","architecture":{"input_modalities":["text"]}},{"id":"google/gemini-2.5-flash","architecture":{"input_modalities":["text","audio"]}},{"id":"google/gemini-3.8-flash","architecture":{"input_modalities":["audio"]}}]}"""
        answers += 200 to """{"choices":[{"message":{"content":"ok"}}]}"""
        Scribe.of(Mind(Provider.OPENROUTER, base, "k", "openrouter/auto"), java.util.Locale.ITALIAN)!!.write(wave)
        assertEquals("google/gemini-3.8-flash", asked[3].body.getString("model"))
        assertNull(Scribe.of(Mind(Provider.CLAUDE, base, "k", "m"), java.util.Locale.ITALIAN))
    }

    @Test fun `people are found the way they are called`() {
        val all = listOf("Marco Rossi" to "+39 333 1", "Marcella" to "2", "Anna Marchi" to "3", "Marco Rossi" to "+393331", "Mamma" to "4").map { Book.Person(it.first, it.second, "") }
        assertEquals(listOf("Marco Rossi"), Book.pick("marco", all).map { it.name }.distinct())
        assertEquals(1, Book.pick("Marco Rossi", all).size)
        assertEquals("4", Book.pick("mamma", all).single().number)
        assertTrue(Book.pick("Luca", all).isEmpty() && Book.pick("", all).isEmpty())
    }

    @Test fun `sayings are cut out one by one`() {
        val catcher = Catcher()
        val sound = word(120f, hey, 1f, 1) + word(120f, hey, 1f, 2)
        val caught = (sound.indices step 1600).mapNotNull { catcher.hear(sound.copyOfRange(it, minOf(sound.size, it + 1600))) }
        assertEquals(2, caught.size)
        assertTrue(caught.all { Saying.of(it) != null })
    }

    // endregion
}
