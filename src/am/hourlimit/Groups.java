package am.hourlimit;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** Группы приложений: у каждой своё название, лимит минут на скользящий час и набор пакетов. */
final class Groups {
    static final class Group {
        String id;
        String name;
        int minutes;
        int dailyMinutes;          // дневной лимит; 0 — выключен
        boolean enabled = true;
        Set<String> packages = new LinkedHashSet<>();

        long limitMs() {
            return minutes * Usage.MIN;
        }

        long dailyLimitMs() {
            return dailyMinutes * Usage.MIN;
        }
    }

    private static final String FILE = "settings";
    private static final String KEY = "groups";
    private static String cachedJson;
    private static List<Group> cached;

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** Все группы. Если групп ещё нет — одна группа «Соцсети» из старых настроек (или по умолчанию). */
    static synchronized List<Group> load(Context c) {
        String json = sp(c).getString(KEY, null);
        if (json == null) {
            Group g = new Group();
            g.id = "g1";
            g.name = c.getString(R.string.default_group);
            g.minutes = Prefs.minutes(c);
            g.packages.addAll(Prefs.packages(c));
            List<Group> l = new ArrayList<>();
            l.add(g);
            save(c, l);
            json = sp(c).getString(KEY, "[]");
        }
        if (json.equals(cachedJson) && cached != null) return copy(cached);
        List<Group> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(json);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Group g = new Group();
                g.id = o.getString("id");
                g.name = o.optString("name", "Group");
                g.minutes = o.optInt("minutes", 5);
                g.dailyMinutes = o.optInt("daily", 0);
                g.enabled = o.optBoolean("enabled", true);
                JSONArray p = o.optJSONArray("packages");
                if (p != null) for (int j = 0; j < p.length(); j++) g.packages.add(p.getString(j));
                out.add(g);
            }
        } catch (Exception e) {
            FileLog.e("groups parse failed", e);
        }
        cachedJson = json;
        cached = out;
        return copy(out);
    }

    static synchronized void save(Context c, List<Group> groups) {
        JSONArray a = new JSONArray();
        try {
            for (Group g : groups) {
                JSONObject o = new JSONObject();
                o.put("id", g.id);
                o.put("name", g.name);
                o.put("minutes", g.minutes);
                o.put("daily", g.dailyMinutes);
                o.put("enabled", g.enabled);
                JSONArray p = new JSONArray();
                for (String s : g.packages) p.put(s);
                o.put("packages", p);
                a.put(o);
            }
        } catch (Exception e) {
            FileLog.e("groups save failed", e);
        }
        sp(c).edit().putString(KEY, a.toString()).commit();
    }

    static String newId(List<Group> groups) {
        int n = 1;
        while (true) {
            String id = "g" + n;
            boolean used = false;
            for (Group g : groups) if (g.id.equals(id)) used = true;
            if (!used) return id;
            n++;
        }
    }

    /** Все пакеты из всех групп (включённых и выключенных). */
    static Set<String> allPackages(List<Group> groups) {
        Set<String> s = new LinkedHashSet<>();
        for (Group g : groups) s.addAll(g.packages);
        return s;
    }

    private static List<Group> copy(List<Group> src) {
        List<Group> out = new ArrayList<>();
        for (Group g : src) {
            Group n = new Group();
            n.id = g.id;
            n.name = g.name;
            n.minutes = g.minutes;
            n.dailyMinutes = g.dailyMinutes;
            n.enabled = g.enabled;
            n.packages = new LinkedHashSet<>(g.packages);
            out.add(n);
        }
        return out;
    }

    private Groups() {}
}
