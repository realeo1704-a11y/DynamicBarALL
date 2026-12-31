package com.dynamicbar.app

import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Person
import android.content.Intent
import android.graphics.Bitmap
import android.os.Looper
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.provider.Settings
import android.service.notification.StatusBarNotification
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowUserManager

/** What someone keeps in the Secure Folder, or on a locked phone, is not for the bar to tell. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 34, 36], application = Application::class)
class PrivacyTest {
    private val app get() = RuntimeEnvironment.getApplication()
    private val center = LiveCenter.shared
    private val prefs by lazy { Prefs(app) }
    private lateinit var source: NotificationSource

    private val me: UserHandle = Process.myUserHandle()
    private fun user(number: Int): UserHandle = UserHandle.getUserHandleForUid(number * 100_000 + 10_123)
    private val folder = user(150)

    /** Words that must never be seen. */
    private val secrets = listOf("Giulia", "surprise", "482913", "secret", "Via Roma")

    @Before fun start() {
        center.removeAll("")
        // Without an importance of their own, which nobody gives them here, messages have to be asked for.
        prefs.setMode("com.instagram.android", Prefs.ALWAYS)
        shadowOf(app.packageManager).installPackage(android.content.pm.PackageInfo().apply {
            packageName = "com.instagram.android"
            applicationInfo = android.content.pm.ApplicationInfo().apply { packageName = "com.instagram.android"; name = "Instagram"; nonLocalizedLabel = "Instagram" }
        })
        source = Robolectric.buildService(NotificationSource::class.java).create().get()
        source.onListenerConnected()
        idle()
    }

    @After fun stop() = source.onListenerDisconnected()

    private fun idle() = shadowOf(Looper.getMainLooper()).idle()
    private fun tap(name: String): PendingIntent = PendingIntent.getActivity(app, name.hashCode(), Intent(name), PendingIntent.FLAG_IMMUTABLE)
    private fun builder(title: String, text: String, ongoing: Boolean = false) = Notification.Builder(app, "c").setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle(title).setContentText(text).setOngoing(ongoing).setContentIntent(tap("open"))

    @Suppress("DEPRECATION")
    private fun post(b: Notification.Builder, from: UserHandle, id: Int = 1, pkg: String = "com.instagram.android"): LiveItem? {
        val sbn = StatusBarNotification(pkg, pkg, id, null, 10_123, 1, 0, b.build(), from, System.currentTimeMillis())
        source.onNotificationPosted(sbn); idle()
        return center["note:" + sbn.key]
    }

    private fun assertTellsNothing(item: LiveItem) {
        val said = listOf(item.title, item.text, item.short, item.actions.joinToString { it.label }, item.covered.toString()).joinToString()
        for (word in secrets) assertFalse("$word in $said", said.contains(word, ignoreCase = true))
    }

    private val message get() = builder("Giulia Rossi", "The surprise is at eight").setLargeIcon(Bitmap.createBitmap(8, 8, Bitmap.Config.ARGB_8888))
        .addAction(Notification.Action.Builder(null, "Like the secret", tap("like")).build())

    @Test fun `a message from the secure folder only says which app it is`() {
        val item = post(message, folder)!!
        assertTellsNothing(item)
        assertEquals("Instagram", item.title)
        assertEquals(app.getString(R.string.covered), item.text)
        assertTrue(item.actions.isEmpty())
        // Touching it still leads to the app, behind the lock of the folder.
        assertEquals("open", shadowOf(item.open).savedIntent.action)
        // The same app outside the folder speaks as before.
        assertEquals("Giulia Rossi", post(message, me)!!.title)
    }

    @Test fun `codes, calls and downloads of the folder say nothing either`() {
        val code = post(builder("Bank", "Your verification code is 482913"), folder)!!
        assertTellsNothing(code)
        val person = Person.Builder().setName("Giulia").build()
        val call = post(builder("Giulia", "Incoming call", ongoing = true).setCategory(Notification.CATEGORY_CALL).setFullScreenIntent(tap("fs"), true)
            .setStyle(Notification.CallStyle.forIncomingCall(person, tap("no"), tap("yes"))), folder, 2)!!
        assertTellsNothing(call)
        assertEquals("the call can be taken", listOf(R.drawable.g_call_end, R.drawable.g_call), call.actions.map { it.glyph })
        val file = post(builder("secret.zip", "to Giulia", ongoing = true).setProgress(100, 40, false), folder, 3)!!
        assertTellsNothing(file)
        assertEquals(0.4f, file.progress!!, 0.001f)
        assertEquals("40%", file.short)
        assertTellsNothing(post(builder("Via Roma", "in 1.2 km turn left", ongoing = true).setCategory(Notification.CATEGORY_NAVIGATION), folder, 4)!!)
    }

    @Test fun `it can be shown or left out`() {
        prefs.set(Prefs.PROFILES, Prefs.UNCOVER); idle()
        // Not as long as Android calls the folder locked.
        assertTellsNothing(post(message, folder)!!)
        shadowOf(app.getSystemService(UserManager::class.java)).run { addUser(150, "Secure Folder", 0); setUserState(folder, ShadowUserManager.UserState.STATE_RUNNING_UNLOCKED) }
        assertEquals("Giulia Rossi", post(message, folder)!!.title)
        prefs.set(Prefs.PROFILES, Prefs.SKIP); idle()
        assertNull(post(message, folder))
        assertEquals("Giulia Rossi", post(message, me)!!.title)
    }

    @Test fun `a second messenger is not a secret`() {
        for (twin in listOf(95, 999)) assertEquals("Giulia Rossi", post(message, user(twin))!!.title)
        assertEquals("a work profile is", "Instagram", post(message, user(10))!!.title)
    }

    /** What the bar shows while the phone is locked. */
    private fun onLockScreen(): List<LiveItem> {
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(true)
        val bar = Robolectric.buildService(BarService::class.java).create()
        BarService::class.java.getDeclaredMethod("onServiceConnected").apply { isAccessible = true }.invoke(bar.get())
        idle()
        val view = BarService::class.java.getDeclaredField("view").apply { isAccessible = true }.get(bar.get())
        @Suppress("UNCHECKED_CAST")
        val items = BarView::class.java.getDeclaredField("items").apply { isAccessible = true }.get(view) as List<LiveItem>
        bar.destroy()
        shadowOf(app.getSystemService(KeyguardManager::class.java)).setKeyguardLocked(false)
        return items
    }

    @Test fun `the lock screen tells that there is a message, but not which`() {
        post(message, me); post(message, folder)
        val seen = onLockScreen()
        assertEquals(2, seen.size)
        seen.forEach(::assertTellsNothing)
        assertEquals(setOf("Instagram"), seen.map { it.title }.toSet())
    }

    @Test fun `the lock screen stays empty if the app or the user want it so`() {
        post(message.setVisibility(Notification.VISIBILITY_SECRET), me)
        assertTrue(onLockScreen().isEmpty())
        post(message, me, 2)
        assertEquals(1, onLockScreen().size)
        Settings.Secure.putInt(app.contentResolver, "lock_screen_show_notifications", 0)
        assertTrue(onLockScreen().isEmpty())
    }
}
