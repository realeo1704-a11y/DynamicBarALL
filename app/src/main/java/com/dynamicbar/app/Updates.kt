package com.dynamicbar.app

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.widget.Toast
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/** Looks on GitHub whether there is a newer version, fetches it and hands it to Android to install. */
object Updates {
    private const val WHERE = "https://api.github.com/repos/realeo1704-a11y/dynamicbarall/releases/latest"
    private const val PAUSE = 12 * 3_600_000L

    class News(val version: String, val apk: String, val size: Long, val sha256: String?, val notes: String)

    /** Whether it is time to look again. */
    fun due(prefs: Prefs) = prefs.on(Prefs.UPDATES) && prefs.number(Prefs.SETUP) > 0 && System.currentTimeMillis() - prefs.store.getLong(Prefs.UPDATE_LOOKED, 0) > PAUSE

    /** Not on the main thread. Null when there is nothing newer; throws when nobody answers. */
    fun look(context: Context): News? {
        val news = read(Brain.call(WHERE, null, null, null), current(context))
        Prefs(context).store.edit().putLong(Prefs.UPDATE_LOOKED, System.currentTimeMillis()).apply()
        return news
    }

    /** The number alone; [name] may have a word behind it. */
    fun current(context: Context): String = NUMBER.find(name(context))?.value.orEmpty()
    fun name(context: Context): String = own(context).versionName.orEmpty()

    /** The version stands in the tag, the title or the name of the file, wherever it is highest. */
    fun read(release: JSONObject, current: String): News? {
        if (release.optBoolean("draft") || release.optBoolean("prerelease")) return null
        val files = release.optJSONArray("assets") ?: return null
        val apk = List(files.length()) { files.getJSONObject(it) }.firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) } ?: return null
        val version = listOf(release.optString("tag_name"), release.optString("name"), apk.optString("name"))
            .flatMap { NUMBER.findAll(it).map(MatchResult::value).toList() }.maxWithOrNull(::compare) ?: return null
        val url = apk.optString("browser_download_url")
        if (compare(version, current) <= 0 || !url.startsWith("https://github.com/")) return null
        return News(version, url, apk.optLong("size"), apk.optString("digest").takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:"), plain(if (release.isNull("body")) "" else release.optString("body")))
    }
    private val NUMBER = Regex("\\d+(\\.\\d+)+")

    fun compare(a: String, b: String): Int {
        val x = a.split('.').map { it.toIntOrNull() ?: 0 }
        val y = b.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(x.size, y.size)) (x.getOrElse(i) { 0 }).compareTo(y.getOrElse(i) { 0 }).let { if (it != 0) return it }
        return 0
    }

    private fun plain(text: String) = text.replace(Regex("(?m)^#+\\s*"), "").replace(Regex("(?m)^[-*]\\s+"), "• ").replace(Regex("[*_`]{1,3}(\\S[^*_`\\n]*?)[*_`]{1,3}"), "$1").replace(Regex("\\[([^]]+)]\\([^)]*\\)"), "$1").trim().take(1500)

    class Refused(val text: Int) : Exception()

    /** Fetches the new version and makes sure that it is what it claims to be. Not on the main thread. */
    fun fetch(context: Context, news: News, progress: (Float) -> Unit): File {
        val file = File(context.cacheDir, "update.apk")
        val sum = MessageDigest.getInstance("SHA-256")
        val line = URL(news.apk).openConnection() as HttpURLConnection
        try {
            line.connectTimeout = 15_000
            line.readTimeout = 30_000
            if (line.responseCode != 200) throw Refused(R.string.update_failed)
            var done = 0L
            line.inputStream.use { from ->
                file.outputStream().use { to ->
                    val piece = ByteArray(64 * 1024)
                    while (true) {
                        val n = from.read(piece)
                        if (n < 0) break
                        to.write(piece, 0, n)
                        sum.update(piece, 0, n)
                        done += n
                        if (news.size > 0) progress((done.toFloat() / news.size).coerceIn(0f, 1f))
                    }
                }
            }
        } finally {
            line.disconnect()
        }
        if (news.sha256 != null && sum.digest().joinToString("") { "%02x".format(it) } != news.sha256.lowercase()) throw Refused(R.string.update_failed)
        val mine = own(context)
        val theirs = context.packageManager.getPackageArchiveInfo(file.path, PackageManager.GET_SIGNING_CERTIFICATES) ?: throw Refused(R.string.update_failed)
        if (theirs.packageName != context.packageName || theirs.longVersionCode <= mine.longVersionCode) throw Refused(R.string.update_failed)
        // Android would refuse it as well, but without saying why.
        if (signers(theirs) != signers(mine)) throw Refused(R.string.update_key)
        return file
    }

    private fun own(context: Context): PackageInfo = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_SIGNING_CERTIFICATES)
    private fun signers(info: PackageInfo) = info.signingInfo?.apkContentsSigners.orEmpty().map { it.toCharsString() }.toSet()

    /** Android asks once more, and then replaces the app. */
    fun install(context: Context, file: File) {
        val installer = context.packageManager.packageInstaller
        val id = installer.createSession(PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply { setAppPackageName(context.packageName) })
        installer.openSession(id).use { session ->
            session.openWrite("app", 0, file.length()).use { to -> file.inputStream().use { it.copyTo(to) }; session.fsync(to) }
            session.commit(PendingIntent.getBroadcast(context, id, Intent(context, InstallReceiver::class.java), PendingIntent.FLAG_MUTABLE or PendingIntent.FLAG_UPDATE_CURRENT).intentSender)
        }
    }
}

/** Hears from Android how the installation goes. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS, PackageInstaller.STATUS_FAILURE_ABORTED -> Unit
            else -> Toast.makeText(context, R.string.update_failed, Toast.LENGTH_LONG).show()
        }
    }
}
