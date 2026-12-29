package com.dynamicbar.app

import android.app.Activity
import android.app.KeyguardManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle

/** Asks for the unlock before opening an app from the lock screen island. */
class UnlockActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        val next = intent.getParcelableExtra<PendingIntent>(NEXT) ?: return finish()
        getSystemService(KeyguardManager::class.java).requestDismissKeyguard(this, object : KeyguardManager.KeyguardDismissCallback() {
            override fun onDismissSucceeded() {
                BarService.launch(this@UnlockActivity, next)
                finish()
            }

            override fun onDismissCancelled() = finish()
            override fun onDismissError() = finish()
        })
    }

    companion object {
        private const val NEXT = "next"

        fun intent(context: Context, next: PendingIntent): Intent =
            Intent(context, UnlockActivity::class.java).putExtra(NEXT, next).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
