package site.kdash.reader;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Paint;
import android.graphics.Rect;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/** Books on the device and where you are in each. */
final class Library extends SQLiteOpenHelper {
    static final class Book {
        String path, title, author, series, index;
        double percent;
        int spine, offset;  // offset -1: use xpath, and without that the percentage
        String xpath;
        boolean finished;
        long readAt, added;
        boolean started() { return readAt > 0 || percent > 0; }
    }

    static final class Found {
        KoReader.Progress progress;
        Book book;           // null when the book is not on the device
        boolean exact, selected;
        String title() { return book != null ? book.title : progress.title.isEmpty() ? progress.sidecar.getParentFile().getName().replaceFirst("\\.sdr$", "") : progress.title; }
    }

    static final class Pick {
        final String title, author;
        Pick(String title, String author) { this.title = title; this.author = author; }
    }

    private final File covers;
    private final Context context;

    Library(Context c) {
        super(c, "library.db", null, 3);
        context = c;
        covers = new File(c.getFilesDir(), "covers");
        covers.mkdirs();
        setWriteAheadLoggingEnabled(true);
    }

    @Override public void onCreate(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE books(path TEXT PRIMARY KEY, title TEXT, author TEXT, series TEXT, idx TEXT, size INTEGER, mtime INTEGER,"
                + " present INTEGER DEFAULT 1, added INTEGER, percent REAL DEFAULT 0, spine INTEGER DEFAULT 0, offset INTEGER DEFAULT -1,"
                + " xpath TEXT, finished INTEGER DEFAULT 0, read_at INTEGER DEFAULT 0)");
        db.execSQL("CREATE TABLE pending(md5 TEXT, title TEXT, author TEXT, percent REAL, spine INTEGER, xpath TEXT, finished INTEGER, modified INTEGER)");
        createClub(db);
    }

    @Override public void onUpgrade(SQLiteDatabase db, int from, int to) {
        if (from < 2) createClub(db);
        if (from < 3) db.execSQL("UPDATE books SET mtime=0"); // read every book again, now that more covers are found
    }

    // ---- book club: month "2027-01", or empty for the spares behind "Surprise me"

    private void createClub(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE club(month TEXT, title TEXT, author TEXT)");
        try (java.io.InputStream in = context.getAssets().open("club.txt")) {
            for (String line : new String(Xml.readAll(in), java.nio.charset.StandardCharsets.UTF_8).split("\r?\n")) {
                String[] f = line.split("\\s*\\|\\s*");
                if (line.startsWith("#") || f.length < 3) continue;
                db.execSQL("INSERT INTO club VALUES(?,?,?)", new Object[]{f[0].trim().equals("-") ? "" : f[0].trim(), f[1], f[2].trim()});
            }
        } catch (IOException ignored) { }
    }

    Map<String, Pick> club() {
        Map<String, Pick> out = new java.util.TreeMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT month,title,author FROM club WHERE month<>''", null)) {
            while (c.moveToNext()) out.put(c.getString(0), new Pick(c.getString(1), c.getString(2)));
        }
        return out;
    }

    /** Gives a month its book. What was there goes back to the spares, so nothing is lost. A null title empties the month. */
    synchronized void clubSet(String month, String title, String author) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.execSQL("UPDATE club SET month='' WHERE month=?", new Object[]{month});
            if (title != null) {
                db.execSQL("DELETE FROM club WHERE title=?", new Object[]{title});
                db.execSQL("INSERT INTO club VALUES(?,?,?)", new Object[]{month, title, author == null ? "" : author});
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
    }

    synchronized boolean clubSurprise(String month) {
        String title, author;
        try (Cursor c = getReadableDatabase().rawQuery("SELECT title,author FROM club WHERE month='' ORDER BY RANDOM() LIMIT 1", null)) {
            if (!c.moveToNext()) return false;
            title = c.getString(0);
            author = c.getString(1);
        }
        clubSet(month, title, author);
        return true;
    }

    /** "TITAN" and "TITAN: A Novel" are the same book here. */
    static boolean sameTitle(String a, String b) {
        return plain(a).equals(plain(b)) || plain(a.replaceFirst(":.*$", "")).equals(plain(b)) || plain(b.replaceFirst(":.*$", "")).equals(plain(a));
    }

    // ---- books

    List<Book> all() {
        List<Book> out = new ArrayList<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT path,title,author,series,idx,percent,spine,offset,xpath,finished,read_at,added"
                + " FROM books WHERE present=1 ORDER BY read_at DESC, author COLLATE NOCASE, series COLLATE NOCASE, CAST(idx AS REAL), title COLLATE NOCASE", null)) {
            while (c.moveToNext()) out.add(row(c));
        }
        return out;
    }

    Book get(String path) {
        try (Cursor c = getReadableDatabase().rawQuery("SELECT path,title,author,series,idx,percent,spine,offset,xpath,finished,read_at,added"
                + " FROM books WHERE path=?", new String[]{path})) {
            return c.moveToNext() ? row(c) : null;
        }
    }

    private static Book row(Cursor c) {
        Book b = new Book();
        b.path = c.getString(0); b.title = c.getString(1); b.author = c.getString(2); b.series = c.getString(3); b.index = c.getString(4);
        b.percent = c.getDouble(5); b.spine = c.getInt(6); b.offset = c.getInt(7); b.xpath = c.getString(8);
        b.finished = c.getInt(9) != 0; b.readAt = c.getLong(10); b.added = c.getLong(11);
        return b;
    }

    void savePosition(String path, int spine, int offset, double percent) {
        getWritableDatabase().execSQL("UPDATE books SET spine=?, offset=?, xpath=NULL, percent=?, read_at=? WHERE path=?",
                new Object[]{spine, offset, percent, System.currentTimeMillis(), path});
    }

    void setFinished(String path, boolean finished) {
        getWritableDatabase().execSQL("UPDATE books SET finished=? WHERE path=?", new Object[]{finished ? 1 : 0, path});
    }

    void forgetPlace(String path) {
        getWritableDatabase().execSQL("UPDATE books SET spine=0, offset=-1, xpath=NULL, percent=0, finished=0, read_at=0 WHERE path=?", new Object[]{path});
    }

    /** Deletes the file. The place is kept, for when the same book is downloaded again. */
    boolean delete(String path) {
        File f = new File(path);
        if (f.exists() && !f.delete()) return false;
        getWritableDatabase().execSQL("UPDATE books SET present=0 WHERE path=?", new Object[]{path});
        return true;
    }

    /** Looks for new, changed and removed books. Only new or changed files are opened. */
    synchronized int scan() {
        List<File> files = new ArrayList<>();
        if (App.books().exists() && App.books().listFiles() == null) return 0; // storage not ready: do not call every book gone
        walk(App.books(), 0, files);
        Map<String, long[]> known = new HashMap<>();
        try (Cursor c = getReadableDatabase().rawQuery("SELECT path,size,mtime,present FROM books", null)) {
            while (c.moveToNext()) known.put(c.getString(0), new long[]{c.getLong(1), c.getLong(2), c.getLong(3)});
        }
        Set<String> seen = new HashSet<>();
        for (File f : files) {
            seen.add(f.getPath());
            long[] k = known.get(f.getPath());
            if (k == null || k[0] != f.length() || k[1] != f.lastModified() || k[2] == 0) add(f);
        }
        for (String p : known.keySet()) if (!seen.contains(p))
            getWritableDatabase().execSQL("UPDATE books SET present=0 WHERE path=?", new Object[]{p}); // the place is kept
        return files.size();
    }

    private static void walk(File dir, int depth, List<File> out) {
        File[] list = depth > 8 ? null : dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.getName().startsWith(".")) continue;
            if (f.isDirectory()) { if (!f.getName().endsWith(".sdr")) walk(f, depth + 1, out); }
            else if (f.getName().toLowerCase(Locale.ROOT).endsWith(".epub")) out.add(f);
        }
    }

    /** Adds or refreshes one file, and gives it any imported place that was waiting for it. */
    synchronized Book add(File f) {
        String title = f.getName().replaceFirst("(?i)\\.epub$", ""), author = "", series = "", idx = "";
        try (Epub e = new Epub(f)) {
            if (!e.title.isEmpty()) title = e.title;
            author = e.author; series = e.series; idx = e.seriesIndex;
            if (e.coverPath != null) saveCover(f.getPath(), e.read(e.coverPath));
        } catch (IOException | RuntimeException | OutOfMemoryError ignored) { }
        ContentValues v = new ContentValues();
        v.put("title", title); v.put("author", author); v.put("series", series); v.put("idx", idx);
        v.put("size", f.length()); v.put("mtime", f.lastModified()); v.put("present", 1);
        SQLiteDatabase db = getWritableDatabase();
        if (db.update("books", v, "path=?", new String[]{f.getPath()}) == 0) {
            v.put("path", f.getPath());
            v.put("added", System.currentTimeMillis());
            db.insert("books", null, v);
            takePending(f, title, author);
        }
        return get(f.getPath());
    }

    // ---- covers: small, grey and ready to draw, so lists stay quick on e-ink

    private File coverFile(String path) { return new File(covers, Integer.toHexString(path.hashCode()) + "-" + path.length() + ".png"); }

    Bitmap cover(String path) {
        File f = coverFile(path);
        return f.isFile() ? BitmapFactory.decodeFile(f.getPath()) : null;
    }

    private void saveCover(String path, byte[] data) throws IOException {
        Bitmap b = shrink(data);
        if (b == null) return;
        try (FileOutputStream out = new FileOutputStream(coverFile(path))) { b.compress(Bitmap.CompressFormat.PNG, 100, out); }
    }

    static Bitmap shrink(byte[] data) { return shrink(data, 160); }

    /** At most h high and no wider than that, in the picture's own proportions. */
    static Bitmap shrink(byte[] data, int h) {
        BitmapFactory.Options o = new BitmapFactory.Options();
        o.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (o.outWidth <= 0) return null;
        o.inSampleSize = 1;
        while (Math.max(o.outHeight, o.outWidth) / (o.inSampleSize * 2) >= h) o.inSampleSize *= 2;
        o.inJustDecodeBounds = false;
        Bitmap src = BitmapFactory.decodeByteArray(data, 0, data.length, o);
        if (src == null) return null;
        double fit = Math.min(h / (double) src.getHeight(), h / (double) src.getWidth());
        int w = Math.max(1, (int) Math.round(src.getWidth() * fit));
        h = Math.max(1, (int) Math.round(src.getHeight() * fit));
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.RGB_565);
        ColorMatrix m = new ColorMatrix();
        m.setSaturation(0);
        Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
        p.setColorFilter(new ColorMatrixColorFilter(m));
        Canvas c = new Canvas(out);
        c.drawColor(Color.WHITE);
        c.drawBitmap(src, null, new Rect(0, 0, w, h), p);
        return out;
    }

    // ---- KOReader import

    /** Every EPUB with KOReader progress. Books read further or later here start unticked. */
    List<Found> findKoReader() {
        List<Found> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (Book b : all()) {
            KoReader.Progress p = KoReader.forBook(new File(b.path), App.koreader());
            if (p == null) continue;
            used.add(p.sidecar.getPath());
            if (!p.md5.isEmpty()) used.add(p.md5);
            if (p.percent <= 0 && p.xpointer.isEmpty() && !p.finished) continue;
            Found f = new Found();
            f.progress = p;
            f.book = b;
            try (Epub e = new Epub(new File(b.path))) { f.exact = p.exactIn(e.spine.size()); } catch (IOException ignored) { }
            f.selected = b.readAt == 0 || (p.modified > b.readAt && p.percent > b.percent);
            out.add(f);
        }
        // Progress whose book is gone is kept for when that book is downloaded again.
        List<File> files = new ArrayList<>();
        KoReader.collect(App.books(), 0, files);
        KoReader.collect(new File(App.koreader(), "docsettings"), 0, files);
        KoReader.collect(new File(App.koreader(), "hashdocsettings"), 0, files);
        for (File s : files) {
            if (used.contains(s.getPath())) continue;
            try {
                KoReader.Progress p = KoReader.read(s);
                if ((p.percent <= 0 && !p.finished) || (!p.md5.isEmpty() && !used.add(p.md5))) continue;
                Found f = new Found();
                f.progress = p;
                f.exact = p.fragment() >= 0;
                f.selected = true;
                out.add(f);
            } catch (IOException ignored) { }
        }
        out.sort((x, y) -> (x.book == null) != (y.book == null) ? (x.book == null ? 1 : -1)
                : Long.compare(y.progress.modified, x.progress.modified));
        return out;
    }

    int importAll(List<Found> list) {
        SQLiteDatabase db = getWritableDatabase();
        int n = 0;
        db.beginTransaction();
        try {
            for (Found f : list) {
                if (!f.selected) continue;
                KoReader.Progress p = f.progress;
                if (f.book != null) {
                    apply(db, f.book.path, p.percent, f.exact ? p.fragment() : 0, f.exact ? p.path() : null, p.finished, p.modified);
                } else {
                    db.execSQL("DELETE FROM pending WHERE md5=? AND title=?", new Object[]{p.md5, f.title()});
                    db.execSQL("INSERT INTO pending VALUES(?,?,?,?,?,?,?,?)", new Object[]{p.md5, f.title(), p.authors, p.percent,
                            p.fragment(), f.exact ? p.path() : null, p.finished ? 1 : 0, p.modified});
                }
                n++;
            }
            db.setTransactionSuccessful();
        } finally {
            db.endTransaction();
        }
        return n;
    }

    private static void apply(SQLiteDatabase db, String path, double percent, int spine, String xpath, boolean finished, long when) {
        db.execSQL("UPDATE books SET percent=?, spine=?, offset=-1, xpath=?, finished=?, read_at=? WHERE path=?",
                new Object[]{percent, Math.max(0, spine), xpath, finished ? 1 : 0, when, path});
    }

    private void takePending(File f, String title, String author) {
        SQLiteDatabase db = getWritableDatabase();
        String md5 = "";
        try { md5 = KoReader.partialMd5(f); } catch (IOException ignored) { }
        try (Cursor c = db.rawQuery("SELECT rowid,md5,title,author,percent,spine,xpath,finished,modified FROM pending ORDER BY modified DESC", null)) {
            while (c.moveToNext()) {
                boolean sameFile = !md5.isEmpty() && md5.equals(c.getString(1));
                boolean sameBook = plain(title).equals(plain(c.getString(2))) && !plain(title).isEmpty()
                        && (plain(author).equals(plain(c.getString(3))) || plain(c.getString(3)).isEmpty());
                if (!sameFile && !sameBook) continue;
                // A different edition can have different chapters, so only the percentage is trusted there.
                apply(db, f.getPath(), c.getDouble(4), sameFile ? c.getInt(5) : 0, sameFile ? c.getString(6) : null, c.getInt(7) != 0, c.getLong(8));
                db.execSQL("DELETE FROM pending WHERE rowid=?", new Object[]{c.getLong(0)});
                return;
            }
        }
    }

    static String plain(String s) { return s == null ? "" : s.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]", ""); }
}
