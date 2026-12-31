package com.dynamicbar.app

import android.Manifest
import android.app.AlertDialog
import android.app.NotificationManager
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.concurrent.thread

/** Everything Siri needs before it can answer: somebody who thinks, a microphone, and a voice to listen to. */
class SiriPage : Page() {

    private val vault by lazy { Vault(this) }
    private lateinit var body: LinearLayout
    private var state: TextView? = null
    private var checking = 0
    private var models: List<String> = emptyList()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // A key may be on the screen.
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val page = subpage(R.string.siri, "")
        body = column()
        page.addView(body, row(top = 0))
        build()
    }

    override fun onResume() {
        super.onResume()
        // Back from the settings, the microphone's question or the browser.
        build()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
    }

    private fun build() {
        body.removeAllViews()
        val on = group(body)
        toggle(on, badge(R.drawable.u_siri, 250f, 9), R.string.siri, Prefs.SIRI, default = false, text = R.string.siri_hold)

        mind()

        val may = group(body, R.string.siri_may)
        val hears = Siri.hears(this)
        permit(may, R.drawable.u_microphone, 15f, R.string.siri_microphone, 0, hears) {
            if (shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO) || !prefs.on(ASKED, false)) { prefs.set(ASKED, true); requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) }
            else go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        }
        permit(may, R.drawable.g_bell, 285f, R.string.siri_notes, 0, NotificationSource.connected != null) { go(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)) }
        ask(may, R.drawable.g_call, 135f, R.string.siri_contacts, Manifest.permission.READ_CONTACTS, Manifest.permission.CALL_PHONE)
        ask(may, R.drawable.g_alarm, 0f, R.string.siri_calendar, Manifest.permission.READ_CALENDAR)
        permit(may, R.drawable.u_glow, 48f, R.string.siri_brightness, 0, Settings.System.canWrite(this)) { go(Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS, Uri.parse("package:$packageName"))) }
        permit(may, R.drawable.g_moon, 255f, R.string.siri_quiet, 0, getSystemService(NotificationManager::class.java).isNotificationPolicyAccessGranted) { go(Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS)) }
        permit(may, R.drawable.u_tap, 190f, R.string.siri_control, R.string.siri_control_text, SiriService.instance != null) { go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

        val voice = group(body, R.string.siri_voice)
        val line = item(badge(R.drawable.u_microphone, 200f, 8), getString(R.string.siri_try), getString(R.string.siri_try_text), pill(getString(R.string.siri_try_now)) { if (Siri.hears(this)) tryEars() else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1) })
        heard = (line.getChildAt(1) as LinearLayout).getChildAt(1) as TextView
        voice.put(line)
        val knows = Wake.knows(this)
        permit(voice, R.drawable.g_person, 330f, R.string.siri_learn, R.string.siri_learn_text, knows, again = true) {
            if (hears) startActivity(Intent(this, VoiceActivity::class.java)) else requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        if (knows) toggle(voice, badge(R.drawable.u_microphone, 285f, 4), R.string.siri_hey, Prefs.HEY, text = R.string.siri_hey_text)
        toggle(voice, badge(R.drawable.g_volume, 140f, 8), R.string.siri_speak, Prefs.SPEAK)

        link(group(body), badge(R.drawable.g_power, 215f), R.string.siri_button, R.string.siri_button_text) {
            go(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS)) || go(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))
        }
        listOf(on, may, voice).forEach(Group::settle)
    }

    override fun onPreference() { BarService.siri?.mind(true) }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (results.firstOrNull() == PackageManager.PERMISSION_GRANTED) BarService.siri?.mind(true)
        build()
    }

    private var heard: TextView? = null
    private var ears: Ears? = null

    /** Listens once and shows what came of it, or why nothing did. */
    private fun tryEars() {
        BarService.siri?.hushed = true
        heard?.text = getString(R.string.siri_listening)
        fun over(text: String) { heard?.text = text; BarService.siri?.hushed = false }
        (ears ?: Ears(this, resources.configuration.locales[0]).also { ears = it }).listen(object : Ears.Hearer {
            override fun onLevel(level: Float) = Unit
            override fun onWords(words: String) = over(if (words.isEmpty()) getString(R.string.siri_nothing) else getString(R.string.siri_heard, words))
            override fun onTrouble(text: Int, detail: String) = over(getString(text) + if (detail.isEmpty()) "" else " ($detail)")
        })
    }

    override fun onPause() {
        ears?.stop()
        BarService.siri?.hushed = false
        super.onPause()
    }

    private fun ask(group: Group, icon: Int, hue: Float, title: Int, vararg wanted: String) = permit(group, icon, hue, title, 0, wanted.all { PermitActivity.has(this, it) }) {
        val key = "asked:${wanted.first()}"
        // Android asks twice at most; after that only its own page helps.
        if (prefs.on(key, false) && wanted.none(::shouldShowRequestPermissionRationale)) go(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
        else { prefs.set(key, true); requestPermissions(wanted, 2) }
    }

    /** A row that is done, or has a button to get it done. */
    private fun permit(group: Group, icon: Int, hue: Float, title: Int, text: Int, done: Boolean, again: Boolean = false, run: () -> Unit) {
        val end = when {
            done && !again -> badge(R.drawable.u_check, 0f, 9, strong = true).also { it.layoutParams = LinearLayout.LayoutParams(px(26), px(26)); it.minimumWidth = px(26); it.minimumHeight = px(26) }
            else -> pill(getString(if (done) R.string.siri_again else R.string.siri_do), strong = !done, run = run)
        }
        group.put(item(badge(icon, hue, 9), getString(title), if (text == 0) "" else getString(text), end))
    }

    // region Who thinks

    private fun mind() {
        val who = prefs.provider
        val box = group(body, R.string.siri_mind)
        val name = name(who)
        box.put(item(badge(R.drawable.u_mind, 285f, 8), name, "", pill(getString(R.string.siri_change)) { chooseProvider() }))

        if (who == Provider.CUSTOM) box.put(field(prefs.store.getString(Prefs.SIRI_URL, "").orEmpty(), R.string.siri_address, secret = false) { prefs.store.edit().putString(Prefs.SIRI_URL, it).apply(); check() })
        if (who == Provider.OPENROUTER && !vault.has(who.key)) {
            box.put(LinearLayout(this).apply {
                setPadding(px(14), px(12), px(14), px(12))
                addView(pill(getString(R.string.siri_sign_in), strong = true, run = ::signIn), LinearLayout.LayoutParams(MATCH_PARENT, px(48)))
            })
        }
        if (vault.has(who.key)) {
            box.put(item(badge(R.drawable.g_lock, 135f, 4), getString(R.string.siri_key), getString(R.string.siri_key_kept), pill(getString(R.string.siri_remove)) { vault[who.key] = null; prefs.setModel(who, null); models = emptyList(); build() }))
        } else {
            box.put(field("", R.string.siri_paste, secret = true) { vault[who.key] = it; build() })
            if (who.keys.isNotEmpty()) link(box, null, R.string.siri_get_key, R.string.siri_get_key_text) { go(Intent(Intent.ACTION_VIEW, Uri.parse(who.keys))) }
        }
        val told = label("", 13f, R.color.ink2)
        state = told
        if (vault.has(who.key) || who == Provider.CUSTOM) {
            val line = item(badge(R.drawable.u_style, 45f, 8), prefs.model(who) ?: "…", "", pill(getString(R.string.siri_change)) { chooseModel() })
            box.put(line)
            box.put(LinearLayout(this).apply { setPadding(px(18), px(12), px(18), px(14)); addView(told) })
            check()
        }
        box.settle()
    }

    private fun name(who: Provider) = who.title.ifEmpty { getString(R.string.siri_other) }

    private fun chooseProvider() {
        val all = Provider.entries
        AlertDialog.Builder(this).setTitle(R.string.siri_mind).setSingleChoiceItems(all.map(::name).toTypedArray(), all.indexOf(prefs.provider)) { box, i ->
            prefs.provider = all[i]
            models = emptyList()
            box.dismiss()
            build()
        }.show()
    }

    private fun chooseModel() {
        val who = prefs.provider
        if (models.isEmpty()) return check()
        AlertDialog.Builder(this).setTitle(R.string.siri_model).setSingleChoiceItems(models.toTypedArray(), models.indexOf(prefs.model(who))) { box, i ->
            prefs.setModel(who, models[i])
            box.dismiss()
            build()
        }.show()
    }

    /** Asks the service for its models: this shows whether the key works, and costs nothing. */
    private fun check() {
        val who = prefs.provider
        val base = if (who == Provider.CUSTOM) Brain.address(prefs.store.getString(Prefs.SIRI_URL, "").orEmpty()) else who.url
        if (base == null) { state?.text = getString(R.string.siri_bad_address); return }
        if (models.isNotEmpty()) { state?.text = getString(R.string.siri_connected, models.size); return }
        val mine = ++checking
        state?.text = getString(R.string.siri_connecting)
        val key = vault[who.key]
        thread {
            val found = runCatching {
                // The list of OpenRouter is public, so it says nothing about the key.
                if (who == Provider.OPENROUTER) Brain.call("$base/key", who, key, null)
                Brain.models(who, base, key)
            }
            runOnUiThread {
                if (isDestroyed || mine != checking) return@runOnUiThread
                found.onSuccess { list ->
                    models = list
                    if (prefs.model(who).let { it == null || it !in list }) Brain.choose(who, list)?.let { prefs.setModel(who, it); return@runOnUiThread build() }
                    state?.text = getString(R.string.siri_connected, list.size)
                }.onFailure { state?.text = getString((it as? BrainError)?.text ?: R.string.siri_odd) }
            }
        }
    }

    private fun signIn() {
        state?.text = ""
        val address = SignIn.begin { key ->
            runOnUiThread {
                if (key != null) { Vault(applicationContext)[Provider.OPENROUTER.key] = key; if (!isDestroyed) build() }
                else if (!isDestroyed) AlertDialog.Builder(this).setMessage(R.string.siri_sign_in_failed).setPositiveButton(android.R.string.ok, null).show()
            }
        }
        if (address == null || !go(Intent(Intent.ACTION_VIEW, Uri.parse(address)))) AlertDialog.Builder(this).setMessage(R.string.siri_sign_in_failed).setPositiveButton(android.R.string.ok, null).show()
    }

    /** One line to type or paste into. */
    private fun field(value: String, hint: Int, secret: Boolean, done: (String) -> Unit): View {
        val edit = EditText(this).apply {
            setText(value)
            this.hint = getString(hint)
            textSize = 15f
            background = null
            isSingleLine = true
            setTextColor(getColor(R.color.ink))
            setHintTextColor(getColor(R.color.ink2))
            inputType = if (secret) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            // A field for passwords would write in another font.
            typeface = android.graphics.Typeface.DEFAULT
            imeOptions = EditorInfo.IME_ACTION_DONE or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            // Nobody else is to remember a key.
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            setOnEditorActionListener { v, _, _ -> v.text.toString().trim().takeIf { it.isNotEmpty() }?.let(done); true }
        }
        return LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(18), px(8), px(14), px(8))
            minimumHeight = px(64)
            addView(edit, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(pill(getString(if (secret) R.string.siri_paste_now else R.string.siri_save), strong = secret) {
                val typed = edit.text.toString().trim().ifEmpty { if (secret) getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.coerceToText(this@SiriPage)?.toString()?.trim().orEmpty() else "" }
                if (typed.isNotEmpty()) done(typed)
            }, LinearLayout.LayoutParams(WRAP_CONTENT, px(42)).apply { marginStart = px(10) })
        }
    }

    // endregion

    private companion object { const val ASKED = "siri_asked" }
}
