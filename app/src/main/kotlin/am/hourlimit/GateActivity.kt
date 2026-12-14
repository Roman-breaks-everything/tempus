package am.hourlimit

import android.os.Build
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
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/** Тема приложения: системные динамические цвета Material 3. */
@Composable
fun TempusTheme(content: @Composable () -> Unit) {
    val ctx = LocalContext.current
    val dark = isSystemInDarkTheme()
    val scheme = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = scheme, content = content)
}

/**
 * Прозрачный экран поверх приложения: попап выбора времени или экран блокировки.
 * Обычный экран, а не окно поверх других приложений, поэтому Android не показывает
 * уведомление «Tempus displaying over other apps». Что показать, решает LimitService.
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
            // Нажатия мимо карточки не должны проходить к приложению под экраном.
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
