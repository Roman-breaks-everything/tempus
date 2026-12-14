package am.hourlimit;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/** Настройки: минуты в скользящий час и список ограниченных пакетов. */
final class Prefs {
    private static final String FILE = "settings";
    private static final String KEY_MINUTES = "minutes";
    private static final String KEY_PACKAGES = "packages";
    static final Set<String> DEFAULT_PACKAGES = new HashSet<>(Arrays.asList(
            "com.instagram.android",
            "com.instagram.barcelona",
            "com.reddit.frontpage"));

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static int minutes(Context c) {
        return sp(c).getInt(KEY_MINUTES, 5);
    }

    static void setMinutes(Context c, int m) {
        sp(c).edit().putInt(KEY_MINUTES, m).apply();
    }

    static long limitMs(Context c) {
        return minutes(c) * 60_000L;
    }

    static Set<String> packages(Context c) {
        return new HashSet<>(sp(c).getStringSet(KEY_PACKAGES, DEFAULT_PACKAGES));
    }

    static void setPackages(Context c, Set<String> p) {
        sp(c).edit().putStringSet(KEY_PACKAGES, new HashSet<>(p)).apply();
    }

    static boolean keepAliveWindow(Context c) {
        return sp(c).getBoolean("keepalive_window", false);
    }

    static void setKeepAliveWindow(Context c, boolean on) {
        sp(c).edit().putBoolean("keepalive_window", on).apply();
    }

    /** Есть ли Tempus в системном списке HyperOS com.miui.game.allowlist; null — прочитать не удалось. */
    static Boolean inGameAllowlist(Context c) {
        try {
            String v = android.provider.Settings.System.getString(c.getContentResolver(), "com.miui.game.allowlist");
            if (v == null) return false;
            for (String p : v.split("_")) if (p.equals(c.getPackageName())) return true;
            return false;
        } catch (Throwable t) {
            FileLog.e("read allowlist failed", t);
            return null;
        }
    }

    static void setAllowlistState(Context c, Boolean in) {
        sp(c).edit().putString("allowlist_state", in == null ? "unknown" : in ? "yes" : "no").apply();
    }

    static String allowlistState(Context c) {
        return sp(c).getString("allowlist_state", "unknown");
    }

    private Prefs() {}
}
