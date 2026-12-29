package com.dynamicbar.app

import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.camera2.CameraAccessException
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import kotlin.math.roundToInt

/** Activities the phone itself starts: battery, headphones, Wi-Fi, ringer mode and torch. */
class SystemSource(private val context: Context, private val prefs: Prefs, private val center: LiveCenter) {

    private val main = Handler(Looper.getMainLooper())
    private val audio = context.getSystemService(AudioManager::class.java)
    private val camera = context.getSystemService(CameraManager::class.java)

    fun start() {
        val events = IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_LOW)
            addAction(Intent.ACTION_BATTERY_CHANGED)
            addAction(AudioManager.RINGER_MODE_CHANGED_ACTION)
            addAction(NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED)
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
        }
        // All of these come from the system; from Android 14 that has to be said.
        if (Build.VERSION.SDK_INT >= 33) context.registerReceiver(receiver, events, Context.RECEIVER_NOT_EXPORTED) else context.registerReceiver(receiver, events)
        audio.registerAudioDeviceCallback(devices, main)
        camera.registerTorchCallback(torch, main)
        network.registerNetworkCallback(NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build(), wifi, main)
    }

    fun stop() {
        context.unregisterReceiver(receiver)
        audio.unregisterAudioDeviceCallback(devices)
        camera.unregisterTorchCallback(torch)
        network.unregisterNetworkCallback(wifi)
        center.removeAll("sys:")
    }

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> if (prefs.on(Prefs.CHARGING)) center.put(charging(context, batteryLevel()))
                Intent.ACTION_POWER_DISCONNECTED -> center.remove(CHARGE)
                Intent.ACTION_BATTERY_LOW -> if (prefs.on(Prefs.BATTERY)) center.put(lowBattery())
                Intent.ACTION_BATTERY_CHANGED -> battery(intent)
                NotificationManager.ACTION_INTERRUPTION_FILTER_CHANGED -> if (prefs.on(Prefs.QUIET)) center.put(quiet())
                PowerManager.ACTION_POWER_SAVE_MODE_CHANGED -> if (prefs.on(Prefs.BATTERY)) center.put(saving())
                // Sticky: the first delivery only repeats the mode the phone is already in.
                AudioManager.RINGER_MODE_CHANGED_ACTION -> {
                    onSwitch?.invoke()
                    if (!isInitialStickyBroadcast && center[QuickPanel.ID] == null && prefs.on(Prefs.RINGER)) center.put(ringer())
                }
            }
        }
    }

    private var wasFull: Boolean? = null

    private fun battery(intent: Intent) {
        val full = intent.getIntExtra(BatteryManager.EXTRA_STATUS, 0) == BatteryManager.BATTERY_STATUS_FULL
        // Only the moment it fills up counts, not finding it full.
        if (full && wasFull == false && prefs.on(Prefs.BATTERY)) {
            center.put(status(BATTERY, R.string.battery_full, R.string.battery_full_text, "100%", R.drawable.g_bolt, 0xFF3FD07F, 6000))
        }
        wasFull = full
    }

    private fun openPage(action: String) = context.startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))

    private fun lowBattery() = lowBattery(context, batteryLevel()) { openPage(Settings.ACTION_BATTERY_SAVER_SETTINGS) }

    private fun saving(): LiveItem {
        val on = context.getSystemService(PowerManager::class.java).isPowerSaveMode
        val text = if (on) R.string.quiet_on else R.string.quiet_off
        return status(BATTERY, R.string.battery_saving, text, context.getString(text), R.drawable.g_battery_low, 0xFFFFB000, 3500)
            .copy(toggle = Toggle(on, 0xFFFFB000.toInt()) { openPage(Settings.ACTION_BATTERY_SAVER_SETTINGS) })
    }

    private fun quiet(): LiveItem {
        val notifications = context.getSystemService(NotificationManager::class.java)
        val on = notifications.currentInterruptionFilter > NotificationManager.INTERRUPTION_FILTER_ALL
        val text = if (on) R.string.quiet_on else R.string.quiet_off
        return status(QUIET, R.string.quiet, text, context.getString(text), R.drawable.g_moon, 0xFF9B8CFF, 3500).copy(
            toggle = Toggle(on, SWITCH_BLUE) {
                try {
                    notifications.setInterruptionFilter(if (on) NotificationManager.INTERRUPTION_FILTER_ALL else NotificationManager.INTERRUPTION_FILTER_PRIORITY)
                } catch (_: SecurityException) {
                    // Only apps that may read the notifications may change this too.
                }
            },
        )
    }

    private fun status(id: String, title: Int, text: Int, short: String, glyph: Int, color: Long, ttlMs: Long) = LiveItem(
        id, Kind.STATUS, context.getString(title), context.getString(text), short = short, glyph = glyph, accent = color.toInt(), ttlMs = ttlMs,
    )

    private val network = context.getSystemService(ConnectivityManager::class.java)
    private val startedAt = SystemClock.elapsedRealtime()
    private val wifi = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            // The first answer is the network the phone was already on.
            if (SystemClock.elapsedRealtime() - startedAt < 3000 || !prefs.on(Prefs.WIFI)) return
            center.put(
                status(WIFI, R.string.wifi_text, R.string.wifi_network, context.getString(R.string.wifi_short), R.drawable.g_wifi, 0xFF3D9BFF, 4000)
                    .copy(toggle = Toggle(true, SWITCH_BLUE) { openPage(Settings.Panel.ACTION_INTERNET_CONNECTIVITY) }),
            )
        }
    }

    // region Switches of the quick panel

    /** Called when the torch or the ringer changes, whoever changed it. */
    var onSwitch: (() -> Unit)? = null
    var torchOn = false
        private set
    val vibrating get() = audio.ringerMode != AudioManager.RINGER_MODE_NORMAL
    val batteryLevel get() = batteryLevel()

    /** Volume of music and videos, from 0 to 1. */
    var volume: Float
        get() = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat() / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        set(value) = audio.setStreamVolume(AudioManager.STREAM_MUSIC, (value * audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)).roundToInt(), 0)

    fun toggleTorch() {
        try {
            val id = camera.cameraIdList.firstOrNull { camera.getCameraCharacteristics(it).get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true } ?: return
            camera.setTorchMode(id, !torchOn)
        } catch (_: CameraAccessException) {
            // The camera is busy in another app.
        }
    }

    fun toggleRinger() {
        try {
            audio.ringerMode = if (vibrating) AudioManager.RINGER_MODE_NORMAL else AudioManager.RINGER_MODE_VIBRATE
        } catch (_: SecurityException) {
            // Do not disturb is on, and only the user may end it.
        }
    }

    // endregion

    private fun batteryLevel() = context.getSystemService(BatteryManager::class.java).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)

    private fun ringer(): LiveItem {
        val (title, glyph, color) = when (audio.ringerMode) {
            AudioManager.RINGER_MODE_SILENT -> Triple(R.string.ringer_silent, R.drawable.g_bell_off, 0xFFFF6B5E)
            AudioManager.RINGER_MODE_VIBRATE -> Triple(R.string.ringer_vibrate, R.drawable.g_vibrate, 0xFFB79BFF)
            else -> Triple(R.string.ringer_normal, R.drawable.g_bell, 0xFF6EA2FF)
        }
        return LiveItem(
            RINGER, Kind.STATUS, context.getString(title),
            short = context.getString(title), glyph = glyph, accent = color.toInt(), ttlMs = 2500,
        )
    }

    private val devices = object : AudioDeviceCallback() {
        private var known: Set<Int>? = null

        override fun onAudioDevicesAdded(added: Array<AudioDeviceInfo>) {
            val outputs = added.filter { it.isSink && it.type in HEADSETS }
            val before = known
            known = before.orEmpty() + outputs.map { it.id }
            // The first call lists what was already connected.
            if (before == null || !prefs.on(Prefs.HEADSET)) return
            val device = outputs.firstOrNull { it.id !in before } ?: return
            val name = nameOf(context, device)
            center.put(
                LiveItem(
                    HEADSET, Kind.STATUS, name, context.getString(R.string.headset_connected),
                    short = context.getString(R.string.headset_short), glyph = R.drawable.g_headset, accent = 0xFF6EA2FF.toInt(), ttlMs = 4000,
                ),
            )
        }

        override fun onAudioDevicesRemoved(removed: Array<AudioDeviceInfo>) {
            known = known.orEmpty() - removed.map { it.id }.toSet()
            if (removed.any { it.type in HEADSETS }) center.remove(HEADSET)
        }
    }

    private val torch = object : CameraManager.TorchCallback() {
        override fun onTorchModeChanged(cameraId: String, enabled: Boolean) {
            torchOn = enabled
            onSwitch?.invoke()
            if (!enabled) return center.remove(TORCH)
            if (!prefs.on(Prefs.TORCH)) return
            val off = LiveAction(context.getString(R.string.torch_off)) {
                try {
                    camera.setTorchMode(cameraId, false)
                } catch (_: CameraAccessException) {
                    // Another app took the camera, which turned the torch off already.
                }
            }
            center.put(
                LiveItem(
                    TORCH, Kind.TORCH, context.getString(R.string.torch), context.getString(R.string.torch_on),
                    glyph = R.drawable.g_torch, accent = 0xFFFFD36B.toInt(), actions = listOf(off),
                ),
            )
        }
    }

    companion object {
        private const val CHARGE = "sys:charge"
        private const val RINGER = "sys:ringer"
        private const val TORCH = "sys:torch"
        private const val HEADSET = "sys:headset"
        private const val BATTERY = "sys:battery"
        private const val QUIET = "sys:quiet"
        private const val WIFI = "sys:wifi"
        private fun nameOf(context: Context, device: AudioDeviceInfo): String {
            val wired = device.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || device.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES
            return if (wired) context.getString(R.string.headset_wired) else device.productName.toString()
        }

        /** The headphones that are connected, if any. */
        fun headset(context: Context): String? = context.getSystemService(AudioManager::class.java)
            .getDevices(AudioManager.GET_DEVICES_OUTPUTS).firstOrNull { it.type in HEADSETS }?.let { nameOf(context, it) }

        private val HEADSETS = setOf(
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLE_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET,
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES,
        )

        private val SWITCH_BLUE = 0xFF0063FC.toInt()

        fun lowBattery(context: Context, level: Int, save: () -> Unit) = LiveItem(
            BATTERY, Kind.STATUS, context.getString(R.string.battery_low), context.getString(R.string.battery_low_text), short = "$level%",
            glyph = R.drawable.g_battery_low, accent = 0xFFFF3B30.toInt(), alert = true, ttlMs = 9000,
            actions = listOf(LiveAction(context.getString(R.string.battery_saving), R.drawable.g_power, 0xFFFFFFFF.toInt(), run = save)),
        )

        fun charging(context: Context, level: Int) = LiveItem(
            CHARGE, Kind.STATUS, context.getString(R.string.charging), context.getString(R.string.charging_text),
            short = "$level%", glyph = R.drawable.g_bolt, accent = 0xFF3FD07F.toInt(), progress = level / 100f, ttlMs = 5000,
        )
    }
}
