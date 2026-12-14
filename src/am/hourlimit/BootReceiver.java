package am.hourlimit;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.util.Log;

public class BootReceiver extends BroadcastReceiver {
    @Override public void onReceive(Context c, Intent i) {
        try {
            FileLog.init(c);
            FileLog.w("boot/replace: " + i.getAction());
            LimitService.start(c);
        } catch (Throwable t) {
            Log.w(LimitService.TAG, "start on boot failed", t);
        }
    }
}
