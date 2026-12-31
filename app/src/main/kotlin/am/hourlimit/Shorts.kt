package am.hourlimit

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import java.io.File

/**
 * YouTube Shorts as a pseudo-app: the accessibility service reports when the Shorts player is on screen,
 * and the intervals are merged into usage under [PKG], so a group can limit Shorts like any other app.
 */
object Shorts {
    /** Pseudo package name; cannot clash with a real package. */
    const val PKG = "@shorts"
    const val LABEL = "YouTube Shorts"
    /** Fixed name of a group that holds only Shorts. */
    const val GROUP = "YT Shorts"
    const val PAUSE_MS = 10 * Usage.MIN
    private const val KEEP = 8 * Usage.DAY
    private const val STALE = 3_000L
    private const val FILE = "shorts.txt"
    private const val PREFS = "settings"

    private val closed = ArrayList<LongArray>()
    private var loaded = false
    private var openSince = 0L
    private var lastSeen = 0L
    private var lastHeal = 0L
    @Volatile var service: ShortsService? = null
    /** Our own picker/block screen is on top: the Shorts player underneath is not being watched. */
    @Volatile var covered = false

    private fun file(c: Context) = File(c.filesDir, FILE)

    @Synchronized private fun load(c: Context) {
        if (loaded) return
        loaded = true
        try {
            val f = file(c)
            if (f.exists()) f.forEachLine { line ->
                val p = line.split("\t")
                val a = p.getOrNull(0)?.toLongOrNull() ?: return@forEachLine
                val b = p.getOrNull(1)?.toLongOrNull() ?: return@forEachLine
                if (b > a) closed.add(longArrayOf(a, b))
            }
        } catch (t: Throwable) {
            FileLog.e("shorts load failed", t)
        }
    }

    /** Called by the service every second while the Shorts player is on screen. */
    @Synchronized fun seen(c: Context, now: Long) {
        load(c)
        if (openSince == 0L) {
            openSince = now
            FileLog.w("shorts enter")
        }
        lastSeen = now
    }

    /** Called by the service when Shorts is no longer on screen (or the service stops). */
    @Synchronized fun gone(c: Context, now: Long) {
        load(c)
        if (openSince == 0L) return
        val end = minOf(now, lastSeen + STALE)
        if (end > openSince) {
            closed.add(longArrayOf(openSince, end))
            FileLog.w("shorts leave after ${Fmt.min(end - openSince)}")
            save(c, now)
        }
        openSince = 0L
    }

    private fun save(c: Context, now: Long) {
        closed.removeAll { it[1] < now - KEEP }
        try {
            file(c).writeText(closed.joinToString("") { "${it[0]}\t${it[1]}\n" })
        } catch (t: Throwable) {
            FileLog.e("shorts save failed", t)
        }
    }

    /** Whether Shorts is on screen right now. Guards against a dead service leaving the state open. */
    @Synchronized fun active(now: Long): Boolean = openSince > 0 && now - lastSeen <= STALE

    /** Merge Shorts intervals into a usage pass. */
    @Synchronized fun addTo(c: Context, raw: Usage.Raw, from: Long, to: Long, pkgs: Set<String>?) {
        if (pkgs != null && PKG !in pkgs) return
        load(c)
        val out = ArrayList<LongArray>()
        for (x in closed) {
            val a = maxOf(x[0], from)
            val b = minOf(x[1], to)
            if (b > a) out.add(longArrayOf(a, b))
        }
        if (openSince > 0) {
            val a = maxOf(openSince, from)
            val b = minOf(to, lastSeen + STALE)
            if (b > a) out.add(longArrayOf(a, b))
        }
        if (out.isEmpty()) return
        raw.byPkg.getOrPut(PKG) { ArrayList() }.addAll(out)
        // One visit comes in pieces: the picker covers the player for a moment, then the viewing goes on.
        // A piece that starts within 30 s of the previous one is the same visit, not a new opening.
        var prevEnd = 0L
        raw.openTimes.getOrPut(PKG) { ArrayList() }.addAll(out.filter { iv ->
            val fresh = iv[0] - prevEnd > 30_000
            prevEnd = iv[1]
            fresh
        }.map { it[0] })
    }

    /** Leave the Shorts player without leaving the app. */
    fun close(): Boolean {
        // The page needs a moment to change: don't treat the old one as Shorts again.
        ignoreFor(3000)
        return service?.closeShorts() ?: false
    }

    @Volatile private var ignoreUntil = 0L

    /** Ignore the Shorts player for a while (while it is being closed). */
    fun ignoreFor(ms: Long) {
        ignoreUntil = android.os.SystemClock.elapsedRealtime() + ms
        service?.recheckIn(ms + 200)
    }

    fun ignored() = android.os.SystemClock.elapsedRealtime() < ignoreUntil

    // ---------- service switch ----------

    private fun sp(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private fun component(c: Context) = ComponentName(c, ShortsService::class.java).flattenToString()

    /** The user wants the service on (the switch). */
    fun wanted(c: Context) = sp(c).getBoolean("shorts_wanted", false)

    /** End of the timed pause; 0 = no pause. */
    fun pauseUntil(c: Context) = sp(c).getLong("shorts_pause_until", 0L)

    fun canToggle(c: Context) =
        c.checkSelfPermission(android.Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    fun isEnabled(c: Context): Boolean =
        (Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').any { it == component(c) }

    /** Needs WRITE_SECURE_SETTINGS, granted once over adb. Returns whether the service state now matches. */
    private fun write(c: Context, on: Boolean): Boolean = try {
        val cr = c.contentResolver
        val cur = (Settings.Secure.getString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: "")
            .split(':').filter { it.isNotEmpty() && it != component(c) }
        val next = if (on) cur + component(c) else cur
        Settings.Secure.putString(cr, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, next.joinToString(":"))
        if (on) Settings.Secure.putInt(cr, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
        isEnabled(c) == on
    } catch (t: Throwable) {
        FileLog.e("shorts switch failed", t)
        false
    }

    /** The switch: on = keep the service running, off = stop it until switched on again. */
    fun setWanted(c: Context, on: Boolean): Boolean {
        sp(c).edit().putBoolean("shorts_wanted", on).putLong("shorts_pause_until", 0L).apply()
        FileLog.w("shorts switch: $on")
        return write(c, on)
    }

    /** Timed pause: stop the service now, start it again automatically after [PAUSE_MS]. */
    fun pause(c: Context): Boolean {
        sp(c).edit().putBoolean("shorts_wanted", true)
            .putLong("shorts_pause_until", System.currentTimeMillis() + PAUSE_MS).apply()
        FileLog.w("shorts paused for ${PAUSE_MS / Usage.MIN} min")
        return write(c, false)
    }

    /** Cancel the timed pause and start the service now. */
    fun resume(c: Context): Boolean {
        sp(c).edit().putLong("shorts_pause_until", 0L).apply()
        return write(c, true)
    }

    /**
     * Called from the limit service tick: ends the timed pause and brings the service back
     * if the system dropped it while the switch is on.
     */
    fun tick(c: Context, now: Long) {
        if (!wanted(c) || !canToggle(c)) return
        val until = pauseUntil(c)
        if (until > 0) {
            if (now < until) return
            FileLog.w("shorts pause over")
            resume(c)
            return
        }
        if (now - lastHeal > 30_000 && !isEnabled(c)) {
            lastHeal = now
            FileLog.w("shorts service was off, enabling")
            write(c, true)
        }
    }
}
