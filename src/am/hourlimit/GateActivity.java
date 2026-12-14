package am.hourlimit;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.View;

/**
 * Прозрачный экран поверх приложения: попап выбора времени или экран блокировки.
 * Обычный экран, а не окно поверх других приложений, поэтому Android не показывает
 * уведомление «Tempus displaying over other apps». Что показать, решает LimitService.
 */
public class GateActivity extends Activity {

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                    android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::onBack);
        }
        render();
    }

    @Override protected void onNewIntent(Intent i) {
        super.onNewIntent(i);
        setIntent(i);
        render();
    }

    private void render() {
        LimitService s = LimitService.instance;
        View v = s == null ? null : s.buildGate(this);
        if (v == null) {
            finish();
            return;
        }
        setContentView(v);
    }

    @Override protected void onResume() {
        super.onResume();
        LimitService s = LimitService.instance;
        if (s != null) s.gateVisible(this, true);
    }

    @Override protected void onPause() {
        LimitService s = LimitService.instance;
        if (s != null) s.gateVisible(this, false);
        super.onPause();
    }

    @Override protected void onDestroy() {
        LimitService s = LimitService.instance;
        if (s != null) s.gateDestroyed(this);
        super.onDestroy();
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() {
        onBack();
    }

    private void onBack() {
        LimitService s = LimitService.instance;
        if (s != null) s.gateBack();
        else finish();
    }
}
