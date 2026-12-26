package site.kdash.reader;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import java.io.File;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Remembers which file belongs to which book on the server. File names are not enough for that: many
 * libraries have several volumes with exactly the same name. Used from the main thread only.
 */
final class Downloads {
    static final class Job {
        int percent;
        String error;     // set when it failed
        Runnable changed; // redraws the button on screen, if there still is one
    }

    private static final Map<String, Job> jobs = new HashMap<>();
    private static final Set<File> taken = new HashSet<>(); // names in use by running downloads
    private static SharedPreferences saved;

    private Downloads() {}

    private static SharedPreferences saved(Context c) {
        if (saved == null) saved = c.getApplicationContext().getSharedPreferences("downloads", Context.MODE_PRIVATE);
        return saved;
    }

    /** What identifies a book: its place on the server, without the address or key. */
    static String key(String url) {
        return url.replaceFirst("^.*?/api/opds/[^/]+/", "").replaceFirst("[?#].*$", "").replaceFirst("/download/.*$", "");
    }

    /** The file for this book, or null when it is not on the device. */
    static File find(Context c, Opds.Entry e) {
        if (e.downloadUrl == null) return null;
        String path = saved(c).getString(key(e.downloadUrl), null);
        if (path != null) return new File(path).isFile() ? new File(path) : null;
        File f = named(e, 1); // copied here some other way, for example by KOReader
        if (!f.isFile()) return null;
        Library.Book b = App.library.get(f.getPath());
        return b != null && Library.plain(b.title).equals(Library.plain(e.title)) ? f : null;
    }

    static Job job(Opds.Entry e) { return jobs.get(key(e.downloadUrl)); }

    /** Kavita's own file name, made safe. */
    private static File named(Opds.Entry e, int copy) {
        String last = Uri.parse(e.downloadUrl).getLastPathSegment();
        String n = (last == null ? e.title : last).replaceAll("(?i)\\.epub$", "").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceFirst("^\\.+", "").trim();
        if (n.length() > 90) n = n.substring(0, 90).trim();
        return new File(App.books(), (n.isEmpty() ? "book" : n) + (copy > 1 ? " (" + copy + ")" : "") + ".epub");
    }

    static void start(Context c, Opds opds, Opds.Entry e, Runnable changed) {
        String key = key(e.downloadUrl);
        Job old = jobs.get(key);
        if (old != null && old.error == null) { old.changed = changed; return; }
        Job job = new Job();
        job.changed = changed;
        jobs.put(key, job);
        File same = named(e, 1).isFile() ? named(e, 1) : null;
        int copy = 1;
        while (named(e, copy).exists() || taken.contains(named(e, copy))) copy++;
        File to = named(e, copy);
        taken.add(to);
        SharedPreferences store = saved(c);
        App.NET.execute(() -> {
            int[] shown = {0};
            try {
                App.books().mkdirs();
                File got = opds.download(e.downloadUrl, to, same, pc -> {
                    if (pc < shown[0] + 25) return; // a few updates are enough on e-ink
                    shown[0] = (int) pc;
                    App.MAIN.post(() -> { job.percent = (int) pc; job.changed.run(); });
                });
                App.library.add(got);
                App.MAIN.post(() -> {
                    store.edit().putString(key, got.getPath()).apply();
                    jobs.remove(key);
                    taken.remove(to);
                    job.changed.run();
                });
            } catch (Exception | OutOfMemoryError x) {
                App.MAIN.post(() -> { job.error = App.message(x); taken.remove(to); job.changed.run(); });
            }
        });
    }
}
