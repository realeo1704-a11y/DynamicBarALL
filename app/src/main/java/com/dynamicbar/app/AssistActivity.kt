package com.dynamicbar.app

import android.app.Activity
import android.content.Intent
import android.os.Bundle

/** What the phone starts when its assistant button is held and this app is the one chosen for it. */
class AssistActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (BarService.running && BarService.call()) { finish(); overridePendingTransition(0, 0); return }
        startActivity(Intent(this, SiriPage::class.java))
        finish()
    }
}
