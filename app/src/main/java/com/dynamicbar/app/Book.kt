package com.dynamicbar.app

import android.app.Notification
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.CalendarContract
import android.provider.ContactsContract
import java.text.DateFormat
import java.util.Date

/** The people, dates and messages Siri may look up when it is asked about them. */
class Book(private val context: Context) {

    class Person(val name: String, val number: String, val kind: String)

    /** Numbers of everybody whose name contains [name], best match first. */
    fun people(name: String): List<Person> {
        val found = ArrayList<Person>()
        val uri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
        val fields = arrayOf(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME, ContactsContract.CommonDataKinds.Phone.NUMBER, ContactsContract.CommonDataKinds.Phone.TYPE)
        context.contentResolver.query(uri, fields, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val kind = ContactsContract.CommonDataKinds.Phone.getTypeLabel(context.resources, c.getInt(2), "").toString()
                found += Person(c.getString(0) ?: continue, c.getString(1) ?: continue, kind)
            }
        }
        return pick(name, found)
    }

    /** What is in the calendar during the next [days] days. */
    fun events(days: Int): String {
        val now = System.currentTimeMillis()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { ContentUris.appendId(it, now); ContentUris.appendId(it, now + days * 86_400_000L) }.build()
        val fields = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY, CalendarContract.Instances.EVENT_LOCATION)
        val out = StringBuilder()
        context.contentResolver.query(uri, fields, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { c ->
            while (c.moveToNext() && out.length < 3000) {
                val at = Date(c.getLong(1))
                val time = if (c.getInt(2) == 1) DateFormat.getDateInstance(DateFormat.FULL).format(at) else DateFormat.getDateTimeInstance(DateFormat.FULL, DateFormat.SHORT).format(at)
                out.append("$time: ${c.getString(0)}${c.getString(3)?.takeIf { it.isNotBlank() }?.let { " ($it)" }.orEmpty()}\n")
            }
        }
        return out.toString().ifEmpty { "Nothing in the calendar." }
    }

    /** A notification as Siri may know it. */
    class Note(val key: String, val app: String, val pkg: String, val title: String, val text: String, private val reply: Notification.Action?) {
        val answerable get() = reply != null

        fun answer(context: Context, text: String): Boolean {
            val action = reply ?: return false
            val inputs = action.remoteInputs ?: return false
            val filled = Intent()
            RemoteInput.addResultsToIntent(inputs, filled, Bundle().apply { inputs.filter(RemoteInput::getAllowFreeFormInput).forEach { putCharSequence(it.resultKey, text) } })
            return try { action.actionIntent.send(context, 0, filled); true } catch (_: PendingIntent.CanceledException) { false }
        }

        companion object {
            /** Null for what is no message to the user, or not for everybody's eyes. */
            fun of(key: String, app: String, pkg: String, n: Notification): Note? {
                if (n.visibility == Notification.VISIBILITY_SECRET || n.flags and (Notification.FLAG_ONGOING_EVENT or Notification.FLAG_GROUP_SUMMARY) != 0) return null
                val title = n.extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty().trim()
                val text = (n.extras.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: n.extras.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty().trim()
                if (title.isEmpty() && text.isEmpty()) return null
                return Note(key, app, pkg, title, text.take(500), n.actions.orEmpty().firstOrNull { a -> a.actionIntent != null && a.remoteInputs.orEmpty().any(RemoteInput::getAllowFreeFormInput) })
            }
        }
    }

    companion object {
        fun pick(name: String, all: List<Person>): List<Person> {
            val wish = Hands.plain(name)
            if (wish.isEmpty()) return emptyList()
            fun rank(p: Person): Int { val n = Hands.plain(p.name); return when { n == wish -> 0; p.name.split(' ').any { Hands.plain(it) == wish } -> 1; n.startsWith(wish) -> 2; wish in n -> 3; else -> 9 } }
            return all.map { rank(it) to it }.filter { it.first < 9 }.sortedBy { it.first }.map { it.second }.distinctBy { it.name + it.number.filter(Char::isDigit) }.take(8)
        }
    }
}
