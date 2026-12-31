package com.dynamicbar.app

import android.app.Application
import android.graphics.RectF
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** First steps, cameras and updates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [31, 35], qualifiers = "w360dp-h780dp-xhdpi", application = Application::class)
class SetupTest {
    private val app = RuntimeEnvironment.getApplication()
    private val prefs = Prefs(app)

    private fun words(v: View): List<TextView> = if (v is TextView) listOf(v) else if (v is ViewGroup) (0 until v.childCount).flatMap { words(v.getChildAt(it)) } else emptyList()
    private fun opened() = generateSequence { shadowOf(app).nextStartedActivity }.map { it.component?.className?.substringAfterLast('.') }.toList()

    @Test fun `the first steps are shown once, to those who had the app before as well`() {
        prefs.style = Style.ONE
        Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(listOf("SetupActivity"), opened())
        val setup = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        fun tap(id: Int) = words(setup.window.decorView).first { it.text == app.getString(id) }.performClick()
        tap(R.string.first_next)
        words(setup.window.decorView).first { it.text == "iOS" }.let { (it.parent.parent as View).performClick() }
        assertEquals(Style.IOS, prefs.style)
        tap(R.string.first_next)
        words(setup.window.decorView).first { it.text == app.getString(R.string.eye_pill) }.let { (it.parent as View).performClick() }
        assertEquals(Eye.PILL, Eye.of(prefs))
        tap(R.string.first_next); tap(R.string.first_later); tap(R.string.first_start)
        assertTrue(setup.isFinishing)
        opened()
        Robolectric.buildActivity(MainActivity::class.java).setup()
        assertEquals(emptyList<String>(), opened())
    }

    @Test fun `whoever skips it is not asked again`() {
        val setup = Robolectric.buildActivity(SetupActivity::class.java).setup().get()
        words(setup.window.decorView).first { it.text == app.getString(R.string.first_skip) }.performClick()
        assertTrue(setup.isFinishing && prefs.number(Prefs.SETUP) == SetupActivity.VERSION)
    }

    @Test fun `every camera has its place`() {
        val found = RectF(169f, 9f, 191f, 31f)
        for (eye in Eye.entries) {
            val r = eye.place(null, 360f, 40f, 1f)
            if (eye == Eye.AUTO || eye == Eye.NONE) { assertNull(r); continue }
            assertTrue("$eye $r", r!!.left >= 0 && r.right <= 360 && r.top >= 0)
            assertEquals(eye.hangs, r.top == 0f)
            assertEquals("$eye", eye.side == 0, BarView.cameraInCapsule(BarPlace(360, 780, 40, 20, r, false, false)) != null)
        }
        // The phone knows best where the middle is, the user how large it is.
        assertEquals(found, Eye.AUTO.place(found, 360f, 40f, 1f))
        assertEquals(20f, Eye.DOT.place(found, 360f, 60f, 1f)!!.centerY(), 0.01f)
        assertEquals(60f, Eye.PILL.place(found, 360f, 40f, 1f, dw = 10)!!.width(), 0.01f)
        assertNull(Eye.NONE.place(found, 360f, 40f, 1f))
    }

    private fun release(tag: String, name: String = "", file: String = "app-release.apk", url: String = "https://github.com/a/b/releases/download/x/app.apk", pre: Boolean = false) = JSONObject()
        .put("tag_name", tag).put("name", name).put("body", "## News\n- **Cameras** and [more](https://x.y)").put("prerelease", pre)
        .put("assets", JSONArray().put(JSONObject().put("name", "notes.txt")).put(JSONObject().put("name", file).put("size", 9).put("digest", "sha256:AB").put("browser_download_url", url)))

    @Test fun `only a newer version is offered`() {
        assertEquals("6.10", Updates.read(release("v6.10"), "6.9")!!.version)
        assertEquals("6.3", Updates.read(release("v0.1.2", file = "DynamicBar-6.3.apk"), "6.2")!!.version)
        assertEquals("7.0", Updates.read(release("latest", name = "Dynamic Bar 7.0"), "6.2")!!.version)
        for (same in listOf("v6.2", "v0.1.2", "6.2.0", "nightly")) assertNull(same, Updates.read(release(same), "6.2"))
        assertNull(Updates.read(release("v9.0", pre = true), "6.2"))
        // Never from anywhere else.
        assertNull(Updates.read(release("v9.0", url = "https://github.com.evil.net/x.apk"), "6.2"))
        assertNull(Updates.read(JSONObject().put("tag_name", "v9.0").put("assets", JSONArray()), "6.2"))
        val news = Updates.read(release("v6.3"), "6.2")!!
        assertEquals("News\n• Cameras and more", news.notes)
        assertEquals("AB", news.sha256)
    }

    @Test fun `it looks now and then, and not before the first steps are done`() {
        assertFalse(Updates.due(prefs))
        prefs.set(Prefs.SETUP, 1)
        assertTrue(Updates.due(prefs))
        prefs.store.edit().putLong(Prefs.UPDATE_LOOKED, System.currentTimeMillis() - 3_600_000).commit()
        assertFalse(Updates.due(prefs))
        prefs.store.edit().putLong(Prefs.UPDATE_LOOKED, 0).commit()
        prefs.set(Prefs.UPDATES, false)
        assertFalse(Updates.due(prefs))
        assertNotNull(Robolectric.buildActivity(UpdateActivity::class.java, UpdateActivity.intent(app, Updates.News("6.3", "https://github.com/x", 1, null, "News"))).setup().get())
    }
}
