package com.dynamicbar.app

import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout

/** The looks at work, one below the other. Opens by itself until one has been chosen. */
class StyleActivity : Page() {

    private val stages = ArrayList<PreviewStage>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val page = subpage(R.string.style_choose, getString(R.string.style_help))
        Style.entries.forEach { offer(page, it) }
    }

    private fun offer(page: LinearLayout, style: Style) {
        val used = prefs.style == style
        val ink = if (used) R.color.on_soft else R.color.ink
        val card = column().apply {
            background = ripple(shape(if (used) R.color.soft else R.color.card, 34f))
            setPadding(px(8), px(8), px(8), px(16))
            setOnClickListener { choose(style) }
        }
        val stage = PreviewStage(this, prefs, style)
        stages += stage
        card.addView(stage, LinearLayout.LayoutParams(MATCH_PARENT, px(226)))
        val line = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(px(12), px(14), px(8), 0) }
        line.addView(column().apply {
            addView(label(getString(style.title), 20f, ink, 700))
            addView(label(getString(style.text), 13f, if (used) ink else R.color.ink2), row(top = 3))
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        line.addView(pill(getString(if (used) R.string.style_used else R.string.style_use), strong = !used) { choose(style) }, LinearLayout.LayoutParams(WRAP_CONTENT, px(42)).apply { marginStart = px(12) })
        card.addView(line)
        page.addView(card, row(top = 14))
    }

    private fun choose(style: Style) {
        prefs.style = style
        finish()
    }

    override fun onResume() {
        super.onResume()
        stages.forEach(PreviewStage::perform)
    }

    override fun onPause() {
        stages.forEach(PreviewStage::rest)
        super.onPause()
    }
}
