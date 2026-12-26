package site.kdash.reader;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.time.YearMonth;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Book club: one standalone book for each month. Opened with a "title", it asks which month that book should take.
 */
public final class ClubActivity extends Screen {
    private final List<YearMonth> months = new ArrayList<>();
    private Map<String, Library.Pick> picks;
    private List<Library.Book> books;
    private Ui.Pager list;
    private String addTitle, addAuthor;
    private boolean inside;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        addTitle = getIntent().getStringExtra("title");
        addAuthor = getIntent().getStringExtra("author");
    }

    @Override protected void onResume() {
        super.onResume();
        if (!inside) load();
    }

    private void load() {
        work(() -> { books = App.library.all(); return App.library.club(); }, p -> { picks = p; calendar(); }, e -> show(message(App.message(e))));
    }

    static String name(YearMonth m) {
        return m.getMonth().getDisplayName(TextStyle.FULL, Locale.getDefault()) + " " + m.getYear();
    }

    private Library.Book onDevice(Library.Pick p) {
        for (Library.Book b : books) if (Library.sameTitle(b.title, p.title)) return b;
        return null;
    }

    private void calendar() {
        inside = false;
        YearMonth now = YearMonth.now(), from = now;
        for (String k : picks.keySet()) if (YearMonth.parse(k).isBefore(from)) from = YearMonth.parse(k);
        months.clear();
        for (YearMonth m = from; !m.isAfter(now.plusMonths(12)); m = m.plusMonths(1)) months.add(m);
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(addTitle == null ? "Book club" : "Which month?", Ui.button(this, addTitle == null ? "Library" : "Cancel", v -> finish())));
        if (addTitle != null) {
            TextView t = message("\u201c" + addTitle + "\u201d");
            t.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
            c.addView(t);
        }
        c.addView(Ui.rule(this));
        list = new Ui.Pager(this, 84);
        c.addView(list, Ui.lp(-1, 0, 1));
        show(c);
        Ui.Pager mine = list;
        Ui.Pager.Rows rows = new Ui.Pager.Rows() {
            @Override public int count() { return months.size(); }
            @Override public View row(int i) { return monthRow(months.get(i), months.get(i).equals(now)); }
            @Override public void click(int i) {
                YearMonth m = months.get(i);
                if (addTitle != null) put(m, addTitle, addAuthor, true);
                else if (picks.containsKey(m.toString())) details(m);
                else choose(m);
            }
        };
        mine.post(() -> mine.set(rows, Math.max(0, months.indexOf(now)) / mine.perPage()));
    }

    private View monthRow(YearMonth m, boolean now) {
        Library.Pick p = picks.get(m.toString());
        Library.Book b = p == null ? null : onDevice(p);
        Bitmap cover = b == null ? null : App.library.cover(b.path);
        View pic = Ui.cover(this, cover, p == null ? "" : p.title);
        String when = (now ? "\u25b8 " : "") + name(m);
        if (p == null) return Ui.item(this, "\u2014", when + " \u00b7 tap to choose", pic);
        return Ui.item(this, p.title, when + " \u00b7 " + (b == null ? p.author : b.finished ? "Finished \u2713" : b.started() ? "Reading" : "On this device"), pic);
    }

    private void details(YearMonth m) {
        inside = true;
        list = null;
        Library.Pick p = picks.get(m.toString());
        Library.Book b = onDevice(p);
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(name(m), Ui.button(this, "Back", v -> calendar())));
        c.addView(Ui.rule(this));
        LinearLayout t = Ui.column(this);
        t.setPadding(Ui.dp(this, 16), Ui.dp(this, 16), Ui.dp(this, 16), 0);
        t.addView(Ui.header(this, Ui.cover(this, b == null ? null : App.library.cover(b.path), p.title), p.title, p.author,
                b == null ? "Not on this device yet" : b.finished ? "Finished" : b.started() ? "You are reading this" : "On this device"));
        c.addView(t, Ui.lp(-1, 0, 1));
        add(c, b != null ? "Read" : "Get it from Kavita", v -> {
            inside = false;
            if (b != null) openBook(b.path);
            else {
                go(new Intent(this, CatalogActivity.class).putExtra("search", p.title));
            }
        });
        add(c, "Surprise me with another", v -> surprise(m, (TextView) v));
        add(c, "Choose another myself", v -> choose(m));
        add(c, "Leave this month empty", v -> work(() -> { App.library.clubSet(m.toString(), null, null); return 0; }, x -> load(), e -> { }));
        show(c);
    }

    private void surprise(YearMonth m, TextView b) {
        work(() -> App.library.clubSurprise(m.toString()), ok -> { if (ok) reload(m); else b.setText("No spare books left"); }, e -> { });
    }

    private void reload(YearMonth m) {
        work(() -> App.library.club(), p -> { picks = p; details(m); }, e -> { });
    }

    private void add(LinearLayout c, String label, View.OnClickListener l) {
        c.addView(Ui.button(this, label, l), Ui.spaced(this, -1, Ui.dp(this, 54), 0, 6));
    }

    /** Standalone, unfinished books on the device. Series stay out of the book club. */
    private void choose(YearMonth m) {
        inside = true;
        List<Library.Book> ones = new ArrayList<>();
        for (Library.Book b : books) if (b.series.isEmpty() && !b.finished) ones.add(b);
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(name(m), Ui.button(this, "Back", v -> calendar())));
        TextView t = message("Books on this device that aren't part of a series. To use one from Kavita, open it there and tap Book club.");
        t.setTextSize(15);
        t.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), Ui.dp(this, 8));
        c.addView(t);
        add(c, "Surprise me", v -> surprise(m, (TextView) v));
        c.addView(Ui.rule(this));
        list = new Ui.Pager(this, 72);
        c.addView(list, Ui.lp(-1, 0, 1));
        show(c);
        list.set(new Ui.Pager.Rows() {
            @Override public int count() { return ones.size(); }
            @Override public View row(int i) { return Ui.item(ClubActivity.this, ones.get(i).title, ones.get(i).author, null); }
            @Override public void click(int i) { put(m, ones.get(i).title, ones.get(i).author, false); }
        }, 0);
    }

    private void put(YearMonth m, String title, String author, boolean close) {
        work(() -> { App.library.clubSet(m.toString(), title, author); return 0; }, x -> { if (close) finish(); else load(); }, e -> { });
    }

    @Override public void onBackPressed() { if (inside) calendar(); else finish(); }

    @Override void turn(int by) { if (list != null) list.turn(by); }
}
