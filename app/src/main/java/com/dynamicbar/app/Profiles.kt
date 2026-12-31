package com.dynamicbar.app

import android.content.Context
import android.content.pm.LauncherApps
import android.os.Build
import android.os.Process
import android.os.UserHandle
import android.os.UserManager

/**
 * Samsung's Secure Folder, the Private Space of Android and a work profile are users of their own beside the one of
 * the phone, and every notification tells which user it belongs to. What is in there is not for everyone's eyes.
 */
class Profiles(private val context: Context) {
    private val users = context.getSystemService(UserManager::class.java)
    private val known = HashMap<UserHandle, Boolean>()

    /** Whether [user] is a place to keep things apart. A second copy of a messenger has a user too, but hides nothing. */
    fun isApart(user: UserHandle) = user != Process.myUserHandle() && known.getOrPut(user) { !isTwin(user) }

    private fun isTwin(user: UserHandle): Boolean {
        // The hash code of a user is its number, and makers give their app twins always the same ones.
        if (user.hashCode() in TWINS) return true
        if (Build.VERSION.SDK_INT < 35) return false
        return runCatching { context.getSystemService(LauncherApps::class.java).getLauncherUserInfo(user)?.userType == TWIN_TYPE }.getOrDefault(false)
    }

    /** Locked or paused, as far as Android tells. It says nothing about the lock Samsung puts on the folder by itself. */
    fun isShut(user: UserHandle) = runCatching { users.isQuietModeEnabled(user) || !users.isUserUnlocked(user) }.getOrDefault(false)

    private companion object {
        /** Dual Messenger of Samsung; the clones of Xiaomi, OPPO, OnePlus and vivo. */
        val TWINS = setOf(95, 999)
        const val TWIN_TYPE = "android.os.usertype.profile.CLONE"
    }
}
