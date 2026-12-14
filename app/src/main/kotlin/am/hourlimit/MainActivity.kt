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
    /** Растёт при каждом возврате на экран — по нему перечитываем разрешения и данные. */
    private val resumes = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        setContent { TempusTheme { MainScreen(resumes.intValue) } }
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

/** Названия всех запускаемых приложений: пакет → название. */
private fun loadLabels(c: Context): Map<String, String> {
    val pm = c.packageManager
    val main = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return pm.queryIntentActivities(main, 0)
        .filter { it.activityInfo.packageName != c.packageName }
        .associate { it.activityInfo.packageName to it.loadLabel(pm).toString() }
}

@Composable
private fun MainScreen(resumes: Int) {
    val ctx = LocalContext.current
    val pager = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()
    var labels by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
    LaunchedEffect(Unit) { labels = withContext(Dispatchers.IO) { loadLabels(ctx) } }
    val tabs = listOf(
        Triple(R.string.tab_groups, Icons.AutoMirrored.Filled.List, 0),
        Triple(R.string.tab_stats, Icons.Filled.DateRange, 1),
        Triple(R.string.settings, Icons.Filled.Settings, 2),
    )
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
                0 -> GroupsPage(resumes, labels)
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

// ---------------- Группы ----------------

@Composable
private fun GroupsPage(resumes: Int, labels: Map<String, String>) {
    val ctx = LocalContext.current
    var groups by remember { mutableStateOf(Groups.load(ctx)) }
    var usage by remember { mutableStateOf<Map<String, Usage.Result>>(emptyMap()) }
    val usageOk = remember(resumes) { hasUsageAccess(ctx) }
    val overlayOk = remember(resumes) { Settings.canDrawOverlays(ctx) }
    fun reload() { groups = Groups.load(ctx) }
    LaunchedEffect(resumes) { reload() }
    // Остатки пересчитываем раз в 5 секунд, пока экран открыт.
    LaunchedEffect(resumes, groups) {
        if (!usageOk) return@LaunchedEffect
        while (true) {
            usage = withContext(Dispatchers.Default) { groupUsage(ctx, groups) }
            delay(5000)
        }
    }
    var renaming by remember { mutableStateOf<Group?>(null) }
    var deleting by remember { mutableStateOf<Group?>(null) }
    var picking by remember { mutableStateOf<Group?>(null) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item {
            PageTitle("Tempus")
            Text(stringResource(if (usageOk && overlayOk) R.string.main_running else R.string.main_no_perms),
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, end = 4.dp, bottom = 8.dp))
            if (!usageOk) Button(onClick = { ctx.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) },
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(stringResource(R.string.perm_usage)) }
            if (!overlayOk) Button(onClick = {
                ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + ctx.packageName)))
            }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp)) { Text(stringResource(R.string.perm_overlay)) }
        }
        items(groups, key = { it.id }) { g ->
            GroupCard(g, usage[g.id], labels,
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

    renaming?.let { g -> RenameDialog(g, onDone = { n -> if (n.isNotBlank()) Groups.update(ctx, g.id) { it.copy(name = n.trim()) }; reload(); renaming = null }) }
    deleting?.let { g ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.group_delete_title, g.name)) },
            text = { Text(stringResource(R.string.group_delete_body)) },
            confirmButton = {
                TextButton(onClick = { Groups.save(ctx, Groups.load(ctx).filter { it.id != g.id }); reload(); deleting = null }) {
                    Text(stringResource(R.string.group_delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    picking?.let { g -> AppsDialog(g, groups, labels, onDone = { reload(); picking = null }) }
}

private fun groupUsage(ctx: Context, groups: List<Group>): Map<String, Usage.Result> {
    val now = System.currentTimeMillis()
    val usm = ctx.getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
    val raw = Usage.scan(usm, minOf(Usage.dayStarts(1)[0], now - 2 * Usage.HOUR), now, Groups.allPackages(groups))
    val ex = LimitService.readExcluded(ctx)
    return groups.associate { it.id to Usage.forGroup(raw, it.packages, it.limitMs, it.dailyLimitMs, ex, now, null) }
}

@Composable
private fun GroupCard(
    g: Group, r: Usage.Result?, labels: Map<String, String>,
    onChange: ((Group) -> Group) -> Unit, onApps: () -> Unit, onRename: () -> Unit, onDelete: () -> Unit,
) {
    val ctx = LocalContext.current
    TempusCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(g.name, style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            Switch(checked = g.enabled, onCheckedChange = { c -> onChange { it.copy(enabled = c) } })
        }
        // Часовой лимит: 1–60 минут.
        var minutes by remember(g.minutes) { mutableFloatStateOf(g.minutes.toFloat()) }
        Text(stringResource(R.string.group_minutes, minutes.toInt()), style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.padding(top = 8.dp))
        Slider(value = minutes, onValueChange = { minutes = Math.round(it).toFloat() }, valueRange = 1f..60f,
            onValueChangeFinished = { val m = minutes.toInt(); onChange { it.copy(minutes = m) } })

        // Дневной лимит: шаг 15 минут, до 8 часов.
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.daily_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
            Switch(checked = g.dailyMinutes > 0, onCheckedChange = { c -> onChange { it.copy(dailyMinutes = if (c) 60 else 0) } })
        }
        if (g.dailyMinutes > 0) {
            var daily by remember(g.dailyMinutes) { mutableFloatStateOf(g.dailyMinutes.toFloat()) }
            Text(stringResource(R.string.daily_amount, Fmt.dur(ctx, daily.toLong() * Usage.MIN)),
                style = MaterialTheme.typography.bodyLarge, modifier = Modifier.padding(top = 4.dp))
            Slider(value = daily, onValueChange = { daily = (Math.round(it / 15f) * 15).toFloat() },
                valueRange = 15f..480f,
                onValueChangeFinished = { val m = daily.toInt(); onChange { it.copy(dailyMinutes = m) } })
        }

        // Сколько осталось сейчас.
        if (r != null) {
            Text(stringResource(R.string.group_left_hour, Fmt.min(r.hourRemaining), Fmt.min(g.limitMs)),
                style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 4.dp))
            if (g.dailyMinutes > 0) {
                Text(stringResource(R.string.group_left_day, Fmt.min(r.dayRemaining), Fmt.min(g.dailyLimitMs)),
                    style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(top = 2.dp))
            }
        }
        Text(if (g.packages.isEmpty()) stringResource(R.string.group_no_apps)
            else g.packages.joinToString(" · ") { labels[it] ?: it },
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 12.dp))
        Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
            TextButton(onClick = onApps) { Text(stringResource(R.string.group_apps)) }
            TextButton(onClick = onRename) { Text(stringResource(R.string.group_rename)) }
            TextButton(onClick = onDelete) { Text(stringResource(R.string.group_delete), color = MaterialTheme.colorScheme.error) }
        }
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

/** Выбор приложений: приложения из других групп помечены и при выборе переезжают сюда. */
@Composable
private fun AppsDialog(g: Group, groups: List<Group>, labels: Map<String, String>, onDone: () -> Unit) {
    val ctx = LocalContext.current
    val owner = remember(groups) { groups.filter { it.id != g.id }.flatMap { o -> o.packages.map { it to o.name } }.toMap() }
    var selected by remember { mutableStateOf(g.packages) }
    val pkgs = remember(labels) {
        labels.keys.sortedWith(compareBy<String>({ it !in g.packages }, { labels[it]?.lowercase() }))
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
                // Одно приложение — только в одной группе.
                Groups.save(ctx, Groups.load(ctx).map {
                    if (it.id == g.id) it.copy(packages = selected) else it.copy(packages = it.packages - selected)
                })
                onDone()
            }) { Text(stringResource(R.string.done)) }
        },
        dismissButton = { TextButton(onClick = onDone) { Text(stringResource(R.string.cancel)) } },
    )
}

// ---------------- Статистика ----------------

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
                    // Подписи часов: по одной на каждые 6 столбиков, иначе «18» не помещается под одним.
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

/** Столбики: высота по значению, подписи снизу; selected — выделенный столбик. */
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

// ---------------- Настройки ----------------

private val LANG_TAGS = listOf("", "en", "ru")

@Composable
private fun SettingsPage(resumes: Int) {
    val ctx = LocalContext.current
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp)) {
        item { PageTitle(stringResource(R.string.settings)) }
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
            Section(stringResource(R.string.guard))
            val st = remember(resumes) { Prefs.allowlistState(ctx) }
            var guard by remember { mutableStateOf(Prefs.keepAliveWindow(ctx)) }
            TempusCard {
                Text(stringResource(when (st) { "yes" -> R.string.guard_yes; "no" -> R.string.guard_no; else -> R.string.guard_unknown }),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.guard_switch), style = MaterialTheme.typography.bodyLarge, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Switch(checked = guard, onCheckedChange = { guard = it; Prefs.setKeepAliveWindow(ctx, it) })
                }
                Text(stringResource(R.string.guard_hint), style = MaterialTheme.typography.bodySmall,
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
