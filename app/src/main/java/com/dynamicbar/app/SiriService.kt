package com.dynamicbar.app

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Display
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Siri's eyes and hands. A service of its own, so that the bar itself keeps knowing nothing of what
 * is on the screen: only who wants Siri to use the phone turns this one on. It looks only while
 * Siri is doing something it was asked for.
 */
class SiriService : AccessibilityService() {

    override fun onServiceConnected() { instance = this }
    override fun onAccessibilityEvent(event: AccessibilityEvent) = Unit
    override fun onInterrupt() = Unit

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        return super.onUnbind(intent)
    }

    /** A picture of the screen for the glass to look through. It is drawn, never kept or sent. */
    fun picture(then: (Bitmap?) -> Unit) = try {
        takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
            override fun onSuccess(shot: ScreenshotResult) {
                // Without a picture the glass is only plainer.
                val picture = runCatching { Bitmap.wrapHardwareBuffer(shot.hardwareBuffer, shot.colorSpace) }.getOrNull()
                shot.hardwareBuffer.close()
                then(picture)
            }

            override fun onFailure(errorCode: Int) = then(null)
        })
    } catch (_: SecurityException) {
        then(null)
    }

    /** One thing on the screen that can be used, with the number the model knows it by. */
    class Item(val node: AccessibilityNodeInfo, val label: String, val field: Boolean, val button: Boolean = false)

    /** What is on the screen in words. [items] are the things that can be used, by number. */
    class Sight(val app: String, val text: String, val items: List<Item>) {
        /** What has been typed so far, for the question before it is sent. */
        val typed get() = items.lastOrNull { it.field && !it.node.isShowingHintText && !it.node.text.isNullOrBlank() }?.node?.text?.toString().orEmpty()
    }

    fun look(): Sight? {
        val root = rootInActiveWindow ?: return null
        val items = ArrayList<Item>()
        val out = StringBuilder()
        walk(root, items, out, 0)
        return Sight(root.packageName?.toString().orEmpty(), out.toString(), items)
    }

    private fun walk(node: AccessibilityNodeInfo, items: ArrayList<Item>, out: StringBuilder, depth: Int) {
        if (!node.isVisibleToUser || depth > 60 || out.length > MOST) return
        val at = Rect().also(node::getBoundsInScreen)
        if (at.width() < 2 || at.height() < 2) return
        val kind = node.className?.toString().orEmpty().substringAfterLast('.')
        when {
            // Passwords are neither read nor written.
            node.isPassword -> out.append("(password field: only the user may fill it in)\n")
            node.isEditable -> {
                val hint = node.hintText?.toString().orEmpty()
                val value = if (node.isShowingHintText) "" else node.text?.toString().orEmpty()
                val label = listOf(hint, node.contentDescription?.toString().orEmpty(), node.viewIdResourceName?.substringAfterLast('/').orEmpty()).firstOrNull(String::isNotBlank).orEmpty()
                items += Item(node, label, field = true)
                out.append("[${items.size}] field \"${label.short()}\" contains \"${value.short()}\"\n")
            }
            node.isClickable || node.isLongClickable || node.isCheckable -> {
                val label = words(node).ifBlank { "" }
                items += Item(node, label, field = false, button = kind.contains("Button"))
                val id = if (label.isBlank()) node.viewIdResourceName?.substringAfterLast('/').orEmpty() else ""
                val state = buildString {
                    @Suppress("DEPRECATION") // Its successor needs Android 16.
                    if (node.isCheckable) append(if (node.isChecked) " (on)" else " (off)")
                    if (node.isSelected) append(" (selected)")
                    if (!node.isEnabled) append(" (disabled)")
                }
                out.append("[${items.size}] ${if (kind.contains("Button")) "button" else "item"} \"${label.ifBlank { id }.short()}\"$state\n")
                // Rows may hold buttons of their own.
                for (i in 0 until node.childCount) node.getChild(i)?.let { useful(it, items, out, depth + 1) }
            }
            else -> {
                val own = (node.text ?: node.contentDescription)?.toString()?.trim().orEmpty()
                if (own.isNotEmpty()) out.append("text \"${own.short()}\"\n")
                if (node.isScrollable) out.append("(this part scrolls)\n")
                for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, items, out, depth + 1) }
            }
        }
    }

    /** Inside something whose words have been told already only what can be used counts. */
    private fun useful(node: AccessibilityNodeInfo, items: ArrayList<Item>, out: StringBuilder, depth: Int) {
        if (node.isClickable || node.isEditable || node.isPassword) return walk(node, items, out, depth)
        if (depth < 60) for (i in 0 until node.childCount) node.getChild(i)?.let { useful(it, items, out, depth + 1) }
    }

    private fun words(node: AccessibilityNodeInfo, depth: Int = 0): String {
        if (node.isPassword) return ""
        val own = (node.contentDescription ?: node.text)?.toString()?.trim().orEmpty()
        if (own.isNotEmpty() || depth > 12) return own
        return (0 until node.childCount).mapNotNull(node::getChild).filter { it.isVisibleToUser && !it.isEditable }.map { words(it, depth + 1) }.filter(String::isNotEmpty).distinct().joinToString(", ")
    }

    private fun String.short() = replace('\n', ' ').replace('"', '\'').let { if (it.length > 160) it.take(157) + "…" else it }

    fun tap(item: Item, long: Boolean = false): Boolean {
        val action = if (long) AccessibilityNodeInfo.ACTION_LONG_CLICK else AccessibilityNodeInfo.ACTION_CLICK
        if (item.node.performAction(action)) return true
        val at = Rect().also(item.node::getBoundsInScreen)
        return touch(at.exactCenterX(), at.exactCenterY(), at.exactCenterX(), at.exactCenterY(), if (long) 700 else 60)
    }

    fun type(item: Item, text: String): Boolean {
        item.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        return item.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) })
    }

    fun enter(item: Item): Boolean = item.node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)

    fun scroll(down: Boolean): Boolean {
        val part = rootInActiveWindow?.let(::scrolling)
        val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        if (part?.performAction(action) == true) return true
        val m = resources.displayMetrics
        val x = m.widthPixels / 2f
        val (from, to) = if (down) 0.72f to 0.34f else 0.40f to 0.78f
        return touch(x, m.heightPixels * from, x, m.heightPixels * to, 320)
    }

    /** The largest part that scrolls. */
    private fun scrolling(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var best: AccessibilityNodeInfo? = null
        var most = 0
        fun seek(node: AccessibilityNodeInfo, depth: Int) {
            if (depth > 40 || !node.isVisibleToUser) return
            if (node.isScrollable) { val r = Rect().also(node::getBoundsInScreen); val area = r.width() * r.height(); if (area > most) { most = area; best = node } }
            for (i in 0 until node.childCount) node.getChild(i)?.let { seek(it, depth + 1) }
        }
        seek(root, 0)
        return best
    }

    /** Not from the main thread: it waits until the finger is up again. */
    private fun touch(x0: Float, y0: Float, x1: Float, y1: Float, ms: Long): Boolean {
        val path = Path().apply { moveTo(x0, y0); if (x0 != x1 || y0 != y1) lineTo(x1, y1) }
        val done = CountDownLatch(1)
        var worked = false
        val sent = dispatchGesture(GestureDescription.Builder().addStroke(GestureDescription.StrokeDescription(path, 0, ms)).build(), object : GestureResultCallback() {
            override fun onCompleted(gesture: GestureDescription?) { worked = true; done.countDown() }
            override fun onCancelled(gesture: GestureDescription?) = done.countDown()
        }, Handler(Looper.getMainLooper()))
        return sent && done.await(3, TimeUnit.SECONDS) && worked
    }

    companion object {
        /** Null as long as the user has not turned it on. */
        @Volatile var instance: SiriService? = null
            private set

        /** Letters of a screen that the model gets to read. */
        private const val MOST = 6000
    }
}
