package am.hourlimit

import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp

/** Opens when the one-number widget is added (or reconfigured): pick the screen time or one group for this widget. */
class WidgetConfigActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        FileLog.init(this)
        val id = intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, AppWidgetManager.INVALID_APPWIDGET_ID)
        // Leaving without a choice cancels adding the widget.
        setResult(RESULT_CANCELED, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        if (id == AppWidgetManager.INVALID_APPWIDGET_ID) { finish(); return }
        val groups = Groups.load(this)
        val current = Prefs.smallWidget(this, id)
        setContent {
            TempusTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    Column(Modifier.systemBarsPadding().padding(16.dp).verticalScroll(rememberScrollState())) {
                        Text(stringResource(R.string.small_widget_pick), style = MaterialTheme.typography.headlineSmall,
                            modifier = Modifier.padding(start = 8.dp, top = 24.dp, bottom = 12.dp))
                        (listOf("" to stringResource(R.string.small_widget_screen)) + groups.map { it.id to it.name }).forEach { (g, name) ->
                            val on = current == g
                            Row(Modifier.fillMaxWidth().selectable(selected = on) { pick(id, g) },
                                verticalAlignment = Alignment.CenterVertically) {
                                RadioButton(selected = on, onClick = null, modifier = Modifier.padding(12.dp))
                                Text(name, style = MaterialTheme.typography.bodyLarge)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun pick(id: Int, group: String) {
        Prefs.setSmallWidget(this, id, group)
        FileLog.w("widget $id configured: ${group.ifEmpty { "screen" }}")
        Widget.updateAsync(this)
        setResult(RESULT_OK, Intent().putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, id))
        finish()
    }
}
