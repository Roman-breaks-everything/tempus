package am.hourlimit

import android.Manifest
import android.app.AppOpsManager
import android.app.LocaleManager
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.LocaleList
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SliderState
import androidx.compose.runtime.SideEffect
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.selection.selectable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date

class MainActivity : ComponentActivity() {
    /** Grows on every return to the screen; used to re-read permissions and data. */
    private val resumes = mutableIntStateOf(0)
    /** Page asked for by the launching intent (the widget opens Stats); -1 = none. */
    private val wantedTab = mutableIntStateOf(-1)
    /** Debuggable builds: grows on every return to the app from outside, to show the setup screen again. */
    private val entries = mutableIntStateOf(0)

    override fun onRestart() {
        super.onRestart()
        // Coming back from a system screen opened by the setup list is not a new entry.
        if (BuildConfig.DEBUG && !Setup.away && Prefs.debugSetup(this)) entries.intValue++
        Setup.away = false
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        wantedTab.intValue = intent.getIntExtra(EXTRA_TAB, -1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        FileLog.init(this)
        if (savedInstanceState == null) wantedTab.intValue = intent.getIntExtra(EXTRA_TAB, -1)
        setContent { TempusTheme { MainScreen(resumes.intValue, wantedTab.intValue, entries.intValue) { wantedTab.intValue = -1 } } }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_STATS = 1
    }

    override fun onResume() {
        super.onResume()
        if (hasUsageAccess(this) && Settings.canDrawOverlays(this)) LimitService.start(this)
        resumes.intValue++
    }
}

fun hasUsageAccess(c: Context): Boolean {
    val ops = c.getSystemService(AppOpsManager::class.java)
    return ops.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) ==
        AppOpsManager.MODE_ALLOWED
}

/** Labels of all launchable apps: package -> label. */
private fun loadLabels(c: Context): Map<String, String> {
    val pm = c.packageManager
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(main, 0)
        .filter { it.activityInfo.packageName != c.packageName }
        .associate { it.activityInfo.packageName to it.loadLabel(pm).toString() } +
        (Shorts.PKG to Shorts.LABEL)   // pseudo-app: can be added to a group like any other
}

@Composable
private fun MainScreen(resumes: Int, wantedTab: Int, entries: Int, onTabShown: () -> Unit) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(initialPage = wantedTab.coerceIn(0, 2), pageCount = { 3 })
    val scope = rememberCoroutineScope()
    LaunchedEffect(wantedTab) {
        if (wantedTab in 0..2) { pager.scrollToPage(wantedTab); onTabShown() }
    }
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) { labels = withContext(Dispatchers.IO) { loadLabels(ctx) } }
    val tabs = listOf(
        Triple(R.string.tab_groups, Icons.AutoMirrored.Filled.List, 0),
        Triple(R.string.tab_stats, Icons.Filled.DateRange, 1),
        Triple(R.string.settings, Icons.Filled.Settings, 2),
    )
    // First run: the setup list instead of the app, until it is closed with "Done" or "Later". It is shown
    // even when everything required is already on: the optional items are worth seeing once.
    val debugSetup = BuildConfig.DEBUG && Prefs.debugSetup(ctx)
    var setup by remember { mutableStateOf(debugSetup || !Prefs.setupSeen(ctx)) }
    var demo by remember { mutableStateOf(debugSetup) }
    if (BuildConfig.DEBUG) LaunchedEffect(entries) { if (entries > 0) { demo = true; setup = true } }
    if (setup) {
        SetupScreen(resumes, demo) { Prefs.setSetupSeen(ctx); setup = false; demo = false }
        return
    }
    Scaffold(
        bottomBar = {
            NavigationBar {
                tabs.forEach { (title, icon, i) ->
                    NavigationBarItem(
                        selected = pager.currentPage == i,
                        onClick = { scope.launch { pager.animateScrollToPage(i) } },
                        icon = { Icon(icon, contentDescription = null) },
                        label = { Text(stringResource(title)) },
                    )
                }
            }
        },
    ) { pad ->
        HorizontalPager(state = pager, modifier = Modifier.fillMaxSize().padding(pad), verticalAlignment = Alignment.Top) { page ->
            when (page) {
                0 -> GroupsPage(resumes, labels) { setup = true }
                1 -> StatsPage(resumes, labels)
                else -> SettingsPage(resumes)
            }
        }
    }
}

@Composable
private fun PageTitle(text: String) {
    Text(text, style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.padding(start = 4.dp, top = 24.dp, bottom = 8.dp))
}

@Composable
private fun Section(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Medium,
        color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(start = 4.dp, top = 20.dp, bottom = 8.dp))
}

@Composable
private fun TempusCard(content: @Composable () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
    ) { Column(Modifier.padding(16.dp)) { content() } }
}

// ---------------- Groups ----------------

@Composable
private fun GroupsPage(resumes: Int, labels: Map<String, String>, onSetup: () -> Unit) {
    val ctx = LocalContext.current
    var groups by remember { mutableStateOf(Groups.load(ctx)) }
    var usage by remember { mutableStateOf<Map<String, Usage.Result>>(emptyMap()) }
    var weekend by remember { mutableStateOf<Map<String, Weekend.State>>(emptyMap()) }
    val usageOk = remember(resumes) { hasUsageAccess(ctx) }
    val overlayOk = remember(resumes) { Settings.canDrawOverlays(ctx) }
    fun reload() { groups = Groups.load(ctx) }
    LaunchedEffect(resumes) { reload() }
    // Recalculate remaining time every 5 seconds while the screen is open.
    LaunchedEffect(resumes, groups) {
        if (!usageOk) return@LaunchedEffect
        while (true) {
            val (u, w) = withContext(Dispatchers.Default) { groupUsage(ctx, groups) }
            usage = u
            weekend = w
            delay(5000)
        }
    }
    val expanded = remember { mutableStateMapOf<String, Boolean>() }
    var renaming by remember { mutableStateOf<Group?>(null) }
    var deleting by remember { mutableStateOf<Group?>(null) }
    var picking by remember { mutableStateOf<Group?>(null) }

    Column(Modifier.fillMaxSize()) {
    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            PageTitle("Tempus")
            StatusLine(resumes, onSetup)
        }
        items(groups, key = { it.id }) { g ->
            GroupCard(g, usage[g.id], weekend[g.id], labels, expanded[g.id] == true, onExpand = { expanded[g.id] = expanded[g.id] != true },
                onChange = { f -> Groups.update(ctx, g.id, f); reload() },
                onApps = { picking = g }, onRename = { renaming = g }, onDelete = { deleting = g })
        }
        item {
            FilledTonalButton(onClick = {
                val gs = Groups.load(ctx)
                Groups.save(ctx, gs + Group(Groups.newId(gs), ctx.getString(R.string.new_group, gs.size + 1), 10))
                reload()
            }, modifier = Modifier.padding(top = 12.dp, bottom = 24.dp)) { Text(stringResource(R.string.group_add)) }
        }
    }
    ShortsPauseButton(resumes)
    }

    renaming?.let { g -> RenameDialog(g, onDone = { n -> if (n.isNotBlank()) Groups.update(ctx, g.id) { it.copy(name = n.trim()) }; reload(); renaming = null }) }
    deleting?.let { g ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.group_delete_title, g.name)) },
            text = { Text(stringResource(R.string.group_delete_body)) },
            confirmButton = {
                TextButton(onClick = { Groups.save(ctx, Groups.load(ctx).filter { it.id != g.id }); Prefs.clearGroup(ctx, g.id); reload(); deleting = null }) {
                    Text(stringResource(R.string.group_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    picking?.let { g -> AppsDialog(g, groups, labels, onDone = { reload(); picking = null }) }
}

/** Pinned under the group list: turns the Shorts service off for 10 minutes, with a countdown while paused. */
@Composable
private fun ShortsPauseButton(resumes: Int) {
    val ctx = LocalContext.current
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val can = remember(resumes) { Shorts.canToggle(ctx) }
    val enabled = remember(now, resumes) { Shorts.isEnabled(ctx) }
    val until = remember(now, resumes) { Shorts.pauseUntil(ctx) }
    val paused = until > now
    if (!can || !(enabled || paused)) return
    FilledTonalButton(
        onClick = { if (paused) Shorts.resume(ctx) else Shorts.pause(ctx); now = System.currentTimeMillis() },
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(if (paused) stringResource(R.string.shorts_pause_left, Fmt.clock(until - now))
        else stringResource(R.string.shorts_pause, (Shorts.PAUSE_MS / Usage.MIN).toInt()))
    }
}

private fun groupUsage(ctx: Context, groups: List<Group>): Pair<Map<String, Usage.Result>, Map<String, Weekend.State>> {
    val now = System.currentTimeMillis()
    val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val raw = Usage.scan(usm, minOf(Usage.dayStarts(1)[0], now - 2 * Usage.HOUR), now, Groups.allPackages(groups))
    val ex = LimitService.readExcluded(ctx)
    val res = groups.associate { it.id to Usage.forGroup(raw, it.packages, it.limitMs, it.dailyLimitMs, ex, now, null,
        Prefs.bucket(ctx, it.id)) }
    val wk = groups.filter { it.weekendOn(now) }.associate { it.id to Weekend.state(ctx, it, raw, ex, now, null) }
    return res to wk
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GroupCard(
    g: Group, r: Usage.Result?, ws: Weekend.State?, labels: Map<String, String>, expanded: Boolean, onExpand: () -> Unit,
    onChange: ((Group) -> Group) -> Unit, onApps: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit,
) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = cs.surfaceContainerHigh),
    ) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 8.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            // Header: tap to expand or collapse the group.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clickable(onClick = onExpand),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, tint = cs.onSurfaceVariant,
                        modifier = Modifier.rotate(if (expanded) 90f else 0f))
                    Spacer(Modifier.width(6.dp))
                    Text(g.name, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold,
                        color = if (g.enabled) cs.onSurface else cs.onSurfaceVariant)
                }
                Switch(checked = g.enabled, onCheckedChange = { c -> onChange { it.copy(enabled = c) } })
            }

            // Remaining time: always visible, also when collapsed.
            val dim = if (g.enabled) 1f else 0.55f
            if (ws != null) {
                Text(stringResource(R.string.weekend_today), style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium, color = cs.primary, modifier = Modifier.alpha(dim))
                if (ws.onBreak) Text(stringResource(R.string.break_until, Fmt.time(ws.breakEnd)),
                    style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.alpha(dim))
                else TimeRow(stringResource(R.string.row_break), ws.left, Weekend.PLAY, dim)
            } else if (r != null) {
                TimeRow(stringResource(R.string.row_session), r.hourRemaining, g.limitMs, dim)
                if (r.returnAt > 0 && r.hourRemaining < g.limitMs) {
                    Text(stringResource(R.string.returns_at, Fmt.min(r.returnAmount), Fmt.time(r.returnAt)),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.alpha(dim).padding(top = 0.dp))
                }
                if (g.dailyMinutes > 0) TimeRow(stringResource(R.string.row_daily), r.dayRemaining, g.dailyLimitMs, dim)
                // Closed until tomorrow: the two rows above may still show some time, so say it in words.
                if (r.dayExhausted) Text(stringResource(R.string.opens_tomorrow),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.alpha(dim))
            }

            if (expanded) {
                HorizontalDivider(color = cs.outlineVariant)
                // Hourly limit: 1-60 minutes.
                var minutes by remember(g.minutes) { mutableFloatStateOf(g.minutes.toFloat()) }
                LabelValue(stringResource(R.string.hour_limit_label), Fmt.dur(ctx, minutes.toLong() * Usage.MIN))
                RoundSlider(value = minutes, onValueChange = { minutes = Math.round(it).toFloat() }, valueRange = 1f..60f,
                    // The daily limit can't be below the hourly one: raise it together with the hourly limit.
                    onValueChangeFinished = {
                        val m = minutes.toInt()
                        onChange { it.copy(minutes = m, dailyMinutes = if (it.dailyMinutes > 0) maxOf(it.dailyMinutes, m) else 0) }
                    })
                // Daily limit: a switch and a slider from the hourly limit up to 8 hours, in 5-minute steps.
                var daily by remember(g.dailyMinutes, g.minutes) { mutableFloatStateOf(maxOf(g.minutes, g.dailyMinutes).toFloat()) }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.daily_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    if (g.dailyMinutes > 0) Text(Fmt.dur(ctx, daily.toLong() * Usage.MIN), style = MaterialTheme.typography.bodyLarge,
                        color = cs.onSurfaceVariant, modifier = Modifier.padding(end = 12.dp))
                    Switch(checked = g.dailyMinutes > 0, onCheckedChange = { c -> onChange { it.copy(dailyMinutes = if (c) maxOf(60, it.minutes) else 0) } })
                }
                if (g.dailyMinutes > 0) {
                    RoundSlider(value = daily, onValueChange = { daily = maxOf(g.minutes, Math.round(it / 5f) * 5).toFloat() },
                        valueRange = g.minutes.toFloat()..480f,
                        onValueChangeFinished = { val m = daily.toInt(); onChange { it.copy(dailyMinutes = m) } })
                }
                // Weekend mode days.
                Text(stringResource(R.string.weekend_days), style = MaterialTheme.typography.bodyLarge)
                WeekdayPicker(g.weekendDays) { d -> onChange { it.copy(weekendDays = if (d in it.weekendDays) it.weekendDays - d else it.weekendDays + d) } }
                Text(stringResource(R.string.weekend_hint), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                // Group apps as chips.
                if (g.packages.isEmpty()) {
                    Text(stringResource(R.string.group_no_apps), style = MaterialTheme.typography.bodyMedium, color = cs.onSurfaceVariant)
                } else {
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        g.packages.forEach { p ->
                            Text(labels[p] ?: p, style = MaterialTheme.typography.bodySmall, color = cs.onSurface,
                                modifier = Modifier.border(1.dp, cs.outlineVariant, RoundedCornerShape(50)).padding(horizontal = 12.dp, vertical = 6.dp))
                        }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onApps) { Text(stringResource(R.string.group_apps)) }
                    if (!g.shortsOnly) TextButton(onClick = onRename) { Text(stringResource(R.string.group_rename)) }
                    TextButton(onClick = onDelete) { Text(stringResource(R.string.group_delete), color = cs.error) }
                }
            }
        }
    }
}

/** Seven weekday circles (from Monday); selected ones are filled. */
@Composable
private fun WeekdayPicker(selected: Set<Int>, onToggle: (Int) -> Unit) {
    val cs = MaterialTheme.colorScheme
    val locale = androidx.compose.ui.platform.LocalConfiguration.current.locales[0]
    val names = remember(locale) { java.text.DateFormatSymbols.getInstance(locale).shortWeekdays }
    val order = intArrayOf(java.util.Calendar.MONDAY, java.util.Calendar.TUESDAY, java.util.Calendar.WEDNESDAY,
        java.util.Calendar.THURSDAY, java.util.Calendar.FRIDAY, java.util.Calendar.SATURDAY, java.util.Calendar.SUNDAY)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        order.forEach { d ->
            val on = d in selected
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(if (on) cs.primary else cs.surfaceContainerHighest)
                    .clickable { onToggle(d) },
                contentAlignment = Alignment.Center,
            ) {
                Text(names[d].take(2).replaceFirstChar { it.titlecase(locale) }, style = MaterialTheme.typography.bodyMedium,
                    color = if (on) cs.onPrimary else cs.onSurface)
            }
        }
    }
}

/** Slider with a round thumb and a solid track (the stock M3 thumb is a vertical bar). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RoundSlider(value: Float, onValueChange: (Float) -> Unit, valueRange: ClosedFloatingPointRange<Float>,
                        onValueChangeFinished: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val state = remember(valueRange) { SliderState(value, 0, valueRange) }
    SideEffect { if (state.value != value) state.value = value }
    Slider(
        state = state, onValueChange = onValueChange, onValueChangeFinished = onValueChangeFinished,
        thumb = { Box(Modifier.size(22.dp).clip(CircleShape).background(cs.primary)) },
        track = { state ->
            val frac = state.coercedValueAsFraction
            Box(Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(cs.surfaceContainerHighest)) {
                Box(Modifier.fillMaxWidth(frac).fillMaxHeight().background(cs.primary))
            }
        },
    )
}

/** "Session time · 02:04 of 05:00" with a bar below: the less is left, the shorter the filled part. */
@Composable
private fun TimeRow(label: String, remaining: Long, limit: Long, alpha: Float) {
    val cs = MaterialTheme.colorScheme
    Column(Modifier.alpha(alpha), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(label, style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant, modifier = Modifier.weight(1f))
            Text(Fmt.clock(remaining), style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.Medium, color = cs.onSurface)
            Text(" " + stringResource(R.string.of_limit, Fmt.clock(limit)), style = MaterialTheme.typography.bodyLarge, color = cs.onSurfaceVariant)
        }
        val frac = if (limit > 0) (remaining.toFloat() / limit).coerceIn(0f, 1f) else 0f
        Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(cs.surfaceContainerHighest)) {
            Box(Modifier.fillMaxWidth(frac).fillMaxHeight().clip(RoundedCornerShape(4.dp)).background(cs.primary))
        }
    }
}

@Composable
private fun LabelValue(label: String, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
        Text(value, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RenameDialog(g: Group, onDone: (String) -> Unit) {
    var name by remember { mutableStateOf(g.name) }
    AlertDialog(
        onDismissRequest = { onDone("") },
        title = { Text(stringResource(R.string.group_name)) },
        text = { OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onDone(name) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = { onDone("") }) { Text(stringResource(R.string.cancel)) } },
    )
}

/** App picker: apps from other groups are marked and move here when selected. */
@Composable
private fun AppsDialog(g: Group, groups: List<Group>, labels: Map<String, String>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val owner = remember(groups) { groups.filter { it.id != g.id }.flatMap { o -> o.packages.map { it to o.name } }.toMap() }
    var selected by remember { mutableStateOf(g.packages) }
    val pkgs = remember(labels) {
        // Selected first, then the Shorts pseudo-app (otherwise it hides far down under "Y"), then by name.
        labels.keys.sortedWith(compareBy<String>({ it !in g.packages }, { it != Shorts.PKG }, { labels[it]?.lowercase() }))
    }
    AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.pick_apps)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                items(pkgs) { p ->
                    val on = p in selected
                    Row(Modifier.fillMaxWidth().clickable { selected = if (on) selected - p else selected + p },
                        verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = on, onCheckedChange = { selected = if (on) selected - p else selected + p })
                        val name = labels[p] ?: p
                        Text(owner[p]?.let { stringResource(R.string.pick_in_group, name, it) } ?: name,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = {
                // An app can be in only one group.
                Groups.save(ctx, Groups.load(ctx).map {
                    if (it.id == g.id) it.copy(packages = selected) else it.copy(packages = it.packages - selected)
                })
                onDone()
            }) { Text(stringResource(R.string.done)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------- Stats ----------------

private class AppStats(val pkg: String, val time: LongArray, val opens: IntArray, val blocks: IntArray,
                       val skips: IntArray, val hours: Array<LongArray>)

private class GroupStats(val group: Group, val apps: List<AppStats>) {
    fun dayTotals() = LongArray(7) { d -> apps.sumOf { it.time[d] } }
    fun hourTotals(d: Int) = LongArray(24) { h -> apps.sumOf { it.hours[d][h] } }
}

private fun loadStats(ctx: Context): Pair<LongArray, List<GroupStats>> {
    val gs = Groups.load(ctx)
    val days = Usage.dayStarts(7)
    val now = System.currentTimeMillis()
    val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val raw = Usage.scan(usm, days[6], now, Groups.allPackages(gs))
    val evs = Stats.read(ctx, days[6])
    return days to gs.map { g ->
        GroupStats(g, g.packages.map { p ->
            val iv = raw.byPkg[p]
            val opens = IntArray(7); val blocks = IntArray(7); val skips = IntArray(7)
            raw.openTimes[p]?.forEach { t -> Usage.dayIndex(t, days).let { if (it >= 0) opens[it]++ } }
            evs.filter { it.pkg == p }.forEach { e ->
                val d = Usage.dayIndex(e.time, days)
                if (d >= 0) when (e.type) { Stats.BLOCK -> blocks[d]++; Stats.DECLINE -> skips[d]++ }
            }
            val hours = Array(7) { d ->
                Usage.perHourOfDay(iv?.mapNotNull { x ->
                    val a = maxOf(x[0], days[d]); val b = minOf(x[1], days[d] + Usage.DAY)
                    if (b > a) longArrayOf(a, b) else null
                }, days[d])
            }
            AppStats(p, Usage.perDay(iv, days), opens, blocks, skips, hours)
        })
    }
}

@Composable
private fun StatsPage(resumes: Int, labels: Map<String, String>) {
    val ctx = LocalContext.current
    var data by remember { mutableStateOf<Pair<LongArray, List<GroupStats>>?>(null) }
    var day by remember { mutableIntStateOf(0) }
    val usageOk = remember(resumes) { hasUsageAccess(ctx) }
    LaunchedEffect(resumes) { if (usageOk) data = withContext(Dispatchers.Default) { loadStats(ctx) } }
    val locale = ctx.resources.configuration.locales[0]
    val df = remember(locale) { SimpleDateFormat("EE, d MMM", locale) }
    val dShort = remember(locale) { SimpleDateFormat("EE", locale) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item { PageTitle(stringResource(R.string.tab_stats)) }
        val d = data
        if (!usageOk) {
            item { Text(stringResource(R.string.stats_no_access)) }
        } else if (d == null) {
            item { Text(stringResource(R.string.loading), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        } else {
            val (days, groups) = d
            fun dayName(i: Int) = when (i) {
                0 -> ctx.getString(R.string.today)
                1 -> ctx.getString(R.string.yesterday)
                else -> df.format(Date(days[i]))
            }
            items(groups, key = { it.group.id }) { gs ->
                Section(stringResource(R.string.stats_group, gs.group.name, gs.group.minutes))
                TempusCard {
                    val totals = gs.dayTotals()
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(stringResource(R.string.stats_by_day), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                        Text(stringResource(R.string.stats_week, Fmt.dur(ctx, totals.sum())),
                            style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Bars(values = (6 downTo 0).map { totals[it] }, selected = 6 - day,
                        labels = (6 downTo 0).map { dShort.format(Date(days[it])) },
                        onPick = { day = 6 - it })
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.Bottom) {
                        Text(stringResource(R.string.stats_by_hour, dayName(day)), style = MaterialTheme.typography.titleMedium,
                            modifier = Modifier.weight(1f))
                        Text(Fmt.dur(ctx, totals[day]), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    Bars(values = gs.hourTotals(day).toList(), selected = -1, labels = null, onPick = null)
                    // Hour labels: one per 6 bars, otherwise "18" doesn't fit under a single bar.
                    Row(Modifier.fillMaxWidth()) {
                        listOf("0", "6", "12", "18").forEach {
                            Text(it, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.weight(1f))
                        }
                    }
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.stats_apps, dayName(day)), style = MaterialTheme.typography.titleMedium)
                    TableRow("", stringResource(R.string.col_time), stringResource(R.string.col_opens),
                        stringResource(R.string.col_blocks), stringResource(R.string.col_skips), header = true)
                    HorizontalDivider()
                    gs.apps.forEach { a ->
                        TableRow(labels[a.pkg] ?: a.pkg, Fmt.dur(ctx, a.time[day]), num(a.opens[day]),
                            num(a.blocks[day]), num(a.skips[day]), header = false)
                    }
                    if (gs.apps.isEmpty()) Text(stringResource(R.string.group_no_apps), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            item {
                Text(stringResource(R.string.stats_note), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(4.dp, 16.dp, 4.dp, 24.dp))
            }
        }
    }
}

private fun num(n: Int) = if (n == 0) "—" else n.toString()

@Composable
private fun TableRow(a: String, b: String, c: String, d: String, e: String, header: Boolean) {
    val style = if (header) MaterialTheme.typography.labelMedium else MaterialTheme.typography.bodyMedium
    val color = if (header) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        listOf(a to 1.6f, b to 1.3f, c to 1f, d to 1.1f, e to 1f).forEachIndexed { i, (t, w) ->
            Text(t, style = style, color = color, maxLines = 1, overflow = TextOverflow.Ellipsis,
                textAlign = if (i == 0) TextAlign.Start else TextAlign.End, modifier = Modifier.weight(w))
        }
    }
}

/** Bars: height by value, labels below; selected is the highlighted bar. */
@Composable
private fun Bars(values: List<Long>, selected: Int, labels: List<String>?, onPick: ((Int) -> Unit)?) {
    val max = (values.maxOrNull() ?: 0L).coerceAtLeast(1L)
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.primary.copy(alpha = 0.45f)
    val track = MaterialTheme.colorScheme.surfaceContainerHighest
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        values.forEachIndexed { i, v ->
            Column(
                Modifier.weight(1f).let { m -> if (onPick != null) m.selectable(selected = i == selected) { onPick(i) } else m },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Canvas(Modifier.fillMaxWidth().height(if (onPick != null) 72.dp else 56.dp)) {
                    val r = CornerRadius(4.dp.toPx())
                    drawRoundRect(track, cornerRadius = r)
                    val h = size.height * v / max
                    if (h > 0) drawRoundRect(if (selected < 0 || i == selected) primary else muted,
                        topLeft = Offset(0f, size.height - h), size = Size(size.width, h), cornerRadius = r)
                }
                if (labels != null) Text(labels[i], style = MaterialTheme.typography.labelSmall, maxLines = 1,
                    color = if (i == selected) primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

// ---------------- Settings ----------------

private val LANG_TAGS = listOf("", "en", "ru")

@Composable
private fun SettingsPage(resumes: Int) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item { PageTitle(stringResource(R.string.settings)) }
        item {
            // What is on and what is not, re-read every two seconds; anything missing can be turned on from here.
            Section(stringResource(R.string.setup_section))
            var tick by remember { mutableIntStateOf(0) }
            LaunchedEffect(Unit) { while (true) { delay(2000); tick++ } }
            SetupList(resumes * 1000 + tick, false)
        }
        if (Build.VERSION.SDK_INT >= 31) item {
            // Appearance: system, light or dark. The system stores the choice and redraws the screens.
            Section(stringResource(R.string.theme))
            val um = ctx.getSystemService(android.app.UiModeManager::class.java)
            val modes = intArrayOf(android.app.UiModeManager.MODE_NIGHT_AUTO, android.app.UiModeManager.MODE_NIGHT_NO,
                android.app.UiModeManager.MODE_NIGHT_YES)
            var cur by remember { mutableIntStateOf(Prefs.theme(ctx)) }
            TempusCard {
                listOf(R.string.theme_system, R.string.theme_light, R.string.theme_dark).forEachIndexed { i, name ->
                    Row(Modifier.fillMaxWidth().selectable(selected = cur == i) {
                        cur = i
                        Prefs.setTheme(ctx, i)
                        um.setApplicationNightMode(modes[i])
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = cur == i, onClick = null, modifier = Modifier.padding(8.dp))
                        Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        if (Build.VERSION.SDK_INT >= 33) item {
            Section(stringResource(R.string.language))
            val lm = ctx.getSystemService(LocaleManager::class.java)
            val cur = remember(resumes) {
                val l = lm.applicationLocales
                if (l.isEmpty) 0 else LANG_TAGS.indexOf(l[0].language).coerceAtLeast(0)
            }
            TempusCard {
                listOf(stringResource(R.string.language_system), "English", "Русский").forEachIndexed { i, name ->
                    Row(Modifier.fillMaxWidth().selectable(selected = cur == i) {
                        lm.applicationLocales = if (i == 0) LocaleList.getEmptyLocaleList() else LocaleList.forLanguageTags(LANG_TAGS[i])
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = cur == i, onClick = null, modifier = Modifier.padding(8.dp))
                        Text(name, style = MaterialTheme.typography.bodyLarge)
                    }
                }
            }
        }
        item {
            // What the status notification shows on the lock screen. The service picks the change up on its next tick.
            Section(stringResource(R.string.lock))
            var cur by remember { mutableIntStateOf(Prefs.lockMode(ctx)) }
            TempusCard {
                listOf(R.string.lock_off, R.string.lock_current, R.string.lock_all, R.string.lock_bar).forEachIndexed { i, name ->
                    Row(Modifier.fillMaxWidth().selectable(selected = cur == i) {
                        cur = i
                        Prefs.setLockMode(ctx, i)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        RadioButton(selected = cur == i, onClick = null, modifier = Modifier.padding(8.dp))
                        Text(stringResource(name), style = MaterialTheme.typography.bodyLarge)
                    }
                }
                Text(stringResource(R.string.lock_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            // The line in the shade is the notification of the service: only the system can hide it, by its category.
            Section(stringResource(R.string.shade))
            TempusCard {
                Text(stringResource(R.string.shade_hint, stringResource(R.string.channel_status)), style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = {
                    try {
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName)
                            .putExtra(android.provider.Settings.EXTRA_CHANNEL_ID, LimitService.CH_STATUS))
                    } catch (_: Throwable) {
                        ctx.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, ctx.packageName))
                    }
                }) { Text(stringResource(R.string.shade_open)) }
            }
        }
        item {
            Section(stringResource(R.string.shorts))
            // Refresh once a second: the pause button shows a countdown and the service state can change outside the app.
            var now by remember { mutableStateOf(System.currentTimeMillis()) }
            LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
            val can = remember(resumes) { Shorts.canToggle(ctx) }
            val enabled = remember(now, resumes) { Shorts.isEnabled(ctx) }
            val until = remember(now, resumes) { Shorts.pauseUntil(ctx) }
            val paused = until > now
            val inGroup = remember(now, resumes) { Groups.load(ctx).any { Shorts.PKG in it.packages } }
            // Turning the service on asks first: what it is for and what it looks at.
            var shortsAsk by remember { mutableStateOf(false) }
            if (shortsAsk) AlertDialog(
                onDismissRequest = { shortsAsk = false },
                title = { Text(stringResource(R.string.setup_shorts)) },
                text = { Text(stringResource(R.string.setup_shorts_body)) },
                confirmButton = {
                    TextButton(onClick = { shortsAsk = false; Shorts.setWanted(ctx, true); now = System.currentTimeMillis() }) {
                        Text(stringResource(R.string.setup_shorts_agree))
                    }
                },
                dismissButton = { TextButton(onClick = { shortsAsk = false }) { Text(stringResource(R.string.setup_shorts_no)) } },
            )
            TempusCard {
                Text(stringResource(when {
                    paused -> R.string.shorts_state_paused
                    enabled -> R.string.shorts_state_on
                    else -> R.string.shorts_state_off
                }), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (!inGroup) Text(stringResource(R.string.shorts_no_group), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                if (can) {
                    Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.shorts_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                        Spacer(Modifier.width(8.dp))
                        Switch(checked = enabled || paused, onCheckedChange = {
                            if (it) shortsAsk = true else { Shorts.setWanted(ctx, false); now = System.currentTimeMillis() }
                        })
                    }
                    Text(stringResource(R.string.shorts_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                } else {
                    Text(stringResource(R.string.shorts_no_permission), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
                    TextButton(onClick = {
                        ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text(stringResource(R.string.shorts_open_settings)) }
                }
            }
        }
        item {
            Section(stringResource(R.string.guard))
            var guard by remember { mutableStateOf(Prefs.keepAliveWindow(ctx)) }
            TempusCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.guard_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = guard, onCheckedChange = { guard = it; Prefs.setKeepAliveWindow(ctx, it) })
                }
                Text(stringResource(R.string.guard_hint), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
        if (BuildConfig.DEBUG) item {
            // Debuggable builds only; the release build has neither the switch nor the code behind it.
            Section("Debug")
            var on by remember { mutableStateOf(Prefs.debugSetup(ctx)) }
            TempusCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show the setup screen on every launch", style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = on, onCheckedChange = { on = it; Prefs.setDebugSetup(ctx, it) })
                }
                Text("Every item looks off until its button is tapped.", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            Section(stringResource(R.string.about))
            val ver = remember { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" }
            TempusCard {
                Text(stringResource(R.string.about_rolling), style = MaterialTheme.typography.bodyMedium)
                Text(stringResource(R.string.about_icon), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 12.dp))
                Text(stringResource(R.string.version, ver), style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 8.dp))
            }
            Spacer(Modifier.height(24.dp))
        }
    }
}
