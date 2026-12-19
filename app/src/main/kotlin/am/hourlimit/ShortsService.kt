package am.hourlimit

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Probe build: detects the YouTube Shorts player (app and Vivaldi), counts watch time and logs.
 * No limits are enforced here; closing actions are triggered only by the probe broadcast.
 */
class ShortsService : AccessibilityService() {

    private val handler = Handler(Looper.getMainLooper())
    private var inShorts = false
    private var where = ""
    private var since = 0L
    private var totalMs = 0L
    private var lastCheck = 0L
    private var events = 0
    private var checks = 0
    private var checkNanos = 0L

    private val tick = object : Runnable {
        override fun run() {
            evaluate("tick")
            if (inShorts) handler.postDelayed(this, TICK_MS)
        }
    }

    private val probe = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            when (i.getStringExtra("cmd")) {
                "back" -> log("probe back -> " + performGlobalAction(GLOBAL_ACTION_BACK))
                "home" -> log("probe home -> " + performGlobalAction(GLOBAL_ACTION_HOME))
                "blank" -> log("probe blank -> " + replaceUrl())
                "off" -> { log("probe off: disableSelf"); disableSelf() }
                "stat" -> log("stat inShorts=$inShorts where=$where totalMs=${total()} events=$events checks=$checks avgCheckUs=${if (checks > 0) checkNanos / checks / 1000 else 0}")
            }
        }
    }

    override fun onServiceConnected() {
        registerReceiver(probe, IntentFilter(ACTION_PROBE), RECEIVER_EXPORTED)
        log("connected")
    }

    override fun onUnbind(intent: Intent?): Boolean {
        log("unbind totalMs=${total()}")
        runCatching { unregisterReceiver(probe) }
        handler.removeCallbacks(tick)
        return super.onUnbind(intent)
    }

    override fun onInterrupt() {}

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        events++
        val now = SystemClock.uptimeMillis()
        if (now - lastCheck < DEBOUNCE_MS) return
        evaluate("event")
    }

    private fun total() = totalMs + if (inShorts) SystemClock.elapsedRealtime() - since else 0

    private fun evaluate(src: String) {
        lastCheck = SystemClock.uptimeMillis()
        val t0 = System.nanoTime()
        val found = detect()
        checkNanos += System.nanoTime() - t0
        checks++
        val now = SystemClock.elapsedRealtime()
        if (found != null && !inShorts) {
            inShorts = true; where = found; since = now
            log("ENTER $found ($src)")
            handler.removeCallbacks(tick); handler.postDelayed(tick, TICK_MS)
        } else if (found == null && inShorts) {
            totalMs += now - since
            inShorts = false
            log("LEAVE $where after ${now - since} ms, total $totalMs ms ($src)")
        }
    }

    /** Returns "youtube" or "vivaldi" when the Shorts player is on screen, null otherwise. */
    private fun detect(): String? {
        if (!(getSystemService(POWER_SERVICE) as PowerManager).isInteractive) return null
        val root = rootInActiveWindow ?: return null
        return when (root.packageName?.toString()) {
            YT -> if (YT_IDS.any { id -> root.findAccessibilityNodeInfosByViewId("$YT:id/$id").any { it.isVisibleToUser } }) "youtube" else null
            VIVALDI -> {
                val url = root.findAccessibilityNodeInfosByViewId("$VIVALDI:id/url_bar").firstOrNull()?.text?.toString() ?: return null
                if (url.contains("youtube.com/shorts")) "vivaldi" else null
            }
            else -> null
        }
    }

    private fun replaceUrl(): String {
        val root = rootInActiveWindow ?: return "no root"
        val bar = root.findAccessibilityNodeInfosByViewId("$VIVALDI:id/url_bar").firstOrNull() ?: return "no url_bar"
        val args = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, "about:blank") }
        val focus = bar.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
        val set = bar.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        val enter = bar.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
        return "focus=$focus set=$set enter=$enter"
    }

    private fun log(msg: String) {
        Log.i(TAG, msg)
        runCatching {
            File(filesDir, "shorts_probe.log").appendText(SimpleDateFormat("MM-dd HH:mm:ss", Locale.US).format(Date()) + " " + msg + "\n")
        }
    }

    companion object {
        const val TAG = "TempusShorts"
        const val ACTION_PROBE = "am.hourlimit.SHORTS_PROBE"
        const val YT = "com.google.android.youtube"
        const val VIVALDI = "com.vivaldi.browser"
        val YT_IDS = listOf("reel_recycler", "reel_player_page_container")
        const val DEBOUNCE_MS = 500L
        const val TICK_MS = 1000L

        fun component(c: Context) = ComponentName(c, ShortsService::class.java).flattenToString()

        fun isEnabled(c: Context): Boolean =
            (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
                .split(':').any { it == component(c) }

        /** Needs WRITE_SECURE_SETTINGS, granted once over adb. */
        fun setEnabled(c: Context, on: Boolean): String = runCatching {
            val cr = c.contentResolver
            val cur = (Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
                .split(':').filter { it.isNotEmpty() && it != component(c) }
            val next = if (on) cur + component(c) else cur
            Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next.joinToString(":"))
            if (on) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            "ok enabled=${isEnabled(c)}"
        }.getOrElse { "fail: $it" }
    }
}

/** Probe-only: lets adb flip the service through the app's own permission. */
class ShortsProbeReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val r = when (i.getStringExtra("cmd")) {
            "on" -> ShortsService.setEnabled(c, true)
            "off" -> ShortsService.setEnabled(c, false)
            else -> "enabled=${ShortsService.isEnabled(c)}"
        }
        Log.i(ShortsService.TAG, "receiver ${i.getStringExtra("cmd")}: $r")
    }
}
