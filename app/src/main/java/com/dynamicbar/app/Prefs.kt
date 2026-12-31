package com.dynamicbar.app

import android.content.Context
import android.content.SharedPreferences

class Prefs(context: Context) {
    val store: SharedPreferences = context.getSharedPreferences("bar", Context.MODE_PRIVATE)

    fun on(key: String, default: Boolean = true) = store.getBoolean(key, default)
    fun number(key: String) = store.getInt(key, 0)
    fun set(key: String, value: Boolean) = store.edit().putBoolean(key, value).apply()
    fun set(key: String, value: Int) = store.edit().putInt(key, value).apply()

    /** The look in use, or null until one has been chosen. */
    var style: Style?
        get() = store.getString(STYLE, null)?.let { key -> Style.entries.firstOrNull { it.key == key } }
        set(value) = store.edit().putString(STYLE, value?.key).apply()

    /** Where a setting that every look has for itself is kept. ColorOS came first, so its settings have the plain name. */
    fun own(key: String, style: Style = this.style ?: Style.COLOR) = if (style == Style.COLOR) key else "${style.key}:$key"

    /** The settings of the look in use, applied to [place]. */
    fun dress(place: BarPlace, density: Float): BarPlace {
        fun on(key: String, default: Boolean = true) = this.on(own(key), default)
        fun number(key: String) = this.number(own(key))
        return place.copy(
            bottom = on(BOTTOM, false), extraWidth = number(WIDTH) * density, shiftX = number(SHIFT_X) * density, shiftY = number(SHIFT_Y) * density,
            haptics = on(HAPTICS), tapOpensApp = on(TAP_OPENS_APP, tapsOpen()), autoOpen = on(AUTO_OPEN, false), cards = number(CARDS), grey = on(GREY, false), glow = on(GLOW),
            still = style == Style.IOS && on(STILL),
        )
    }

    /** On an iPhone a tap leads to the app and a longer touch opens the card; elsewhere it is the other way round. */
    fun tapsOpen(style: Style = this.style ?: Style.COLOR) = style == Style.IOS

    fun mode(pkg: String) = store.getInt(APP + pkg, AUTO)
    fun setMode(pkg: String, mode: Int) = set(APP + pkg, mode)

    /** Apps that sent a notification since the bar was installed. */
    fun seen(): Set<String> = store.getStringSet(SEEN, null).orEmpty()
    fun addSeen(pkg: String) {
        if (pkg !in seen()) store.edit().putStringSet(SEEN, seen() + pkg).apply()
    }

    /** Who thinks for Siri, and with which model. */
    var provider: Provider
        get() = store.getString(SIRI_PROVIDER, null).let { key -> Provider.entries.firstOrNull { it.key == key } ?: Provider.OPENROUTER }
        set(value) = store.edit().putString(SIRI_PROVIDER, value.key).apply()
    fun model(provider: Provider): String? = store.getString(SIRI_MODEL + provider.key, null)
    fun setModel(provider: Provider, model: String?) = store.edit().putString(SIRI_MODEL + provider.key, model).apply()

    /** Packages in the quick panel, in the order they were chosen. */
    var favorites: List<String>
        get() = store.getString(FAVORITES, null)?.split(' ')?.filter(String::isNotEmpty).orEmpty()
        set(value) = store.edit().putString(FAVORITES, value.joinToString(" ")).apply()

    companion object {
        const val BOTTOM = "bottom"
        const val LOCK = "lock"
        const val WIDTH = "width"
        const val SHIFT_X = "shift_x"
        const val SHIFT_Y = "shift_y"
        const val HIDE_FULLSCREEN = "hide_fullscreen"
        const val STYLE = "style"
        const val HAPTICS = "haptics"
        /** The switch in the quick settings. */
        const val ENABLED = "enabled"
        const val AUTO_OPEN = "auto_open"
        const val GLASS = "glass"
        const val TAP_OPENS_APP = "tap_opens_app"
        const val CARDS = "cards"
        const val GREY = "grey"
        const val GLOW = "glow"
        const val STILL = "still"

        /** The kind of front camera, and what was added to its size. */
        const val EYE = "eye"
        const val EYE_WIDE = "eye_wide"
        const val EYE_HIGH = "eye_high"

        /** Which first steps have been seen. */
        const val SETUP = "setup"
        const val UPDATES = "updates"
        const val UPDATE_LOOKED = "update_looked"
        const val UPDATE_TOLD = "update_told"

        /** Siri, off until somebody wants it. */
        const val SIRI = "siri"
        const val HEY = "siri_hey"
        const val SPEAK = "siri_speak"
        const val SIRI_URL = "siri_url"
        private const val SIRI_PROVIDER = "siri_provider"
        private const val SIRI_MODEL = "siri_model:"

        const val MUSIC = "src_music"
        const val CALLS = "src_calls"
        const val TIMERS = "src_timers"
        const val NAVIGATION = "src_navigation"
        const val PROGRESS = "src_progress"
        const val RECORDING = "src_recording"
        const val CHARGING = "src_charging"
        const val HEADSET = "src_headset"
        const val RINGER = "src_ringer"
        const val TORCH = "src_torch"
        /** Off by default: the original keeps ordinary messages out of the capsule. */
        const val MESSAGES = "src_messages"
        const val CODES = "src_codes"
        const val WIFI = "src_wifi"
        const val BATTERY = "src_battery"
        const val QUIET = "src_quiet"

        /** What to do with notifications of the Secure Folder and other profiles: [COVER], [UNCOVER] or [SKIP]. */
        const val PROFILES = "src_profiles"
        const val COVER = 0
        const val UNCOVER = 1
        const val SKIP = 2

        /** The quick panel behind a tap on the empty centre. */
        const val PANEL = "panel"
        const val HIDE_IN_APP = "hide_in_app"

        /** Prefix of the choice made for one app: [AUTO], [ALWAYS] or [NEVER]. */
        const val APP = "app:"
        const val AUTO = 0
        const val ALWAYS = 1
        const val NEVER = 2
        private const val SEEN = "seen"
        private const val FAVORITES = "favorites"
        const val MAX_FAVORITES = 5
    }
}
