package com.dynamicbar.app

import android.app.Activity
import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.LocaleList
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** English for everyone, Italian for those who speak it, and nothing left behind in the other language. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "en-w360dp-h780dp-xhdpi", application = Application::class)
class LanguageTest {
    private val app get() = RuntimeEnvironment.getApplication()

    private fun speaking(tags: String): Context =
        app.createConfigurationContext(Configuration(app.resources.configuration).apply { setLocales(LocaleList.forLanguageTags(tags)) })

    private val names = R.string::class.java.fields.associate { it.name to it.getInt(null) }
    /** Texts that are rightly the same in both. */
    private val same = setOf("app_name", "style_color", "style_one", "style_origin", "style_harmony", "style_ios", "siri", "language_en", "language_it")

    @Test fun `every text has both languages and the same blanks to fill`() {
        val en = speaking("en"); val it = speaking("it")
        val blanks = Regex("%\\d\\$[a-z]")
        assertTrue(names.size > 170)
        for ((name, id) in names) {
            val a = en.getString(id); val b = it.getString(id)
            assertTrue(name, a.isNotBlank() && b.isNotBlank())
            assertEquals(name, blanks.findAll(a).map { m -> m.value }.toList(), blanks.findAll(b).map { m -> m.value }.toList())
            assertTrue("$name looks Italian: $a", name in same || !Regex("[àèéìòù]|\\b(il|la|le|di|una|per|con|che|sono|della|tocca|scorri)\\b", RegexOption.IGNORE_CASE).containsMatchIn(a))
        }
        val equal = names.filter { (name, id) -> name !in same && en.getString(id) == it.getString(id) }.keys
        assertEquals("only these read the same", setOf("try_timer", "try_download", "try_ride", "hotspot_short", "wifi_short", "panel_minutes"), equal)
    }

    @Test fun `phones in other languages get English`() {
        assertEquals("What to show", speaking("fr").getString(R.string.sources_title))
        assertEquals("What to show", speaking("en-GB").getString(R.string.sources_title))
        assertEquals("Cosa mostrare", speaking("it-CH").getString(R.string.sources_title))
        // With more than one language the first that the app knows wins, as when English is chosen on an Italian phone.
        assertEquals("What to show", speaking("en,it-IT").getString(R.string.sources_title))
        assertEquals("What to show", speaking("en-US,it-IT,fr-FR").getString(R.string.sources_title))
        assertEquals("Cosa mostrare", speaking("fr-FR,it-IT,en-US").getString(R.string.sources_title))
    }

    private fun texts(view: View, out: ArrayList<TextView> = ArrayList()): List<TextView> {
        if (view is TextView) out += view
        if (view is ViewGroup) for (i in 0 until view.childCount) texts(view.getChildAt(i), out)
        return out
    }

    private fun screens(visit: (String, Activity) -> Unit) {
        val open = MainActivity::class.java.getDeclaredMethod("open", Int::class.java, Boolean::class.java).apply { isAccessible = true }
        for (style in Style.entries) for (tab in 0..2) {
            Prefs(app).style = style
            val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
            open.invoke(main, tab, false)
            visit("${style.key} $tab", main)
        }
        for (type in listOf(StyleActivity::class.java, AppsActivity::class.java, FavoritesActivity::class.java)) visit(type.simpleName, Robolectric.buildActivity(type).setup().get())
    }

    /** Lays the screen out and tells which words are cut off. */
    private fun cut(a: Activity): List<String> {
        shadowOf(Looper.getMainLooper()).idle()
        val root = a.window.decorView
        root.measure(View.MeasureSpec.makeMeasureSpec(720, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1560, View.MeasureSpec.EXACTLY))
        root.layout(0, 0, 720, 1560)
        return texts(root).filter { t -> t.isShown && t.layout != null && (0 until t.layout.lineCount).any { t.layout.getEllipsisCount(it) > 0 } }.map { it.text.toString() }
    }

    private fun check(foreign: Context) {
        val others = names.filter { (name, id) -> name !in same && foreign.getString(id) != app.getString(id) }.values.map(foreign::getString).toSet()
        val faults = ArrayList<String>()
        screens { name, a ->
            texts(a.window.decorView).filter { it.text.toString() in others }.forEach { faults += "$name, other language: ${it.text}" }
            cut(a).forEach { faults += "$name, cut off: $it" }
        }
        assertTrue(faults.distinct().joinToString("\n", "\n"), faults.isEmpty())
    }

    @Test fun `every screen is all English and nothing is cut off`() = check(speaking("it"))

    @Test @Config(qualifiers = "it-w360dp-h780dp-xhdpi") fun `every screen is all Italian and nothing is cut off`() = check(speaking("en"))

    private fun choice(a: Activity, name: Int) = texts(a.window.decorView).firstOrNull { it.text == a.getString(name) && it.isClickable }

    @Test fun `the language can be chosen in the app`() {
        val main = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        val manager = app.getSystemService(LocaleManager::class.java)
        assertTrue(choice(main, R.string.language_auto)!!.isSelected)
        choice(main, R.string.language_it)!!.performClick()
        assertEquals("it", manager.applicationLocales.toLanguageTags())
        assertTrue(choice(main, R.string.language_it)!!.isSelected)
        // Chosen in the settings of Android, for one country alone.
        manager.applicationLocales = LocaleList.forLanguageTags("en-GB")
        val again = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(choice(again, R.string.language_en)!!.isSelected)
        choice(again, R.string.language_auto)!!.performClick()
        assertTrue(manager.applicationLocales.isEmpty)
    }

    @Test @Config(sdk = [31]) fun `before Android 13 there is nothing to choose`() =
        assertNull(choice(Robolectric.buildActivity(MainActivity::class.java).setup().get(), R.string.language_it))
}
