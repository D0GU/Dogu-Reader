package site.kdash.reader;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/** Offline dictionary (WordNet), unpacked from the app the first time it is used. */
final class Dict {
    private static final String FILE = "dict-1.db";
    private static SQLiteDatabase db;

    private Dict() {}

    private static synchronized SQLiteDatabase db(Context c) throws IOException {
        if (db != null) return db;
        File f = new File(c.getNoBackupFilesDir(), FILE);
        if (!f.isFile()) {
            File part = new File(f.getPath() + ".part");
            try (InputStream in = c.getAssets().open("dict.db"); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            }
            if (!part.renameTo(f)) throw new IOException("Could not unpack the dictionary");
        }
        return db = SQLiteDatabase.openDatabase(f.getPath(), null, SQLiteDatabase.OPEN_READONLY);
    }

    /** {word found, meanings}, or null. */
    static String[] lookup(Context c, String raw) throws IOException {
        SQLiteDatabase d = db(c);
        String w = raw.toLowerCase(Locale.ROOT).replaceAll("'s$|'$", "");
        for (String t : forms(d, w)) {
            try (Cursor q = d.rawQuery("SELECT word, defs FROM words WHERE word=?", new String[]{t})) {
                if (q.moveToNext()) return new String[]{q.getString(0), q.getString(1)};
            }
        }
        return null;
    }

    /** The word itself, its irregular base form (ran, mice), then regular endings taken off. */
    private static Set<String> forms(SQLiteDatabase d, String w) {
        Set<String> out = new LinkedHashSet<>();
        out.add(w);
        try (Cursor q = d.rawQuery("SELECT word FROM forms WHERE form=?", new String[]{w})) {
            while (q.moveToNext()) out.add(q.getString(0));
        }
        String[][] ends = {{"ies", "y"}, {"ied", "y"}, {"ves", "f"}, {"ves", "fe"}, {"es", ""}, {"es", "e"}, {"s", ""}, {"ed", "e"}, {"ed", ""},
                {"ing", "e"}, {"ing", ""}, {"iest", "y"}, {"ier", "y"}, {"est", "e"}, {"est", ""}, {"er", "e"}, {"er", ""}, {"ily", "y"}, {"ly", ""}};
        for (String[] e : ends) {
            if (!w.endsWith(e[0]) || w.length() - e[0].length() < 2) continue;
            String s = w.substring(0, w.length() - e[0].length());
            out.add(s + e[1]);
            int n = s.length();
            if (e[1].isEmpty() && n > 2 && s.charAt(n - 1) == s.charAt(n - 2)) out.add(s.substring(0, n - 1)); // stopped
        }
        if (w.contains("-")) for (String p : w.split("-")) if (p.length() > 2) out.add(p);
        return out;
    }
}
