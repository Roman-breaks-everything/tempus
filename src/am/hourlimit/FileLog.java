package am.hourlimit;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileWriter;
import java.io.PrintWriter;
import java.io.StringWriter;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Журнал в файл files/log.txt (читается через run-as), чтобы разбирать сбои после того, как logcat затёрся. */
final class FileLog {
    private static final long MAX = 512 * 1024;
    private static File file;

    static synchronized void init(Context c) {
        file = new File(c.getFilesDir(), "log.txt");
    }

    static synchronized void w(String msg) {
        Log.i(LimitService.TAG, msg);
        if (file == null) return;
        try {
            if (file.length() > MAX) {
                File old = new File(file.getParentFile(), "log.old.txt");
                old.delete();
                file.renameTo(old);
            }
            try (FileWriter fw = new FileWriter(file, true)) {
                fw.write(new SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(new Date()));
                fw.write(' ');
                fw.write(msg);
                fw.write('\n');
            }
        } catch (Throwable ignored) {
        }
    }

    static void e(String msg, Throwable t) {
        StringWriter sw = new StringWriter();
        t.printStackTrace(new PrintWriter(sw));
        w("ERROR " + msg + "\n" + sw);
    }

    private FileLog() {}
}
