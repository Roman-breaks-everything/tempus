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
            Column(Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp, bottom = 16.dp)) {
                when (ui) {
                    is GateUi.Picker -> PickerContent(ui)
                    is GateUi.Blocked -> BlockedContent(ui)
                }
            }
        }
    }
}

@Composable
private fun PickerContent(ui: GateUi.Picker) {
    val svc = LimitService.instance
    Text(ui.label, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface)
    Spacer(Modifier.height(12.dp))
    Text(stringResource(R.string.picker_body, ui.group, Fmt.min(ui.remaining)),
        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Spacer(Modifier.height(20.dp))
    val choices = LimitService.CHOICES.filter { it <= ui.remaining / Usage.MIN }
    choices.chunked(3).forEach { row ->
        Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { m ->
                FilledTonalButton(onClick = { svc?.pick(m) }, modifier = Modifier.weight(1f)) {
                    Text(stringResource(R.string.picker_min, m))
                }
            }
            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
    Spacer(Modifier.height(4.dp))
    Button(onClick = { svc?.pick(null) }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.picker_all, Fmt.min(ui.remaining)))
    }
    Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { svc?.decline() }) { Text(stringResource(R.string.picker_skip)) }
    }
}

@Composable
private fun BlockedContent(ui: GateUi.Blocked) {
    Text("⌛", fontSize = 32.sp, modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    Text(ui.head, style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onSurface,
        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Spacer(Modifier.height(12.dp))
    Text(ui.body, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth(), textAlign = TextAlign.Center)
    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.End) {
        TextButton(onClick = { LimitService.instance?.dismissBlocked() }) { Text(stringResource(R.string.close)) }
    }
}
