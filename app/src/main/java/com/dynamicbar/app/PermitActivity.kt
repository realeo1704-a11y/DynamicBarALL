package com.dynamicbar.app

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Bundle
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Asks for a permission at the moment Siri needs it for the first time. */
class PermitActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val wanted = intent.getStringArrayExtra(WANTED) ?: return finish()
        if (savedInstanceState == null) requestPermissions(wanted, 1)
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) = finish()

    override fun onDestroy() {
        if (isFinishing) waiting?.countDown()
        super.onDestroy()
    }

    companion object {
        private const val WANTED = "wanted"
        private var waiting: CountDownLatch? = null

        fun has(context: Context, permission: String) = context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

        /** Whether [wanted] may be used, asking first if need be. Not from the main thread: it waits for the user. */
        fun ask(context: Context, vararg wanted: String): Boolean {
            if (wanted.all { has(context, it) }) return true
            val latch = CountDownLatch(1).also { waiting = it }
            context.startActivity(Intent(context, PermitActivity::class.java).putExtra(WANTED, wanted).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION))
            latch.await(90, TimeUnit.SECONDS)
            return wanted.all { has(context, it) }
        }
    }
}
