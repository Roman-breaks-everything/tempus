package am.hourlimit

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material3.Typography
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight

/**
 * App theme: the Nord palette (nordtheme.com, MIT): dark Polar Night + Frost,
 * light Snow Storm. A few shades are slightly darker/lighter than the original for 4.5:1 text contrast.
 */
private val NordDark = darkColorScheme(
    primary = Color(0xFF88C0D0), onPrimary = Color(0xFF2E3440),
    primaryContainer = Color(0xFF4A5B6B), onPrimaryContainer = Color(0xFFECEFF4),
    secondary = Color(0xFF81A1C1), onSecondary = Color(0xFF2E3440),
    secondaryContainer = Color(0xFF4A5B6B), onSecondaryContainer = Color(0xFFECEFF4),
    background = Color(0xFF2E3440), onBackground = Color(0xFFECEFF4),
    surface = Color(0xFF2E3440), onSurface = Color(0xFFECEFF4),
    surfaceVariant = Color(0xFF434C5E), onSurfaceVariant = Color(0xFFC3CAD8),
    surfaceContainerLowest = Color(0xFF292E39), surfaceContainerLow = Color(0xFF333946),
    surfaceContainer = Color(0xFF3B4252), surfaceContainerHigh = Color(0xFF3B4252),
    surfaceContainerHighest = Color(0xFF434C5E),
    outline = Color(0xFF7B88A1), outlineVariant = Color(0xFF4C566A),
    error = Color(0xFFE0868D), onError = Color(0xFF2E3440),
)

private val NordLight = lightColorScheme(
    primary = Color(0xFF4A6A94), onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD3DEEC), onPrimaryContainer = Color(0xFF2E3440),
    secondary = Color(0xFF5E81AC), onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD3DEEC), onSecondaryContainer = Color(0xFF2E3440),
    background = Color(0xFFECEFF4), onBackground = Color(0xFF2E3440),
    surface = Color(0xFFECEFF4), onSurface = Color(0xFF2E3440),
    surfaceVariant = Color(0xFFD8DEE9), onSurfaceVariant = Color(0xFF4C566A),
    surfaceContainerLowest = Color(0xFFFFFFFF), surfaceContainerLow = Color(0xFFF2F4F8),
    surfaceContainer = Color(0xFFE5E9F0), surfaceContainerHigh = Color(0xFFF8F9FB),
    surfaceContainerHighest = Color(0xFFD8DEE9),
    outline = Color(0xFF7B88A1), outlineVariant = Color(0xFFD8DEE9),
    error = Color(0xFFA5444D), onError = Color(0xFFFFFFFF),
)

/** Inter (SIL OFL 1.1, license in assets/licenses): one variable font file for all weights. */
@OptIn(ExperimentalTextApi::class)
private val Inter = FontFamily(listOf(400, 500, 600, 700).map { w ->
    Font(R.font.inter, FontWeight(w), variationSettings = FontVariation.Settings(FontVariation.weight(w)))
})

private val TempusType = Typography().let { t ->
    fun TextStyle.inter() = copy(fontFamily = Inter)
    Typography(
        displayLarge = t.displayLarge.inter(), displayMedium = t.displayMedium.inter(), displaySmall = t.displaySmall.inter(),
        headlineLarge = t.headlineLarge.inter(), headlineMedium = t.headlineMedium.inter(), headlineSmall = t.headlineSmall.inter(),
        titleLarge = t.titleLarge.inter(), titleMedium = t.titleMedium.inter(), titleSmall = t.titleSmall.inter(),
        bodyLarge = t.bodyLarge.inter(), bodyMedium = t.bodyMedium.inter(), bodySmall = t.bodySmall.inter(),
        labelLarge = t.labelLarge.inter(), labelMedium = t.labelMedium.inter(), labelSmall = t.labelSmall.inter(),
    )
}

@Composable
fun TempusTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) NordDark else NordLight, typography = TempusType, content = content)
}

/**
 * Transparent screen over the app: the time picker or the block screen.
 * A regular activity, not an overlay window, so Android doesn't show the
 * "Tempus is displaying over other apps" notification. LimitService decides what to show.
 */
class GateActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LimitService.instance?.gateCreated(this)
        setContent {
            TempusTheme {
                val ui = Gate.ui.value
                if (ui == null) {
                    LaunchedEffect(Unit) { finish() }
                } else {
                    BackHandler { LimitService.instance?.gateBack() ?: finish() }
                    GateScreen(ui)
                }
            }
        }
    }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        LimitService.instance?.gateEvent("new intent")
    }

    override fun onResume() {
        super.onResume()
        LimitService.instance?.gateVisible(this, true)
    }

    override fun onPause() {
        LimitService.instance?.gateVisible(this, false)
        super.onPause()
    }

    override fun onDestroy() {
        LimitService.instance?.gateDestroyed(this)
        super.onDestroy()
    }
}

@Composable
private fun GateScreen(ui: GateUi) {
    val dark = isSystemInDarkTheme()
    Box(
        Modifier
            .fillMaxSize()
            .background(if (dark) Color(0xE6000000) else Color(0xCC000000))
            // Taps outside the card must not reach the app underneath.
            .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
            .padding(24.dp),
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            modifier = Modifier.fillMaxWidth().widthIn(max = 480.dp),
        ) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 10.dp)) {
                when (ui) {
                    is GateUi.Picker -> PickerContent(ui)
                    is GateUi.Blocked -> BlockedContent(ui)
                }
            }
        }
    }
}

/** Minutes offered on the slider; the last stop, after these, is "all the time that is left". */
private val STOPS = intArrayOf(1, 2, 3, 4, 5, 7, 10, 15, 20, 30, 45, 60)

/**
 * The picker: one slider with a mark for every stop. The thumb snaps to the marks and the phone ticks
 * on each one; the button below opens the app for the chosen time.
 */
@OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)
@Composable
private fun PickerContent(ui: GateUi.Picker) {
    val ctx = LocalContext.current
    val svc = LimitService.instance
    // null stands for "all remaining".
    val stops: List<Int?> = STOPS.filter { it <= ui.remaining / Usage.MIN }.map { it as Int? } + listOf<Int?>(null)
    // Start where the last choice was (or the nearest shorter stop); the very first time, at the shortest.
    // Saved across a rotation or a language change, so the choice made so far is not lost.
    var chosen by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(Prefs.lastPick(ctx)) }
    val index = when (val c = chosen) {
        null -> stops.lastIndex
        else -> stops.indexOfLast { it != null && it <= c }.coerceAtLeast(0)
    }
    val value = stops[index]

    // Two type sizes only: the app name with the chosen time, and everything else.
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(ui.label, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1, modifier = Modifier.weight(1f))
        Text(if (value == null) stringResource(R.string.picker_all_short) else stringResource(R.string.picker_min, value),
            style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
    }
    Text(stringResource(R.string.picker_body, ui.group, Fmt.min(ui.remaining)),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp))
    if (stops.size > 1) {
        val state = remember(stops.size) {
            androidx.compose.material3.SliderState(index.toFloat(), (stops.size - 2).coerceAtLeast(0), 0f..stops.lastIndex.toFloat())
        }
        Slider(
            state = state,
            onValueChange = {
                val i = Math.round(it).coerceIn(0, stops.lastIndex)
                // With two stops the slider has no steps in between and would not snap by itself.
                state.value = if (stops.size == 2) i.toFloat() else it
                if (i != index) {
                    chosen = stops[i]
                    // One tick per mark, like a dial.
                    tick(ctx)
                }
            },
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(36.dp),
            // The stock thumb and track are built for a full-screen page; in a dialog they dwarf the text.
            thumb = {
                Box(Modifier.size(18.dp).background(MaterialTheme.colorScheme.primary, CircleShape))
            },
            track = {
                SliderDefaults.Track(
                    sliderState = it, modifier = Modifier.height(4.dp),
                    thumbTrackGapSize = 0.dp, trackInsideCornerSize = 0.dp, drawStopIndicator = null,
                )
            },
        )
    }
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End,
        verticalAlignment = Alignment.CenterVertically) {
        TextButton(onClick = { svc?.decline() }) { Text(stringResource(R.string.picker_skip)) }
        Spacer(Modifier.width(8.dp))
        Button(onClick = { Prefs.setLastPick(ctx, value); svc?.pick(value) }) { Text(stringResource(R.string.picker_go)) }
    }
}

@Composable
private fun BlockedContent(ui: GateUi.Blocked) {
    Text(ui.head, style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onSurface)
    Text(ui.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(top = 4.dp))
    Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { LimitService.instance?.dismissBlocked() }) { Text(stringResource(R.string.close)) }
    }
}

/**
 * A short tick straight from the vibrator. View haptics are dropped when the system
 * "vibrate on touch" switch is off, and the slider is unusable without them.
 */
private fun tick(context: android.content.Context) {
    val vib = context.getSystemService(android.os.Vibrator::class.java) ?: return
    val effect = android.os.VibrationEffect.createPredefined(android.os.VibrationEffect.EFFECT_TICK)
    if (android.os.Build.VERSION.SDK_INT >= 33) {
        vib.vibrate(effect, android.os.VibrationAttributes.createForUsage(android.os.VibrationAttributes.USAGE_MEDIA))
    } else {
        vib.vibrate(effect)
    }
}
