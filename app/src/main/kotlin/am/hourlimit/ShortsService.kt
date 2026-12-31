package am.hourlimit

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Detects the YouTube Shorts player in the YouTube app (by view ids) and in Vivaldi (by the address bar)
 * and reports it to [Shorts]. Reads nothing else and acts only when asked to close Shorts.
 */
class ShortsService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var inShorts = false
    private var where = ""
    private var lastCheck = 0L

    // Events stop while a video just plays, so keep checking once a second while in Shorts.
    private val tick = object : Runnable {
        override fun run() {
            evaluate()
            if (inShorts) handler.postDelayed(this, TICK_MS)
        }
    }

    override fun onServiceConnected() {
        FileLog.init(this)
        Shorts.service = this
        FileLog.w("shorts service connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        FileLog.w("shorts service unbound")
        handler.removeCallbacks(tick)
        if (Shorts.service === this) Shorts.service = null
        Shorts.gone(this, System.currentTimeMillis())
        inShorts = false
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {
        FileLog.w("shorts service interrupted")
    }

    override fun onDestroy() {
        FileLog.w("shorts service destroyed")
        super.onDestroy()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        if (SystemClock.uptimeMillis() - lastCheck < DEBOUNCE_MS) return
        evaluate()
    }

    /** Look again after a pause: the player may still be there once a block screen or an ignore window is gone,
     *  and no event tells about it while the picture doesn't change. */
    fun recheckIn(ms: Long) {
        handler.postDelayed({ evaluate() }, ms)
    }

    private fun evaluate() {
        lastCheck = SystemClock.uptimeMillis()
        val found = try {
            detect()
        } catch (t: Throwable) {
            FileLog.e("shorts detect failed", t)
            null
        }
        val now = System.currentTimeMillis()
        if (found != null) {
            where = found
            Shorts.seen(this, now)
            if (!inShorts) {
                inShorts = true
                handler.removeCallbacks(tick)
                handler.postDelayed(tick, TICK_MS)
            }
        } else if (inShorts) {
            inShorts = false
            Shorts.gone(this, now)
        }
    }

    /** Returns YT or VIVALDI when the Shorts player is on screen, null otherwise. */
    private fun detect(): String? {
        if (!getSystemService(PowerManager::class.java).isInteractive) return null
        // The transparent picker/block screen doesn't become the active window, so ask directly.
        if (Shorts.covered || Shorts.ignored()) return null
        val root = rootInActiveWindow ?: return null
        return when (root.packageName?.toString()) {
            YT -> if (YT_IDS.any { id -> root.findAccessibilityNodeInfosByViewId("$YT:id/$id").any { it.isVisibleToUser } }) YT else null
            VIVALDI -> {
                val url = root.findAccessibilityNodeInfosByViewId("$VIVALDI:id/url_bar").firstOrNull()?.text?.toString()
                if (url != null && url.contains("youtube.com/shorts")) VIVALDI else null
            }
            else -> null
        }
    }

    /** Back in the YouTube app; in the browser Back can return to the same Short, so open the YouTube home page instead. */
    fun closeShorts(): Boolean = try {
        val ok = if (where == VIVALDI) replaceUrl() || performGlobalAction(GLOBAL_ACTION_BACK)
        else performGlobalAction(GLOBAL_ACTION_BACK)
        FileLog.w("shorts close in $where -> $ok")
        ok
    } catch (t: Throwable) {
        FileLog.e("shorts close failed", t)
        false
    }

    private fun replaceUrl(): Boolean {
        val root = rootInActiveWindow ?: return false
        val bar = root.findAccessibilityNodeInfosByViewId("$VIVALDI:id/url_bar").firstOrNull() ?: return false
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, BROWSER_EXIT) }
        bar.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        if (!bar.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)) return false
        return bar.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
    }

    companion object {
        const val YT = "com.google.android.youtube"
        const val VIVALDI = "com.vivaldi.browser"
        // Present only in the Shorts player (checked on YouTube 21.50); reel_time_bar is on every screen.
        val YT_IDS = listOf("reel_recycler", "reel_player_page_container")
        // Where the browser tab goes when Shorts is closed: the YouTube home page, not a blank one.
        const val BROWSER_EXIT = "https://m.youtube.com/"
        const val DEBOUNCE_MS = 500L
        const val TICK_MS = 1000L
    }
}
