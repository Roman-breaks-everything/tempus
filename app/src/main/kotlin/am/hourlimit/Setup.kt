package am.hourlimit

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

/** System settings Tempus needs: what each one is for, whether it is on, and how to open it. */
object Setup {
    const val USAGE = 0
    const val OVERLAY = 1
    const val NOTIF = 2
    const val BATTERY = 3
    const val AUTOSTART = 4
    const val SHORTS = 5

    const val ON = 0
    const val OFF = 1
    /** The system doesn't tell us (Xiaomi autostart): the user has to check. */
    const val UNKNOWN = 2
    const val OPTIONAL = 3

    /** "Done" on the first-run screen needs these. */
    val ESSENTIAL = listOf(USAGE, OVERLAY, NOTIF)

    val NAME = intArrayOf(R.string.setup_usage, R.string.setup_overlay, R.string.setup_notif, R.string.setup_battery,
        R.string.setup_autostart, R.string.setup_shorts)
    val WHY = intArrayOf(R.string.setup_usage_why, R.string.setup_overlay_why, R.string.setup_notif_why,
        R.string.setup_battery_why, R.string.setup_autostart_why, R.string.setup_shorts_why)
    /** What to tap on the system screen; 0 = nothing to explain. */
    val HOW = intArrayOf(R.string.setup_usage_how, R.string.setup_overlay_how, 0, R.string.setup_battery_how,
        R.string.setup_autostart_how, 0)
    val BUTTON = intArrayOf(R.string.setup_open, R.string.setup_open, R.string.setup_allow, R.string.setup_open,
        R.string.setup_open, R.string.setup_more)

    private fun autostartIntent(c: Context): Intent? {
        val i = Intent().setComponent(ComponentName("com.miui.securitycenter",
            "com.miui.permcenter.autostart.AutoStartManagementActivity"))
        return if (c.packageManager.resolveActivity(i, 0) != null) i else null
    }

    /** Autostart is listed only where its screen exists (Xiaomi). */
    fun items(c: Context): List<Int> =
        ESSENTIAL + BATTERY + (if (autostartIntent(c) != null) listOf(AUTOSTART) else emptyList()) + SHORTS

    fun state(c: Context, item: Int): Int = when (item) {
        USAGE -> if (hasUsageAccess(c)) ON else OFF
        OVERLAY -> if (Settings.canDrawOverlays(c)) ON else OFF
        NOTIF -> if (c.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) ON else OFF
        // Not required: measured on HyperOS 4, Tempus runs the same without it. Offered as a fix if it ever stops.
        BATTERY -> if (c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) ON else OPTIONAL
        AUTOSTART -> UNKNOWN
        else -> if (Shorts.isEnabled(c) || Shorts.pauseUntil(c) > System.currentTimeMillis()) ON else OPTIONAL
    }

    /** Usage access and the overlay: without them Tempus does nothing. */
    fun coreOn(c: Context) = state(c, USAGE) == ON && state(c, OVERLAY) == ON

    /**
     * Settings that are off and get in the way: the essentials, plus the Shorts service when the user wants it
     * (the switch is on, no pause) but the system has turned it off.
     */
    fun problems(c: Context): List<Int> {
        val p = ESSENTIAL.filter { state(c, it) != ON }
        // With the permission to switch its own service Tempus turns it back on within seconds: not a problem then.
        val shortsLost = Shorts.wanted(c) && !Shorts.canToggle(c) && !Shorts.isEnabled(c) &&
            Shorts.pauseUntil(c) <= System.currentTimeMillis() &&
            Groups.load(c).any { it.enabled && Shorts.PKG in it.packages }
        return if (shortsLost) p + SHORTS else p
    }

    /** Without usage access or the overlay nothing is counted or closed. */
    fun broken(p: List<Int>) = USAGE in p || OVERLAY in p

    fun names(c: Context, p: List<Int>) = p.joinToString(", ") { c.getString(NAME[it]) }

    /** Set when a system screen is opened from the list, so that coming back is not taken for a new launch. */
    @Volatile var away = false

    private fun start(c: Context, vararg tries: Intent) {
        away = true
        for (i in tries) {
            try {
                c.startActivity(if (c is Activity) i else i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                return
            } catch (t: Throwable) {
                FileLog.e("setup: can't open ${i.action ?: i.component}", t)
            }
        }
    }

    /** Opens the system screen for the item, as close to the switch as the system allows. */
    fun open(c: Context, item: Int) {
        val pkg = Uri.parse("package:" + c.packageName)
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, pkg)
        when (item) {
            USAGE -> start(c, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS), details)
            OVERLAY -> start(c, Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkg), details)
            NOTIF -> {
                val asked = Prefs.notifAsked(c)
                if (Build.VERSION.SDK_INT >= 33 && c is Activity && !asked &&
                    c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                    // The system dialog is shown once; after a refusal only the settings screen works.
                    Prefs.setNotifAsked(c)
                    c.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
                } else start(c, Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName), details)
            }
            BATTERY -> start(c, Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkg),
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS), details)
            AUTOSTART -> start(c, autostartIntent(c) ?: details, details)
            else -> if (!Shorts.canToggle(c) || !Shorts.setWanted(c, true)) start(c, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        }
    }
}

private class Tone(val fg: Color, val bg: Color)

@Composable
private fun tone(kind: Int): Tone {
    val dark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val fg = when (kind) {
        0 -> if (dark) Color(0xFFA3BE8C) else Color(0xFF5E8C4A)   // on
        1 -> if (dark) Color(0xFFEBCB8B) else Color(0xFFB7791F)   // needs attention
        2 -> if (dark) Color(0xFFBF616A) else Color(0xFFB04A54)   // not working
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    return Tone(fg, fg.copy(alpha = if (kind > 2) 0.12f else 0.18f))
}

@Composable
private fun Chip(text: String, t: Tone) {
    Text(text, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, color = t.fg,
        modifier = Modifier.clip(RoundedCornerShape(9.dp)).background(t.bg).padding(horizontal = 8.dp, vertical = 3.dp))
}

@Composable
private fun Dot(text: String, t: Tone) {
    Box(Modifier.size(26.dp).clip(CircleShape).background(t.bg), contentAlignment = Alignment.Center) {
        Text(text, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold, color = t.fg)
    }
}

/**
 * The list of settings. sequential = first run: one item is open at a time, the ones below wait.
 * Otherwise (app settings) every item that is off can be opened.
 */
@Composable
fun SetupList(refresh: Int, sequential: Boolean, stateOf: (Int) -> Int = { -1 }, onOpen: (Int) -> Unit = {}) {
    val ctx = LocalContext.current
    val items = remember { Setup.items(ctx) }
    // stateOf may override the real state (the debug walk-through); -1 = use the real one.
    val states = remember(refresh) { items.associateWith { i -> stateOf(i).takeIf { it >= 0 } ?: Setup.state(ctx, i) } }
    // Items that go in order; optional ones (battery, Shorts) can be opened at any time.
    val ordered = items.filter { it in Setup.ESSENTIAL || it == Setup.AUTOSTART }
    val active = ordered.firstOrNull { states[it] != Setup.ON }
    var shortsInfo by remember { mutableStateOf(false) }

    Column {
        items.forEachIndexed { index, item ->
            val st = states.getValue(item)
            val waiting = sequential && item in ordered && active != null && ordered.indexOf(item) > ordered.indexOf(active)
            val open = st != Setup.ON && !waiting && (!sequential || item == active || item !in ordered)
            // An item that is on can be tapped to look at its system screen (or to turn it off there).
            val check = Modifier.clip(RoundedCornerShape(16.dp)).clickable {
                if (item == Setup.SHORTS) ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                else Setup.open(ctx, item)
            }
            Card(
                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).alpha(if (waiting) 0.45f else 1f)
                    .then(if (st == Setup.ON) check else Modifier),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        when {
                            st == Setup.ON -> Dot("✓", tone(0))
                            st == Setup.UNKNOWN -> Dot("?", tone(3))
                            st == Setup.OPTIONAL -> Dot("–", tone(3))
                            waiting -> Dot((index + 1).toString(), tone(3))
                            else -> Dot((index + 1).toString(), tone(1))
                        }
                        Spacer(Modifier.width(10.dp))
                        Text(stringResource(Setup.NAME[item]), style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f))
                        when {
                            st == Setup.ON -> {
                                Chip(stringResource(R.string.setup_on), tone(0))
                                Text("›", style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 6.dp))
                            }
                            st == Setup.UNKNOWN -> Chip(stringResource(R.string.setup_check), tone(3))
                            st == Setup.OPTIONAL -> Chip(stringResource(R.string.setup_optional), tone(3))
                            !sequential -> Chip(stringResource(R.string.setup_off), tone(1))
                        }
                    }
                    if (st != Setup.ON) Text(stringResource(Setup.WHY[item]), style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(start = 36.dp, top = 2.dp))
                    if (open) {
                        if (Setup.HOW[item] != 0) Text(stringResource(R.string.setup_tap, stringResource(Setup.HOW[item])),
                            style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(start = 36.dp, top = 2.dp))
                        Button(onClick = { onOpen(item); if (item == Setup.SHORTS) shortsInfo = true else Setup.open(ctx, item) },
                            modifier = Modifier.padding(start = 36.dp, top = 6.dp)) { Text(stringResource(Setup.BUTTON[item])) }
                    }
                }
            }
        }
    }

    // The accessibility service gets its own consent: what it is for and what it looks at.
    if (shortsInfo) AlertDialog(
        onDismissRequest = { shortsInfo = false },
        title = { Text(stringResource(R.string.setup_shorts)) },
        text = { Text(stringResource(R.string.setup_shorts_body)) },
        confirmButton = {
            TextButton(onClick = { shortsInfo = false; Setup.open(ctx, Setup.SHORTS) }) { Text(stringResource(R.string.setup_shorts_agree)) }
        },
        dismissButton = { TextButton(onClick = { shortsInfo = false }) { Text(stringResource(R.string.setup_shorts_no)) } },
    )
}

/** First-run screen: the list, in order, with "Done" once the essentials are on. */
@Composable
fun SetupScreen(resumes: Int, demo: Boolean, onClose: () -> Unit) {
    val ctx = LocalContext.current
    // Some settings change without leaving the screen (the notification dialog): re-read every second.
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(1000); tick++ } }
    // Debug walk-through: every essential item looks off until its button is tapped, then its real state shows.
    val visited = remember { mutableStateOf(setOf<Int>()) }
    val stateOf: (Int) -> Int = { i -> if (demo && i in Setup.ESSENTIAL && i !in visited.value) Setup.OFF else -1 }
    val left = remember(resumes, tick, visited.value) {
        Setup.ESSENTIAL.count { (stateOf(it).takeIf { s -> s >= 0 } ?: Setup.state(ctx, it)) != Setup.ON }
    }
    BackHandler(onBack = onClose)
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.setup_title), style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(start = 4.dp, top = 24.dp))
            Text(when (left) {
                0 -> stringResource(R.string.setup_sub_done)
                Setup.ESSENTIAL.size -> stringResource(R.string.setup_sub_start)
                else -> stringResource(R.string.setup_sub_left, left)
            }, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp, bottom = 8.dp))
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
                SetupList(resumes * 1000 + tick + visited.value.size * 1_000_000, true, stateOf) { visited.value = visited.value + it }
            }
            Button(onClick = onClose, enabled = left == 0, modifier = Modifier.fillMaxWidth().padding(top = 8.dp)) {
                Text(stringResource(R.string.setup_done))
            }
            if (left > 0) TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.setup_later)) }
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** Main screen: shown only while something that Tempus needs is off; re-read every two seconds. */
@Composable
fun StatusLine(resumes: Int, onSetup: () -> Unit) {
    val ctx = LocalContext.current
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
    val p = remember(resumes, tick) { Setup.problems(ctx) }
    val serviceDown = remember(resumes, tick) { LimitService.instance == null }
    val broken = Setup.broken(p)
    if (p.isEmpty() && !serviceDown) return
    val t = tone(if (broken || serviceDown) 2 else 1)
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) {
        Row(Modifier.padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(12.dp).clip(CircleShape).background(t.fg))
            Spacer(Modifier.width(10.dp))
            Text(when {
                broken -> stringResource(R.string.status_broken, Setup.names(ctx, p))
                serviceDown -> stringResource(R.string.status_no_service)
                else -> stringResource(R.string.status_partial, Setup.names(ctx, p))
            }, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f).padding(vertical = 8.dp))
            if (p.isNotEmpty()) TextButton(onClick = onSetup) { Text(stringResource(R.string.status_fix)) }
        }
    }
}
