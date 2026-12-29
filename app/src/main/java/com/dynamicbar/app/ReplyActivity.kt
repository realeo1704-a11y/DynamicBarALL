package com.dynamicbar.app

import android.app.Activity
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.Context
import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowInsets
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Toast

/** One line above the keyboard to answer a message, over whatever app is open. */
class ReplyActivity : Activity() {

    private lateinit var field: EditText

    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val target = intent.getParcelableExtra<PendingIntent>(TARGET) ?: return finish()
        val inputs = intent.getParcelableArrayExtra(INPUTS).orEmpty().filterIsInstance<RemoteInput>().toTypedArray()
        val dp = resources.displayMetrics.density
        fun px(value: Int) = (value * dp).toInt()

        field = EditText(this).apply {
            background = null
            hint = getString(R.string.reply_to, intent.getStringExtra(NAME))
            textSize = 16f
            setTextColor(0xFFFFFFFF.toInt())
            setHintTextColor(0x80FFFFFF.toInt())
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES or InputType.TYPE_TEXT_FLAG_AUTO_CORRECT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 4
            imeOptions = EditorInfo.IME_ACTION_SEND
        }
        val send = ImageView(this).apply {
            setImageResource(R.drawable.g_send)
            setPadding(px(11), px(11), px(11), px(11))
            contentDescription = getString(R.string.send)
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF1677FF.toInt()) }
            setOnClickListener { send(target, inputs) }
        }
        val bar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(px(18), px(6), px(6), px(6))
            background = GradientDrawable().apply { cornerRadius = 28 * dp; setColor(0xFF17181C.toInt()); setStroke(px(1), 0x337A7A7A) }
            addView(field, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
            addView(send, LinearLayout.LayoutParams(px(44), px(44)))
            isClickable = true
        }
        window.setDecorFitsSystemWindows(false)
        setContentView(FrameLayout(this).apply {
            setBackgroundColor(0x59000000)
            setOnClickListener { finish() }
            addView(bar, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT, Gravity.BOTTOM).apply { setMargins(px(12), 0, px(12), px(10)) })
            setOnApplyWindowInsetsListener { v, insets ->
                val room = insets.getInsets(WindowInsets.Type.ime() or WindowInsets.Type.systemBars())
                v.setPadding(room.left, 0, room.right, room.bottom)
                WindowInsets.CONSUMED
            }
        })
        field.requestFocus()
        field.post { window.insetsController?.show(WindowInsets.Type.ime()) }
    }

    private fun send(target: PendingIntent, inputs: Array<RemoteInput>) {
        val text = field.text.trim()
        if (text.isEmpty()) return
        val answer = Intent()
        val results = Bundle().apply { inputs.filter(RemoteInput::getAllowFreeFormInput).forEach { putCharSequence(it.resultKey, text) } }
        RemoteInput.addResultsToIntent(inputs, answer, results)
        try {
            target.send(this, 0, answer)
        } catch (_: PendingIntent.CanceledException) {
            Toast.makeText(this, R.string.reply_failed, Toast.LENGTH_LONG).show()
        }
        finish()
    }

    companion object {
        private const val NAME = "name"
        private const val TARGET = "target"
        private const val INPUTS = "inputs"

        fun intent(context: Context, name: String, target: PendingIntent, inputs: Array<RemoteInput>): Intent =
            Intent(context, ReplyActivity::class.java).putExtra(NAME, name).putExtra(TARGET, target).putExtra(INPUTS, inputs)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }
}
