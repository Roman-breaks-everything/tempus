package am.hourlimit

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import androidx.compose.runtime.mutableStateOf
import java.io.File

/** What the transparent GateActivity shows. */
sealed interface GateUi {
    data class Picker(val label: String, val group: String, val remaining: Long) : GateUi
    data class Blocked(val head: String, val body: String) : GateUi
}

/** Shared GateActivity state: the service changes it, the screen only draws it. */
object Gate {
    val ui = mutableStateOf<GateUi?>(null)
}

/** Watcher: once a second checks what's on screen and shows the picker or the block screen. */
class LimitService : Service() {
    companion object {
        const val TAG = "HourLimit"
        const val CH_STATUS = "status"
        private const val CH_WARN = "warn"
        private const val CH_LOCK = "lock"
        private const val NOTIF_STATUS = 1
        private const val NOTIF_WARN = 2
        private const val NOTIF_GUARD = 3
        private const val NOTIF_SETUP = 4
        private const val NOTIF_LOCK = 5
        /** How often the settings Tempus depends on are re-read. */
        private const val SETUP_CHECK = 3_000L
        private const val FREEZE_GAP = 15_000L
        private const val TICK = 1000L
        private const val SESSION_GRACE = 30_000L
        private const val EMPTY = 5_000L
        /** How often the spent session time is saved, so that it never depends on events older than this. */
        private const val CHECKPOINT = 30 * 60_000L
        private const val BLOCK_HOLD = 15_000L
        private const val EVENT_SHOW = 60_000L
        /** Session budget for "all remaining": larger than any limit, so the session ends with the limit. */
        private const val SESSION_ALL = Long.MAX_VALUE / 4
        val CHOICES = intArrayOf(1, 2, 5, 10, 15, 30)

        @Volatile var instance: LimitService? = null
        /** The group whose app is on the screen now, for StateProvider. */
        @Volatile var countingGroup: String? = null

        fun start(c: Context, why: String = "activity") {
            c.startForegroundService(Intent(c, LimitService::class.java).putExtra("why", why))
        }

        // Time spent on the picker is stored in files/excluded.txt ("start end" in ms) to survive restarts.
        // Kept since midnight (at least 2 hours) for the hourly and daily limits.
        private fun excludedFile(c: Context) = File(c.filesDir, "excluded.txt")

        fun excludedKeepFrom(now: Long) = minOf(now - 2 * Usage.HOUR, Usage.dayStarts(1)[0])

        /** Picker intervals from the file; the main screen reads them too. */
        fun readExcluded(c: Context): MutableList<LongArray> {
            val out = ArrayList<LongArray>()
            val cutoff = excludedKeepFrom(System.currentTimeMillis())
            val f = excludedFile(c)
            if (!f.exists()) return out
            try {
                f.forEachLine { line ->
                    val p = line.trim().split(" ")
                    if (p.size != 2) return@forEachLine
                    val a = p[0].toLongOrNull() ?: return@forEachLine
                    val b = p[1].toLongOrNull() ?: return@forEachLine
                    if (b >= cutoff && b > a) out.add(longArrayOf(a, b))
                }
            } catch (e: Exception) {
                FileLog.e("load excluded failed", e)
            }
            return out
        }
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var usm: UsageStatsManager
    private lateinit var wm: WindowManager
    private lateinit var nm: NotificationManager

    // Transparent screen (GateActivity): what is shown: null, "picker" or "blocked".
    private var overlayKind: String? = null
    private var gate: GateActivity? = null
    private var gateShown = false             // the screen is in the foreground
    private var gateRequestedAt = 0L
    private var gateLost = false              // the screen was up and got covered while it is still needed
    private var gateSeen = false              // the screen answered the last request to open it
    private var gateTries = 0                 // quick repeats of a request that got no answer

    // Session.
    private var sessionBudget = 0L            // ms chosen in the picker; 0 = no session
    private var sessionUsed = 0L              // ms in limited apps during this session
    private var lastLimitedSeen = 0L          // last time a limited app was seen
    private var lastTick = 0L
    private var warnedMinute = false
    private var lastStatus = ""
    private var sentHomeFor: String? = null
    private var lastBeat = 0L
    private var sessionGroup: String? = null
    private var sessionGroupPending: String? = null
    private var pickerPkg: String? = null
    private val exhaustedGroups = HashSet<String>()
    private var blockedUntil = 0L
    private var shortsClosedAt = 0L // when the Shorts player was last closed by a limit
    private var shortsCloseRepeated = false
    private var blockedShorts = false // the block screen is over the app Shorts was closed in
    private var pickerShownAt = 0L
    private val excluded = ArrayList<LongArray>()
    private var homePkg: String? = null
    private var lastRemaining = Long.MAX_VALUE
    private var lastFg = ""
    private val day = Usage.Day()
    private val weekendStates = HashMap<String, Weekend.State>()
    private var lastWidget = 0L

    // Freeze protection.
    private var lastAllowCheck = 0L
    private var lastScreenOn = false
    private var keepAlive: View? = null       // invisible 1x1 window: HyperOS doesn't freeze apps with a visible window
    private var paused = false
    private var pausedAt = 0L
    private var startLogged = false
    private var lastEnv = ""
    private var lastPower = 0L

    private val tick = object : Runnable {
        override fun run() {
            try {
                check()
            } catch (t: Throwable) {
                FileLog.e("check failed", t)
            }
            // No checks while the screen is off: nothing can be opened. Resume on SCREEN_ON.
            if (!getSystemService(PowerManager::class.java).isInteractive) {
                if (!paused) {
                    paused = true
                    pausedAt = System.currentTimeMillis()
                    Prefs.setAlive(this@LimitService, pausedAt)
                    FileLog.w("paused: screen off, ${Diag.power(this@LimitService)}")
                }
                return
            }
            handler.postDelayed(this, TICK)
        }
    }

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            // The lock screen line is put up as the screen goes dark and taken away once the phone is unlocked.
            try { syncLock() } catch (t: Throwable) { FileLog.e("lock line failed", t) }
            if (i.action == Intent.ACTION_SCREEN_ON || i.action == Intent.ACTION_USER_PRESENT) {
                if (paused) {
                    // How late Tempus woke after the screen came on, and what was used while it wasn't looking.
                    val now = System.currentTimeMillis()
                    val ons = if (pausedAt > 0) Diag.screenOns(usm, pausedAt, now) else emptyList()
                    val used = if (pausedAt > 0) Diag.groupUse(this@LimitService, usm, pausedAt, now) else 0L
                    FileLog.w("resumed: ${i.action}, lag=${ons.firstOrNull()?.let { now - it } ?: -1} ms, " +
                        "screen-ons while paused=${ons.size}, group apps used while paused=${used / 1000} s, ${Diag.power(this@LimitService)}")
                }
                paused = false
                lastTick = System.currentTimeMillis() // a pause is not a freeze gap
                handler.removeCallbacks(tick)
                handler.post(tick)
            }
        }
    }

    /** Strings in the language chosen for Tempus, not in the system one. */
    override fun getResources(): android.content.res.Resources = Loc.wrap(baseContext).resources

    override fun onCreate() {
        super.onCreate()
        exhaustedGroups.addAll(Prefs.exhausted(this))
        instance = this
        FileLog.init(this)
        usm = getSystemService(USAGE_STATS_SERVICE) as UsageStatsManager
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        nm = getSystemService(NotificationManager::class.java)
        createChannels()
        nm.cancel(NOTIF_WARN)
        startForeground(NOTIF_STATUS, statusNotif("Tempus", getString(R.string.status_starting), ""),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        lastTick = System.currentTimeMillis()
        syncKeepAlive()
        excluded.addAll(readExcluded(this))
        registerReceiver(screenReceiver, IntentFilter(Intent.ACTION_SCREEN_ON).apply {
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(Intent.ACTION_SCREEN_OFF)
        })
        FileLog.w("service created, excluded intervals: ${excluded.size}")
        Diag.exits(this)
        Diag.down(this, usm, lastTick)
        lastEnv = Diag.env(this)
        FileLog.w("env: $lastEnv")
    }

    /** The app was swiped away from recents. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        FileLog.w("task removed")
        super.onTaskRemoved(rootIntent)
    }

    override fun onTrimMemory(level: Int) {
        FileLog.w("trim memory: $level")
        super.onTrimMemory(level)
    }

    /** Notification channels; calling again updates their names after a language change. */
    private fun createChannels() {
        nm.createNotificationChannel(NotificationChannel(CH_STATUS, getString(R.string.channel_status), NotificationManager.IMPORTANCE_LOW))
        nm.createNotificationChannel(NotificationChannel(CH_WARN, getString(R.string.channel_warn), NotificationManager.IMPORTANCE_HIGH))
        // The same status line for the lock screen. Phones often hide quiet notifications there, so this channel
        // is one step louder, but without sound or vibration.
        nm.createNotificationChannel(NotificationChannel(CH_LOCK, getString(R.string.channel_lock), NotificationManager.IMPORTANCE_DEFAULT).apply {
            setSound(null, null)
            enableVibration(false)
            setShowBadge(false)
            lockscreenVisibility = Notification.VISIBILITY_PUBLIC
        })
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        createChannels()
        lastStatus = "" // redraw the notification in the new language
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // intent == null: the system brought the service back after killing the process.
        val why = if (intent == null) "restarted by the system" else intent.getStringExtra("why") ?: "?"
        if (!startLogged || why != "activity") FileLog.w("start command: $why")
        startLogged = true
        handler.removeCallbacks(tick)
        handler.post(tick)
        return START_STICKY
    }

    override fun onDestroy() {
        handler.removeCallbacks(tick)
        try { unregisterReceiver(screenReceiver) } catch (_: Throwable) {}
        hideOverlay()
        keepAlive?.let { try { wm.removeView(it) } catch (_: Throwable) {} }
        keepAlive = null
        FileLog.w("service destroyed")
        if (instance === this) { instance = null; countingGroup = null }
        StateProvider.changed(this)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun saveExcluded() {
        try {
            File(filesDir, "excluded.txt").writeText(excluded.joinToString("") { "${it[0]} ${it[1]}\n" })
        } catch (e: Exception) {
            FileLog.e("save excluded failed", e)
        }
    }

    // ---------- freeze protection ----------

    /** Keeps the keep-alive window in sync with the switch in settings. */
    private fun syncKeepAlive() {
        val want = Prefs.keepAliveWindow(this)
        if (want && keepAlive == null) addKeepAlive()
        if (!want && keepAlive != null) {
            try { wm.removeView(keepAlive) } catch (_: Throwable) {}
            keepAlive = null
            FileLog.w("keepalive window removed")
        }
    }

    private fun addKeepAlive() {
        if (keepAlive != null || !Settings.canDrawOverlays(this)) return
        val v = View(this)
        val p = WindowManager.LayoutParams(1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN, PixelFormat.TRANSLUCENT)
        p.gravity = Gravity.TOP or Gravity.START
        try {
            wm.addView(v, p)
            keepAlive = v
            FileLog.w("keepalive window added")
        } catch (t: Throwable) {
            FileLog.e("keepalive add failed", t)
        }
    }

    /** Protection check: were there any gaps while the screen was on. The allowlist state goes to the log with env. */
    private fun checkFreezeGuard(now: Long, gap: Long) {
        val screenOn = getSystemService(PowerManager::class.java).isInteractive
        if (gap > FREEZE_GAP && screenOn && lastScreenOn && keepAlive == null) {
            FileLog.w("freeze gap detected: $gap ms")
            warnGuard(getString(R.string.guard_gap_title), getString(R.string.guard_gap_body, (gap / 1000).toInt()))
        }
        lastScreenOn = screenOn
        if (now - lastAllowCheck < 60_000) return
        lastAllowCheck = now
        val env = Diag.env(this)
        if (env != lastEnv) {
            lastEnv = env
            FileLog.w("env: $env")
        }
        // Every ten minutes of screen-on time: what running has cost so far.
        if (now - lastPower > 600_000) {
            lastPower = now
            FileLog.w("power: ${Diag.power(this)}")
        }
    }

    private var setupProblems: List<Int> = emptyList()
    private var lastSetupCheck = 0L

    /**
     * Watches the settings Tempus depends on. When one is turned off (by the user or by the system),
     * says so in a notification, in the status line and on the widgets; when it is back, takes that away.
     */
    private fun checkSetup(now: Long) {
        if (now - lastSetupCheck < SETUP_CHECK) return
        lastSetupCheck = now
        val p = Setup.problems(this)
        if (p == setupProblems) return
        // Sound and a banner only when something new went off, not when the list got shorter.
        val alert = p.any { it !in setupProblems }
        setupProblems = p
        FileLog.w("setup: off=${p.joinToString(",")}")
        lastStatus = ""
        Widget.updateAsync(this)
        if (p.isEmpty()) {
            nm.cancel(NOTIF_SETUP)
            return
        }
        val text = getString(R.string.broken_text, Setup.names(this, p))
        nm.notify(NOTIF_SETUP, Notification.Builder(this, CH_WARN)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(getString(if (Setup.broken(p)) R.string.broken_title else R.string.partial_title))
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(!alert)
            .build())
    }

    private fun warnGuard(title: String, text: String) {
        FileLog.w("guard: $text")
        nm.notify(NOTIF_GUARD, Notification.Builder(this, CH_WARN)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .setContentIntent(openApp())
            .setAutoCancel(true)
            .build())
    }

    // ---------- main loop ----------

    private fun check() {
        val now = System.currentTimeMillis()
        val gap = now - lastTick
        val dt = gap.coerceIn(0, 5000)
        lastTick = now
        syncKeepAlive()
        // Any pause in the checks while the screen stays on, not only the long ones that raise a warning.
        if (gap > 3000 && lastScreenOn && getSystemService(PowerManager::class.java).isInteractive) {
            FileLog.w("tick gap: $gap ms, group apps used meanwhile=${Diag.groupUse(this, usm, lastTick, now) / 1000} s")
        }
        checkFreezeGuard(now, gap)
        checkSetup(now)

        val groups = Groups.load(this).filter { it.enabled && it.packages.isNotEmpty() }
        val all = Groups.allPackages(groups)

        // Time on the picker doesn't count: closed intervals plus the current one if the picker is open.
        val keepFrom = excludedKeepFrom(now)
        if (excluded.removeAll { it[1] < keepFrom }) saveExcluded()
        val ex = ArrayList(excluded)
        if (overlayKind == "picker" && pickerShownAt > 0) ex.add(longArrayOf(pickerShownAt, now))
        day.refresh(usm, now, all)
        val raw = Usage.scan(usm, day.scanFrom(now), now, all)
        var fg = raw.foreground
        // Split screen: a limited app next to an unlimited one is still on screen, whichever was touched last.
        if (fg == null || fg !in all) raw.beside.firstOrNull { it in all }?.let { fg = it }
        // Shorts is a pseudo-app inside YouTube or the browser: while its player is on screen, it is the foreground app.
        Shorts.tick(this, now)
        if (Shorts.PKG in all && Shorts.active(now)) fg = Shorts.PKG
        // Under the picker the app is paused and missing from events: treat the user as still in it.
        val fgReal = fg != null
        if (fg == null && overlayKind == "picker" && pickerPkg != null) fg = pickerPkg
        // The app came on top of our screen (e.g. via recents): show the screen again.
        // Open the screen again if it never came up within 2 s, or at once if it came up and another window
        // covered it (the app underneath finishing its own start, or the previous screen still closing).
        // A screen that hasn't even been created is asked for again every 0.4 s: right after a launch from the
        // home screen the system sometimes drops the first request.
        val neverCame = !gateSeen && gateTries < 6 && now - gateRequestedAt > 350
        val reopenGate = fgReal && overlayKind != null && !gateShown && (now - gateRequestedAt > 2000 || gateLost || neverCame)

        // A group's settings changed (its apps, weekend today, on or off): first save what was spent under the old
        // ones, so that changing them neither gives time back nor takes it.
        for (g in Groups.load(this)) {
            val sig = if (!g.enabled || g.packages.isEmpty()) "off"
            else (if (g.weekendOn(now)) "w|" else "d|") + g.packages.sorted().joinToString(",")
            val old = Prefs.groupSig(this, g.id)
            if (old == sig) continue
            Prefs.setGroupSig(this, g.id, sig)
            if (old == null) continue
            val b = Usage.today(Prefs.bucket(this, g.id))
            if (b.baseAt == 0L || b.lockUntil > now) continue
            val from = maxOf(b.baseAt, b.lockUntil)
            val oldPkgs = old.substringAfter('|', "").split(',').filter { it.isNotEmpty() }.toSet()
            // Only time under limits counts: not a weekend, and not while the group was off.
            val add = if (!old.startsWith("d|")) 0L
            else Usage.clipped(Usage.scan(usm, from, now, oldPkgs), oldPkgs, from, now, ex).sumOf { it[1] - it[0] }
            val before = if (b.lockUntil > b.baseAt) 0L else b.spent
            Prefs.setBucket(this, g.id, Usage.Bucket(b.lockUntil, now, before + add))
            FileLog.w("group ${g.id} settings changed, spent so far saved: ${Fmt.min(before + add)}")
        }

        var fgGroup: Group? = null
        var r: Usage.Result? = null
        var fgWeekend: Weekend.State? = null
        val results = LinkedHashMap<String, Usage.Result>()
        weekendStates.clear()
        for (g in groups) {
            val weekend = g.weekendOn(now)
            var b = Prefs.bucket(this, g.id)
            // A new day: the whole limit is back, and yesterday's lock is over.
            val fresh = Usage.today(b)
            if (fresh !== b) b = Prefs.setBucket(this, g.id, fresh)
            // A lock stored further than an hour ahead (the clock was moved back): cut it once and keep the result,
            // so that the time it shows doesn't move.
            if (Prefs.storedLock(this, g.id) > now + Usage.HOUR + 5_000) b = Prefs.setBucket(this, g.id, Usage.Bucket(now + Usage.HOUR, b.baseAt, b.spent))
            if (b.baseAt == 0L) b = Prefs.setBucket(this, g.id, Usage.Bucket(0L, now, 0L))
            // The lock has ended: the whole limit is back, count anew from the end of the lock.
            else if (b.lockUntil <= now && b.lockUntil > b.baseAt) b = Prefs.setBucket(this, g.id, Usage.Bucket(b.lockUntil, b.lockUntil, 0L))
            if (b.lockUntil <= now) {
                // Weekend: limits are off, so that time is not taken from the session limit.
                if (weekend) {
                    if (now - b.baseAt > Usage.MIN) b = Prefs.setBucket(this, g.id, Usage.Bucket(b.lockUntil, now, b.spent))
                } else if (now - b.baseAt > CHECKPOINT) {
                    // Save what is spent so far. Events are read from the last save, however long ago it was.
                    val since = Usage.scan(usm, b.baseAt, now, g.packages)
                    val spent = b.spent + Usage.clipped(since, g.packages, b.baseAt, now, ex).sumOf { it[1] - it[0] }
                    b = Prefs.setBucket(this, g.id, Usage.Bucket(b.lockUntil, now, spent))
                }
            }
            var gr = Usage.forGroup(raw, g.packages, g.limitMs, g.dailyLimitMs, ex, now, day, b)
            // The session limit ran out: lock the group for an hour from this moment, but not past midnight.
            if (!weekend && b.lockUntil <= now && gr.hourRemaining < EMPTY) {
                b = Prefs.setBucket(this, g.id, Usage.Bucket(Usage.lockEnd(now), now, 0L))
                FileLog.w("hour lock: ${g.id} until ${Fmt.time(b.lockUntil)}")
                gr = Usage.forGroup(raw, g.packages, g.limitMs, g.dailyLimitMs, ex, now, day, b)
            }
            results[g.id] = gr
            // Weekend: group limits are off, only breaks.
            if (weekend) {
                val ws = Weekend.state(this, g, raw, ex, now, day)
                weekendStates[g.id] = ws
                if (exhaustedGroups.remove(g.id)) Prefs.setExhausted(this, exhaustedGroups)
                if (fg != null && fg in g.packages) {
                    fgGroup = g
                    r = gr
                    fgWeekend = ws
                }
                continue
            }
            // "Limit restored": when an exhausted group has at least a minute again.
            if (gr.remaining < EMPTY) {
                if (exhaustedGroups.add(g.id)) Prefs.setExhausted(this, exhaustedGroups)
            } else if (gr.remaining >= Usage.MIN && exhaustedGroups.remove(g.id)) {
                Prefs.setExhausted(this, exhaustedGroups)
                warn(getString(R.string.warn_again_title), getString(R.string.warn_again_body, g.name, Fmt.min(gr.remaining)))
            }
            if (fg != null && fg in g.packages) {
                fgGroup = g
                r = gr
            }
        }

        // A session belongs to a group: reset after leaving it for longer than SESSION_GRACE or entering another group.
        if (fgGroup != null) {
            if (sessionBudget > 0 && fgGroup.id != sessionGroup) {
                FileLog.w("session reset: switched to group ${fgGroup.id}")
                endSession()
            }
            lastLimitedSeen = now
            if (sessionBudget > 0 && overlayKind != "picker") sessionUsed += dt
        } else if (sessionBudget > 0 && now - lastLimitedSeen > SESSION_GRACE) {
            FileLog.w("session reset after leaving")
            endSession()
        }

        updateStatus(groups, results, fgGroup)
        if (now - lastWidget > 60_000) {
            lastWidget = now
            Widget.updateAsync(this)
        }
        if (eventUntil in 1..now) { eventUntil = 0; postStatus() }
        if (r != null) lastRemaining = r.remaining
        if (now - lastBeat > 15_000 || fg.toString() != lastFg) {
            lastBeat = now
            lastFg = fg.toString()
            Prefs.setAlive(this, now)
            FileLog.w("tick fg=$fg group=${fgGroup?.id ?: "-"}" +
                (if (r == null) "" else " used=${Fmt.min(r.used)} rem=${Fmt.min(r.remaining)}") +
                " session=${if (sessionBudget == SESSION_ALL) "all" else Fmt.min(sessionBudget)}/${Fmt.min(sessionUsed)} overlay=$overlayKind")
        }

        if (fgGroup == null || r == null || fg == null) {
            sentHomeFor = null
            // The block screen stays on the home screen until "Close" is tapped (at most BLOCK_HOLD),
            // but goes away at once if another app is opened.
            val holdBlocked = overlayKind == "blocked" && now < blockedUntil && (fg == null || fg == homePackage() ||
                (blockedShorts && (fg == ShortsService.YT || fg == ShortsService.VIVALDI)))
            if (!holdBlocked) hideOverlay()
            // The system drops a request made while the launcher's app-opening animation plays. The user is
            // already back on the home screen, so nobody would ask again: do it here.
            else if (neverCame) {
                FileLog.w("gate not visible ${now - gateRequestedAt} ms after opening, opening again (from home)")
                openGate()
            }
            return
        }

        if (fgWeekend != null) {
            weekendCheck(fg, fgGroup, fgWeekend, now, reopenGate)
            return
        }

        val label = label(fg)
        if (r.remaining < EMPTY) {
            endSession()
            val again = Fmt.time(r.availableAt)
            val title = getString(if (r.dayExhausted) R.string.limit_day_title else R.string.limit_title)
            val body = if (r.dayExhausted) getString(R.string.limit_day_body, fgGroup.name)
            else getString(R.string.limit_body, fgGroup.name, again)
            if (fg != sentHomeFor) {
                // One notification per lock: opening the closed app again shows the block screen, without the sound.
                if (Prefs.warned(this, fgGroup.id) != r.availableAt) {
                    Prefs.setWarned(this, fgGroup.id, r.availableAt)
                    warn(title, if (r.dayExhausted) getString(R.string.warn_limit_day_body, fgGroup.name)
                    else getString(R.string.warn_limit_body, fgGroup.name, again))
                }
                Stats.add(this, fg, Stats.BLOCK)
            }
            // Go home first, then show the block screen, so it ends up on top.
            sendHomeOnce(fg)
            showBlocked(title, body, reopenGate, fg == Shorts.PKG)
            return
        }
        if (sessionBudget == 0L) {
            // Shorts was closed a moment ago and its player is still there: "Back" only closed something on top
            // of it (the comments). Close once more instead of asking how long to open it for.
            if (fg == Shorts.PKG && !shortsCloseRepeated && now - shortsClosedAt < 20_000) {
                shortsCloseRepeated = true
                FileLog.w("shorts still open after closing, closing again")
                Shorts.close()
                return
            }
            pickerPkg = fg
            showPicker(label, fgGroup.name, r.remaining, reopenGate)
            if (overlayKind == "picker") sessionGroupPending = fgGroup.id
            return
        }
        val sessionLeft = sessionBudget - sessionUsed
        if (sessionLeft <= 0) {
            FileLog.w("session over in $fg")
            val over = sessionOverText(label, sessionBudget)
            endSession()
            warn(getString(R.string.session_title), over)
            if (fg != sentHomeFor) Stats.add(this, fg, Stats.BLOCK)
            sendHomeOnce(fg)
            showBlocked(getString(R.string.session_title), over, reopenGate, fg == Shorts.PKG)
            return
        }
        hideOverlay()
        val left = minOf(sessionLeft, r.remaining)
        if (!warnedMinute && left <= Usage.MIN) {
            warnedMinute = true
            warn(getString(R.string.warn_minute_title), getString(R.string.warn_minute_body, label))
        }
    }

    /** Weekend: every 30 minutes in the group, a 5-minute break with the block screen. */
    private fun weekendCheck(fg: String, g: Group, state: Weekend.State, now: Long, reopenGate: Boolean) {
        var ws = state
        if (!ws.onBreak && ws.played >= Weekend.PLAY) {
            ws = Weekend.State(Weekend.startBreak(this, g.id, now), 0L, now)
            weekendStates[g.id] = ws
            FileLog.w("weekend break started: ${g.id} until ${Fmt.time(ws.breakEnd)}")
        }
        if (sessionBudget > 0) endSession()
        if (!ws.onBreak) {
            sentHomeFor = null
            hideOverlay()
            return
        }
        val again = Fmt.time(ws.breakEnd)
        val title = getString(R.string.break_title)
        if (fg != sentHomeFor) {
            // One notification per break, as with a lock.
            if (Prefs.warned(this, g.id) != ws.breakEnd) {
                Prefs.setWarned(this, g.id, ws.breakEnd)
                warn(title, getString(R.string.warn_limit_body, g.name, again))
            }
            Stats.add(this, fg, Stats.BLOCK)
        }
        sendHomeOnce(fg)
        showBlocked(title, getString(R.string.limit_body, g.name, again), reopenGate, fg == Shorts.PKG)
    }

    private fun homePackage(): String {
        homePkg?.let { return it }
        val h = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        val p = packageManager.resolveActivity(h, 0)?.activityInfo?.packageName ?: ""
        homePkg = p
        return p
    }

    private fun endSession() {
        sessionGroup = null
        sessionBudget = 0
        sessionUsed = 0
        warnedMinute = false
    }

    private fun startSessionMs(budget: Long) {
        sessionBudget = budget
        sessionGroup = sessionGroupPending
        sessionUsed = 0
        // "1 minute left" makes no sense for short sessions: mark it as already sent.
        warnedMinute = minOf(sessionBudget, lastRemaining) <= 90_000
        lastLimitedSeen = System.currentTimeMillis()
        FileLog.w("session started: ${if (budget == SESSION_ALL) "all" else Fmt.min(budget)}")
        hideOverlay()
    }

    private fun sendHomeOnce(pkg: String) {
        if (pkg == sentHomeFor) return
        sentHomeFor = pkg
        // Shorts: leave only the Shorts player, the app stays open.
        if (pkg == Shorts.PKG && Shorts.close()) {
            shortsClosedAt = System.currentTimeMillis()
            shortsCloseRepeated = false
            return
        }
        goHome()
    }

    private fun goHome() {
        try {
            startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (t: Throwable) {
            FileLog.e("goHome failed", t)
        }
    }

    // ---------- transparent screen: picker and block ----------

    private fun showPicker(label: String, groupName: String, remaining: Long, reopen: Boolean) {
        if (overlayKind == "picker") {
            // The remaining time changes while the picker is open (old time leaves the hour), so the number updates too.
            val cur = Gate.ui.value
            if (cur is GateUi.Picker && cur.remaining / 1000 != remaining / 1000) Gate.ui.value = cur.copy(remaining = remaining)
            if (reopen) {
                FileLog.w("gate not visible ${System.currentTimeMillis() - gateRequestedAt} ms after opening, opening again")
                openGate()
            }
            return
        }
        hideOverlay()
        Gate.ui.value = GateUi.Picker(label, groupName, remaining)
        overlayKind = "picker"
        countingGroup = null
        pickerShownAt = System.currentTimeMillis()
        openGate(fresh = true)
    }

    /** [shorts]: the screen is for Shorts, so the app under it is YouTube or the browser, not the home screen. */
    private fun showBlocked(head: String, body: String, reopen: Boolean, shorts: Boolean) {
        if (overlayKind == "blocked") {
            Gate.ui.value = GateUi.Blocked(head, body)
            if (reopen) {
                FileLog.w("gate not visible ${System.currentTimeMillis() - gateRequestedAt} ms after opening, opening again")
                openGate()
            }
            return
        }
        hideOverlay()
        blockedUntil = System.currentTimeMillis() + BLOCK_HOLD
        blockedShorts = shorts
        Gate.ui.value = GateUi.Blocked(head, body)
        overlayKind = "blocked"
        countingGroup = null
        openGate(fresh = true)
    }

    /** [fresh]: a new screen, not a repeat of a request that got no answer: the count of repeats starts over. */
    private fun openGate(fresh: Boolean = false) {
        gateRequestedAt = System.currentTimeMillis()
        gateLost = false
        gateTries = if (fresh || gateSeen) 0 else gateTries + 1
        gateSeen = false
        // Look again soon: if the screen doesn't come up, the request is repeated without waiting for the next check.
        handler.removeCallbacks(tick)
        handler.postDelayed(tick, 400)
        try {
            startActivity(Intent(this, GateActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION))
            FileLog.w("gate opened: $overlayKind")
        } catch (t: Throwable) {
            FileLog.e("gate open failed", t)
        }
    }

    /** Picker choice: minutes, or null for "all remaining": a session without its own timer, until the group limit runs out. */
    fun pick(minutes: Int?) {
        startSessionMs(if (minutes == null) SESSION_ALL else minutes * Usage.MIN)
    }

    fun decline() {
        val pkg = pickerPkg
        pkg?.let { Stats.add(this, it, Stats.DECLINE) }
        hideOverlay()
        if (pkg == Shorts.PKG) {
            // Leave only the Shorts player. Our screen has to go away first: the app underneath must be the
            // active window again. Until then ignore the player, or it would bring the picker right back.
            Shorts.ignoreFor(3000)
            handler.postDelayed({ if (!Shorts.close()) goHome() }, 400)
        } else goHome()
    }

    fun dismissBlocked() {
        blockedUntil = 0
        hideOverlay()
    }

    /** Back on the screen: on the picker acts as "Don't open", on the block screen as "Close". */
    fun gateBack() {
        when (overlayKind) {
            "picker" -> decline()
            "blocked" -> dismissBlocked()
            else -> gate?.finish()
        }
    }

    fun gateCreated(a: GateActivity) {
        FileLog.w("gate ui: created +${System.currentTimeMillis() - gateRequestedAt} ms")
        gate = a
        gateSeen = true
    }

    /** Lifecycle of the gate window, timed from the last request to open it. */
    fun gateEvent(what: String) {
        gateSeen = true
        FileLog.w("gate ui: $what +${System.currentTimeMillis() - gateRequestedAt} ms")
    }

    fun gateVisible(a: GateActivity, shown: Boolean) {
        Shorts.covered = shown
        FileLog.w("gate ui: ${if (shown) "resumed" else "paused"} +${System.currentTimeMillis() - gateRequestedAt} ms" +
            (if (a.isFinishing) " (finishing)" else "") + (if (gate !== a && gate != null) " (not the current one)" else ""))
        if (a.isFinishing) return
        if (gate === a || gate == null) {
            gate = a
            gateShown = shown
            // Covered while still needed: don't wait for the next check, look right away who is on top.
            if (!shown && overlayKind != null) {
                gateLost = true
                handler.removeCallbacks(tick)
                handler.postDelayed(tick, 250)
            }
        }
    }

    fun gateDestroyed(a: GateActivity) {
        FileLog.w("gate ui: destroyed +${System.currentTimeMillis() - gateRequestedAt} ms" + (if (gate === a) " (the current one)" else ""))
        if (gate === a) {
            gate = null
            gateShown = false
        }
        Shorts.covered = false
        Shorts.service?.recheckIn(300)
    }

    private fun hideOverlay() {
        val kind = overlayKind ?: return
        if (kind == "picker" && pickerShownAt > 0) {
            excluded.add(longArrayOf(pickerShownAt, System.currentTimeMillis()))
            saveExcluded()
            pickerShownAt = 0
        }
        FileLog.w("gate hidden: $kind")
        overlayKind = null
        Gate.ui.value = null
        gate?.let {
            gate = null
            gateShown = false
            it.finish()
        }
    }

    // ---------- notifications ----------

    /** One group's line for the notification. */
    private fun groupLine(g: Group, r: Usage.Result): String {
        weekendStates[g.id]?.let { ws ->
            return if (ws.onBreak) getString(R.string.status_break, g.name, Fmt.time(ws.breakEnd))
            else getString(R.string.status_weekend, g.name, Fmt.clock(ws.left))
        }
        var line = if (r.remaining < EMPTY) {
            when {
                r.dayExhausted -> getString(R.string.status_closed_day, g.name)
                r.availableAt > 0 -> getString(R.string.status_closed, g.name, Fmt.time(r.availableAt))
                else -> getString(R.string.status_closed_plain, g.name)
            }
        } else getString(R.string.status_left, g.name, Fmt.clock(r.hourRemaining), Fmt.clock(g.limitMs))
        if (r.remaining >= EMPTY && g.dailyMinutes > 0) line += getString(R.string.status_day, Fmt.clock(r.dayRemaining))
        // Show the session only if it ends before the limit: "all remaining" would give a duplicate timer.
        val sessionLeft = maxOf(0L, sessionBudget - sessionUsed)
        if (sessionBudget > 0 && g.id == sessionGroup && sessionLeft < r.remaining - 1000) {
            line += getString(R.string.status_session, Fmt.clock(sessionLeft))
        }
        return line
    }

    /** Short form for the one-line list of all groups: "Social 04:12", "Social at 14:32". */
    private fun shortLine(g: Group, r: Usage.Result): String {
        val v = weekendStates[g.id]?.let { ws ->
            if (ws.onBreak) getString(R.string.widget_at, Fmt.time(ws.breakEnd)) else Fmt.clock(ws.left)
        } ?: when {
            r.remaining >= EMPTY -> Fmt.clock(r.remaining)
            r.dayExhausted -> getString(R.string.widget_tomorrow)
            r.availableAt > 0 -> getString(R.string.widget_at, Fmt.time(r.availableAt))
            else -> "0:00"
        }
        return g.name + " " + v
    }

    private var lastState = ""

    private fun updateStatus(groups: List<Group>, results: Map<String, Usage.Result>, fgGroup: Group?) {
        // Readers of StateProvider count the seconds themselves; they are told only when a group changes what it does.
        // Under the window that asks for how long, or says the time is up, the app is paused and nothing is spent.
        countingGroup = if (overlayKind == null) fgGroup?.id else null
        val state = if (Setup.broken(setupProblems)) "broken" else groups.joinToString("|") { g ->
            val r = results[g.id]
            "${g.id},${StateProvider.stateOf(r, weekendStates[g.id])},${r != null && r.hourRemaining >= g.limitMs}"
        } + "|" + countingGroup
        if (state != lastState) {
            lastState = state
            FileLog.w("state for readers: $state")
            StateProvider.changed(this)
        }
        val main: String
        val all = StringBuilder()
        statusShort = ""
        statusHead = ""
        statusBar = -1
        // Nothing is counted or closed: say that instead of showing time that isn't real.
        if (Setup.broken(setupProblems)) {
            statusMain = getString(R.string.broken_status, Setup.names(this, setupProblems))
            statusAll = statusMain
            postStatus()
            return
        }
        if (groups.isEmpty()) {
            main = getString(R.string.status_none)
            all.append(main)
        } else {
            statusShort = groups.joinToString(" · ") { shortLine(it, results.getValue(it.id)) }
            // Collapsed notification: the group of the open app (or with an active session), otherwise the first one.
            val head = fgGroup ?: groups.firstOrNull { it.id == sessionGroup } ?: groups[0]
            main = groupLine(head, results.getValue(head.id))
            // Bar: the share of the head group's hourly limit that is left (weekend mode: time until the break).
            val hr = results.getValue(head.id)
            statusHead = shortLine(head, hr)
            statusBar = weekendStates[head.id]?.let { ws -> if (ws.onBreak) 0 else (ws.left * 100 / Weekend.PLAY).toInt() }
                ?: if (hr.remaining < EMPTY) 0 else (hr.remaining * 100 / maxOf(1L, head.limitMs)).toInt().coerceIn(0, 100)
            all.append(main)
            for (g in groups) if (g.id != head.id) all.append('\n').append(groupLine(g, results.getValue(g.id)))
        }
        // Shorts is in a group but its service is off: the limit silently doesn't work, so say it.
        var head = main
        if (groups.any { Shorts.PKG in it.packages } && !Shorts.isEnabled(this)) {
            val until = Shorts.pauseUntil(this)
            val note = if (until > 0) getString(R.string.shorts_status_paused, Fmt.time(until)) else getString(R.string.shorts_status_off)
            head = "$note · $main"
            all.insert(0, note + "\n")
        }
        statusMain = head
        statusAll = all.toString()
        postStatus()
    }

    // The notification of the service: normally a quiet status line; for a minute after an event ("1 minute left",
    // "Limit reached"...) the same notification moves to the loud channel, pops up and shows the event.
    // Its category can be switched off in the system settings to keep the shade clear; then an event gets a notification
    // of its own. The line for the lock screen is a third one, there only while the phone is locked.
    private var statusMain = ""
    private var statusAll = ""
    private var statusShort = ""   // all groups in one line
    private var statusHead = ""    // the head group in short form: the title when a bar is shown
    private var statusBar = -1     // percent of the head group's limit left; -1 = no bar
    private var eventTitle = ""
    private var eventText = ""
    private var eventUntil = 0L
    private var eventAlerted = false

    private fun postStatus() {
        val now = System.currentTimeMillis()
        val event = now < eventUntil
        syncLock()
        // The status category is off: the service's notification is hidden, so the event can't borrow it.
        val apart = nm.getNotificationChannel(CH_STATUS)?.importance == NotificationManager.IMPORTANCE_NONE
        val key = (if (event) "E|$eventTitle|$eventText|$statusAll|$eventAlerted" else "S|$statusMain|$statusAll|${Prefs.lockMode(this)}") + "|$apart"
        if (key == lastStatus) return
        lastStatus = key
        if (event) {
            val alert = !eventAlerted
            eventAlerted = true
            val n = Notification.Builder(this, CH_WARN)
                .setSmallIcon(R.drawable.ic_stat)
                .setContentTitle(eventTitle)
                .setContentText(eventText.replace('\n', ' '))
                .setStyle(Notification.BigTextStyle().bigText(eventText + if (statusAll.isEmpty()) "" else "\n\n" + statusAll))
                .setContentIntent(openApp())
                .setOngoing(!apart)
                .setOnlyAlertOnce(!alert)
            if (apart) {
                nm.notify(NOTIF_WARN, n.setTimeoutAfter(maxOf(1_000L, eventUntil - now)).build())
                nm.notify(NOTIF_STATUS, statusNotif("Tempus", statusMain, statusAll))
            } else {
                nm.cancel(NOTIF_WARN)
                nm.notify(NOTIF_STATUS, n.build())
            }
        } else {
            nm.cancel(NOTIF_WARN)
            nm.notify(NOTIF_STATUS, statusNotif("Tempus", statusMain, statusAll))
        }
    }

    private var lockShown = ""

    /** The line on the lock screen: a notification of its own, shown from the moment the screen goes dark until the phone is unlocked. */
    private fun syncLock() {
        val mode = Prefs.lockMode(this)
        val locked = !getSystemService(PowerManager::class.java).isInteractive ||
            getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if (mode == 0 || !locked || statusMain.isEmpty()) {
            if (lockShown.isNotEmpty()) {
                lockShown = ""
                nm.cancel(NOTIF_LOCK)
                FileLog.w("lock line off")
            }
            return
        }
        val key = "$mode|$statusMain|$statusShort|$statusHead|$statusBar|$statusAll"
        if (key == lockShown) return
        if (lockShown.isEmpty()) FileLog.w("lock line on")
        lockShown = key
        val b = Notification.Builder(this, CH_LOCK)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle("Tempus")
            .setContentText(if (mode == 2 && statusShort.isNotEmpty()) statusShort else statusMain)
            .setStyle(Notification.BigTextStyle().bigText(statusAll.ifEmpty { statusMain }))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
        // A collapsed notification with a bar shows only its title, so the time goes there.
        if (mode == 3 && statusBar >= 0) b.setProgress(100, statusBar, false).setContentTitle(statusHead)
        nm.notify(NOTIF_LOCK, b.build())
    }

    private fun statusNotif(title: String, text: String, big: String): Notification {
        val b = Notification.Builder(this, CH_STATUS)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(big.ifEmpty { text }))
            .setContentIntent(openApp())
            .setOngoing(true)
            .setOnlyAlertOnce(true)
        // The lock screen has a line of its own; this one would be a second copy there.
        if (Prefs.lockMode(this) != 0) b.setVisibility(Notification.VISIBILITY_SECRET)
        return b.build()
    }

    /** Event: show it in the shared notification for a minute, with sound and a heads-up banner. */
    private fun warn(title: String, text: String) {
        FileLog.w("warn: $title / $text")
        // Two groups can report the same thing at once (both reopen at midnight): keep both lines, not the last one.
        val same = System.currentTimeMillis() < eventUntil && title == eventTitle
        eventText = if (same && text !in eventText.split('\n')) eventText + "\n" + text else if (same) eventText else text
        eventTitle = title
        eventUntil = System.currentTimeMillis() + EVENT_SHOW
        eventAlerted = false
        postStatus()
    }

    private fun openApp(): PendingIntent =
        PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    // ---------- utilities ----------

    private fun label(pkg: String): String = if (pkg == Shorts.PKG) Shorts.LABEL else try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg, 0)).toString()
    } catch (_: Throwable) {
        pkg
    }

    /** "Your 5 minutes in Instagram are up"; for uneven time ("all remaining") with the exact time. */
    private fun sessionOverText(label: String, budget: Long): String {
        if (budget % Usage.MIN == 0L) {
            val m = (budget / Usage.MIN).toInt()
            return resources.getQuantityString(R.plurals.session_body, m, m, label)
        }
        return getString(R.string.session_body_time, label, Fmt.min(budget))
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        try {
            FileLog.init(c)
            FileLog.w("boot/replace: ${i.action}, uptime=${android.os.SystemClock.elapsedRealtime() / 1000} s")
            LimitService.start(c, "receiver ${i.action?.substringAfterLast('.')}")
        } catch (t: Throwable) {
            android.util.Log.w(LimitService.TAG, "start on boot failed", t)
        }
    }
}
