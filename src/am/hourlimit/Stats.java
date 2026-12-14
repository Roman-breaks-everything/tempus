package am.hourlimit;

import android.content.Context;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileReader;
import java.io.FileWriter;
import java.util.ArrayList;
import java.util.List;

/**
 * Журнал событий Tempus: блокировки и отказы («Не заходить»).
 * Файл files/stats.txt, строки "время_мс<TAB>пакет<TAB>тип". Хранится 30 дней.
 */
final class Stats {
    static final String BLOCK = "block";
    static final String DECLINE = "decline";
    private static final long KEEP = 30L * 24 * 60 * 60 * 1000;

    static final class Event {
        long time;
        String pkg;
        String type;
    }

    private static File file(Context c) {
        return new File(c.getFilesDir(), "stats.txt");
    }

    static synchronized void add(Context c, String pkg, String type) {
        try (FileWriter w = new FileWriter(file(c), true)) {
            w.write(System.currentTimeMillis() + "\t" + pkg + "\t" + type + "\n");
        } catch (Exception e) {
            FileLog.e("stats add failed", e);
        }
    }

    static synchronized List<Event> read(Context c, long since) {
        List<Event> out = new ArrayList<>();
        List<String> keep = new ArrayList<>();
        long cutoff = System.currentTimeMillis() - KEEP;
        File f = file(c);
        if (!f.exists()) return out;
        try (BufferedReader r = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = r.readLine()) != null) {
                String[] p = line.split("\t");
                if (p.length != 3) continue;
                long t = Long.parseLong(p[0]);
                if (t >= cutoff) keep.add(line);
                if (t < since) continue;
                Event e = new Event();
                e.time = t;
                e.pkg = p[1];
                e.type = p[2];
                out.add(e);
            }
        } catch (Exception e) {
            FileLog.e("stats read failed", e);
        }
        // Чистим старое, чтобы файл не рос бесконечно.
        try (FileWriter w = new FileWriter(f, false)) {
            for (String s : keep) w.write(s + "\n");
        } catch (Exception ignored) {
        }
        return out;
    }

    private Stats() {}
}
