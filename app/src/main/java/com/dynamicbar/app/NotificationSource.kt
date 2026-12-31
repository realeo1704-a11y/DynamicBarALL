package com.dynamicbar.app

import android.app.Notification
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification

/** Turns ongoing notifications and media sessions into live activities. */
class NotificationSource : NotificationListenerService() {

    private lateinit var prefs: Prefs
    private lateinit var reader: NotificationReader
    private lateinit var profiles: Profiles
    private val center = LiveCenter.shared
    private val main = Handler(Looper.getMainLooper())
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val players = HashMap<String, Player>()

    /** Until when a message of each app is taken for the end of what it was doing. */
    private val busyUntil = HashMap<String, Long>()

    /** The longest time seen on each countdown, which is what its ring is measured against. */
    private val totals = HashMap<String, Long>()

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val prefsListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key?.startsWith("src_") == true || key?.startsWith(Prefs.APP) == true) reload()
    }

    /** Another profile was locked or opened, which decides what may be shown of it. */
    private val profileReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = reload()
    }

    /** The card tells what music plays on. */
    private val devices = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) = players.values.forEach(Player::publish)
        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) = players.values.forEach(Player::publish)
    }

    override fun onListenerConnected() {
        prefs = Prefs(this)
        reader = NotificationReader(this, prefs)
        profiles = Profiles(this)
        prefs.store.registerOnSharedPreferenceChangeListener(prefsListener)
        val me = ComponentName(this, NotificationSource::class.java)
        sessions.addOnActiveSessionsChangedListener(sessionsListener, me, main)
        follow(sessions.getActiveSessions(me))
        getSystemService(AudioManager::class.java).registerAudioDeviceCallback(devices, main)
        registerReceiver(profileReceiver, IntentFilter().apply { PROFILE_NEWS.forEach(::addAction) }, null, main, Context.RECEIVER_EXPORTED)
        reload()
        connected = this
    }

    override fun onListenerDisconnected() {
        if (connected != null) unregisterReceiver(profileReceiver)
        connected = null
        getSystemService(AudioManager::class.java).unregisterAudioDeviceCallback(devices)
        sessions.removeOnActiveSessionsChangedListener(sessionsListener)
        prefs.store.unregisterOnSharedPreferenceChangeListener(prefsListener)
        follow(emptyList())
        center.removeAll(NOTE)
    }

    private fun reload() {
        val active = activeNotifications.orEmpty()
        // Ordinary messages that were already there are not news.
        active.forEach { post(it, active, fresh = false) }
        val ids = active.map { NOTE + it.key }.toSet()
        center.ids(NOTE).filter { it !in ids }.forEach(center::remove)
        players.values.forEach(Player::publish)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification) = post(sbn, activeNotifications.orEmpty(), fresh = true)

    override fun onNotificationRemoved(sbn: StatusBarNotification) {
        // The countdown to the end of a long recording starts when it stops, not when it was announced.
        if (center[NOTE + sbn.key]?.recorder == true) busyUntil[sbn.packageName] = SystemClock.elapsedRealtime() + RECORDED_MS
        end(NOTE + sbn.key)
    }

    /** What Siri may read of the notifications: nothing that is hidden from the bar. */
    fun notes(): List<Book.Note> = activeNotifications.orEmpty().filter { sbn ->
        sbn.packageName != packageName && !(profiles.isApart(sbn.user) && (prefs.number(Prefs.PROFILES) != Prefs.UNCOVER || profiles.isShut(sbn.user)))
    }.sortedByDescending { it.postTime }.mapNotNull { Book.Note.of(it.key, reader.appName(it.packageName), it.packageName, it.notification) }.take(25)

    private fun end(id: String) {
        totals.remove(id)
        center.remove(id)
    }

    private fun post(sbn: StatusBarNotification, active: Array<out StatusBarNotification>, fresh: Boolean) {
        val n = sbn.notification
        val pkg = sbn.packageName
        if (pkg == packageName) return
        // A summary repeats its group, unless it is all there is.
        if (n.isSummary() && active.any { it.groupKey == sbn.groupKey && !it.notification.isSummary() }) return end(NOTE + sbn.key)

        val id = NOTE + sbn.key
        val now = SystemClock.elapsedRealtime()
        val follows = now < (busyUntil[pkg] ?: 0)
        val apart = profiles.isApart(sbn.user)
        val choice = prefs.number(Prefs.PROFILES)
        if (apart && choice == Prefs.SKIP) return end(id)
        var item = reader.read(id, pkg, n, fresh, isLoud(sbn), follows)
        if (apart && (choice == Prefs.COVER || profiles.isShut(sbn.user))) item = item?.let { reader.cover(it, n) }
        // A recording takes a while to be saved.
        if (item?.progress != null) busyUntil[pkg] = now + FOLLOW_MS
        if (item?.recorder == true) busyUntil[pkg] = now + RECORDED_MS
        item?.clock?.takeIf { it.countDown }?.let {
            val total = maxOf(totals[id] ?: 0, it.millis())
            totals[id] = total
            item = item?.copy(total = total)
        }
        remember(pkg, reader.appName(pkg), item)
        item?.let(center::put) ?: end(id)
    }

    private fun Notification.isSummary() = flags and Notification.FLAG_GROUP_SUMMARY != 0

    private fun isLoud(sbn: StatusBarNotification): Boolean {
        val ranking = Ranking()
        return currentRanking.getRanking(sbn.key, ranking) && ranking.importance >= NotificationManager.IMPORTANCE_DEFAULT
    }

    private fun remember(pkg: String, name: String, item: LiveItem?) {
        val before = seen[pkg]
        seen[pkg] = Seen(name, item?.kind ?: before?.kind)
        if (before == null) prefs.addSeen(pkg)
    }

    // region Media

    private fun follow(active: List<MediaController>) {
        val tokens = active.map { it.sessionToken }
        players.values.filter { it.controller.sessionToken !in tokens }.forEach {
            it.stop()
            players.remove(it.controller.packageName)
        }
        for (controller in active) {
            if (controller.packageName !in players) players[controller.packageName] = Player(controller).also(Player::start)
        }
    }

    private inner class Player(val controller: MediaController) : MediaController.Callback(), MediaControls {
        private val pkg = controller.packageName
        private val id = "media:$pkg"
        private var picture: Bitmap? = null
        private var art: Art? = null

        /** Like the original, a paused player leaves the capsule after five seconds, but not while its card is open. */
        private val leave: Runnable = object : Runnable {
            override fun run() { if (center.cardOpen) main.postDelayed(this, 1000) else center.remove(id) }
        }

        fun start() {
            controller.registerCallback(this, main)
            publish()
        }

        fun stop() {
            controller.unregisterCallback(this)
            main.removeCallbacks(leave)
            center.remove(id)
        }

        fun publish() {
            val state = controller.playbackState
            val data = controller.metadata
            val playing = state?.state == PlaybackState.STATE_PLAYING || state?.state == PlaybackState.STATE_BUFFERING
            val title = data?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE) ?: data?.getString(MediaMetadata.METADATA_KEY_TITLE)
            val wanted = prefs.on(Prefs.MUSIC) && prefs.mode(pkg) != Prefs.NEVER
            if (!wanted || state == null || title.isNullOrBlank() || state.state == PlaybackState.STATE_STOPPED) {
                main.removeCallbacks(leave)
                return center.remove(id)
            }
            // A pause only matters to a capsule that is already there.
            if (!playing && center[id] == null) return
            main.removeCallbacks(leave)
            if (!playing) main.postDelayed(leave, 5000)
            val cover = cover(data)
            val item = LiveItem(
                id, Kind.MUSIC, title,
                data?.getString(MediaMetadata.METADATA_KEY_ARTIST) ?: data?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE) ?: "",
                pkg, icon = if (cover == null) reader.appIcon(pkg) else null, badge = reader.appIcon(pkg), art = cover,
                media = Media(
                    playing, state.position, data?.getLong(MediaMetadata.METADATA_KEY_DURATION) ?: 0L,
                    state.lastPositionUpdateTime, state.playbackSpeed, this,
                    extra = extra(state, 0), extra2 = extra(state, 1), output = { BarService.chooseOutput(this@NotificationSource) },
                    device = SystemSource.headset(this@NotificationSource),
                ),
                open = controller.sessionActivity,
            )
            remember(pkg, reader.appName(pkg), item)
            center.put(item)
        }

        private val extraIcons = HashMap<Int, Bitmap?>()

        /** A button the player adds of its own, drawn with the player's symbol. */
        private fun extra(state: PlaybackState, at: Int): MediaExtra? {
            val action = state.customActions.getOrNull(at) ?: return null
            val icon = extraIcons.getOrPut(action.icon) {
                runCatching {
                    packageManager.getResourcesForApplication(pkg).getDrawable(action.icon, null)
                        .mutate().apply { setTint(0xFFFFFFFF.toInt()) }.toBitmap(96)
                }.getOrNull()
            } ?: return null
            return MediaExtra(icon) { controller.transportControls.sendCustomAction(action, action.extras) }
        }

        private fun cover(data: MediaMetadata?): Art? {
            val bitmap = data?.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: data?.getBitmap(MediaMetadata.METADATA_KEY_ART)
                ?: data?.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
            // Every metadata read hands out a new copy of the same picture.
            if (bitmap == null) { picture = null; art = null } else if (picture?.sameAs(bitmap) != true) { picture = bitmap; art = Art.of(bitmap) }
            return art
        }

        override fun onPlaybackStateChanged(state: PlaybackState?) = publish()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publish()
        override fun onSessionDestroyed() { stop(); players.remove(pkg, this) }

        override fun toggle() = with(controller) {
            if (playbackState?.state == PlaybackState.STATE_PLAYING) transportControls.pause() else transportControls.play()
        }
        override fun next() = controller.transportControls.skipToNext()
        override fun previous() = controller.transportControls.skipToPrevious()
        override fun seek(positionMs: Long) = controller.transportControls.seekTo(positionMs)
    }

    // endregion

    /** How the current notifications are built, for finding out why one is not recognised. Never what they say. */
    private fun report(): String = activeNotifications.orEmpty().joinToString("\n") { sbn ->
        val n = sbn.notification
        val e = n.extras
        val traits = listOfNotNull(
            n.category?.let { "category=$it" },
            e.getString(Notification.EXTRA_TEMPLATE)?.substringAfterLast('$'),
            "ongoing".takeIf { sbn.isOngoing }, "summary".takeIf { n.isSummary() }, "channel=${n.channelId}",
            "chronometer".takeIf { e.getBoolean(Notification.EXTRA_SHOW_CHRONOMETER) },
            "progress=${e.getInt(Notification.EXTRA_PROGRESS)}/${e.getInt(Notification.EXTRA_PROGRESS_MAX)}".takeIf { e.getInt(Notification.EXTRA_PROGRESS_MAX) > 0 },
            "endless".takeIf { e.getBoolean(Notification.EXTRA_PROGRESS_INDETERMINATE) },
            @Suppress("DEPRECATION") "own layout".takeIf { n.contentView != null || n.bigContentView != null },
            "actions=${n.actions.orEmpty().size}",
        )
        val shown = center[NOTE + sbn.key]?.kind ?: "not shown"
        "${sbn.packageName}: $shown (${traits.joinToString()})"
    }

    /** An app that sent notifications, and what the bar last made of them. */
    class Seen(val name: String, val kind: Kind?)

    companion object {
        private val PROFILE_NEWS = listOf(Intent.ACTION_MANAGED_PROFILE_AVAILABLE, Intent.ACTION_MANAGED_PROFILE_UNAVAILABLE, Intent.ACTION_MANAGED_PROFILE_UNLOCKED)
        private const val NOTE = "note:"
        private const val FOLLOW_MS = 4000L
        private const val RECORDED_MS = 45_000L

        /** Since the listener started; [Prefs.seen] remembers the apps for longer. */
        val seen = HashMap<String, Seen>()

        var connected: NotificationSource? = null
            private set

        fun report() = connected?.report() ?: "notification access: off"

        fun isEnabled(context: Context) = context.getSystemService(NotificationManager::class.java)
            .isNotificationListenerAccessGranted(ComponentName(context, NotificationSource::class.java))
    }
}
