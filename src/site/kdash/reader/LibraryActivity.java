package site.kdash.reader;

import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Home: the book you are in, then what else you are reading, everything, and what is finished. */
public final class LibraryActivity extends Screen {
    private static final String[] TABS = {"Reading", "All", "Finished"};
    private final List<Library.Book> shown = new ArrayList<>();
    private List<Library.Book> books = new ArrayList<>();
    private final TextView[] tabs = new TextView[3];
    private final Runnable reload = this::load;
    private LinearLayout main;
    private FrameLayout top;
    private Ui.Pager list;
    private TextView empty;
    private int tab;
    private boolean scanned, inside; // inside: one book's page is shown

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!App.prefs.getBoolean("ready", false)) { go(SetupActivity.class); finish(); return; }
        main = Ui.column(this);
        main.addView(titleBar("Library", Ui.button(this, "Book club", v -> go(ClubActivity.class)),
                Ui.button(this, "Kavita", v -> go(CatalogActivity.class)),
                Ui.button(this, "\u2026", v -> go(SettingsActivity.class))));
        for (int i = 0; i < 3; i++) { final int t = i; tabs[i] = Ui.button(this, TABS[i], v -> select(t)); }
        main.addView(Ui.buttons(this, tabs));
        main.addView(Ui.rule(this));
        empty = message("");
        main.addView(empty);
        top = new FrameLayout(this);
        main.addView(top);
        list = new Ui.Pager(this, 84);
        main.addView(list, Ui.lp(-1, 0, 1));
        show(main);
        tab = App.prefs.getInt("tab", 0);
    }

    @Override protected void onResume() {
        super.onResume();
        if (list == null) return;
        if (!Environment.isExternalStorageManager()) { go(SetupActivity.class); finish(); return; }
        load();
        App.MAIN.postDelayed(reload, 700); // the book just closed may still be saving its place
        if (!scanned) {
            scanned = true;
            work(() -> App.library.scan(), n -> load(), e -> { });
        }
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        App.MAIN.removeCallbacks(reload);
    }

    @Override protected void onNewIntent(Intent i) { // "Library" was tapped in a book
        super.onNewIntent(i);
        if (list != null) back();
    }

    private void load() {
        work(() -> App.library.all(), l -> { if (!same(l)) { books = l; select(tab); } }, e -> { });
    }

    /** Avoids a pointless e-ink refresh when nothing visible has changed. */
    private boolean same(List<Library.Book> l) {
        if (l.isEmpty() || l.size() != books.size()) return false;
        for (int i = 0; i < l.size(); i++) {
            Library.Book a = l.get(i), b = books.get(i);
            if (!a.path.equals(b.path) || a.finished != b.finished || a.started() != b.started()
                    || !a.title.equals(b.title) || Math.round(a.percent * 100) != Math.round(b.percent * 100)) return false;
        }
        return true;
    }

    private void select(int t) {
        int page = t == tab ? list.page : 0;
        tab = t;
        App.prefs.edit().putInt("tab", t).apply();
        for (int i = 0; i < 3; i++) Ui.selected(tabs[i], i == t);
        shown.clear();
        for (Library.Book b : books)
            if (t == 1 || (t == 0 && b.started() && !b.finished) || (t == 2 && b.finished)) shown.add(b);
        empty.setVisibility(shown.isEmpty() ? View.VISIBLE : View.GONE);
        empty.setText(t == 0 ? "Nothing on the go. Pick a book from All, or let Kavita pick a random one." : t == 1
                ? "No books yet. Get one from Kavita, or copy EPUBs into the Books folder." : "Finished books will be listed here.");
        top.removeAllViews();
        if (t == 0 && !shown.isEmpty()) top.addView(current(shown.remove(0)));
        list.set(new Ui.Pager.Rows() {
            @Override public int count() { return shown.size(); }
            @Override public View row(int i) { return bookRow(shown.get(i)); }
            @Override public void click(int i) { openBook(shown.get(i).path); }
            @Override public void hold(int i) { about(shown.get(i)); }
        }, page);
    }

    private static boolean percents() { return !App.prefs.getBoolean("hidePercent", false); }

    private static String percent(Library.Book b) { return Math.round(b.percent * 100) + "%"; }

    /** The last book you read gets the most room, so carrying on takes no choosing. */
    private View current(Library.Book b) {
        LinearLayout c = Ui.column(this);
        LinearLayout h = Ui.header(this, Ui.cover(this, App.library.cover(b.path), b.title), b.title, b.author);
        h.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 14), Ui.dp(this, 10));
        LinearLayout side = (LinearLayout) h.getChildAt(1);
        if (percents()) {
            LinearLayout r = Ui.row(this);
            r.addView(Ui.bar(this, b.percent), Ui.lp(0, Ui.dp(this, 20), 1));
            TextView p = Ui.line(this, percent(b), 14, false);
            p.setPadding(Ui.dp(this, 8), 0, 0, 0);
            r.addView(p);
            r.setPadding(0, Ui.dp(this, 6), 0, 0);
            side.addView(r);
        }
        TextView go = Ui.button(this, "Continue", v -> openBook(b.path));
        Ui.selected(go, true);
        LinearLayout.LayoutParams p = Ui.lp(-1, Ui.dp(this, 46), 0);
        p.topMargin = Ui.dp(this, 8);
        side.addView(go, p);
        h.setOnClickListener(v -> openBook(b.path));
        h.setOnLongClickListener(v -> { about(b); return true; });
        h.setSoundEffectsEnabled(false);
        c.addView(h);
        c.addView(Ui.rule(this));
        return c;
    }

    private View bookRow(Library.Book b) {
        StringBuilder d = new StringBuilder();
        if (b.finished) d.append("Finished");
        else if (b.started() && percents()) d.append(percent(b));
        if (!b.author.isEmpty()) d.append(d.length() > 0 ? " \u00b7 " : "").append(b.author);
        return Ui.item(this, b.title, d.toString(), Ui.cover(this, App.library.cover(b.path), b.title)); // covers are tiny and already grey
    }

    // ---- one book: opened by a long press

    private void about(Library.Book b) {
        inside = true;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar("About this book", Ui.button(this, "Back", v -> back())));
        c.addView(Ui.rule(this));
        LinearLayout h = Ui.header(this, Ui.cover(this, App.library.cover(b.path), b.title), b.title, b.author,
                b.series.isEmpty() ? "" : b.series + (b.index.isEmpty() ? "" : ", book " + b.index),
                b.finished ? "Finished" : !b.started() ? "Not started" : percents() ? percent(b) + " read" : "Started");
        h.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), 0);
        c.addView(h, Ui.lp(-1, 0, 1));
        add(c, Ui.button(this, b.started() && !b.finished ? "Continue" : "Read", v -> openBook(b.path)));
        add(c, Ui.button(this, b.finished ? "Mark as not finished" : "Mark as finished",
                v -> change((TextView) v, () -> { App.library.setFinished(b.path, !b.finished); return true; })));
        add(c, Ui.button(this, "Add to book club", v -> go(new Intent(this, ClubActivity.class).putExtra("title", b.title).putExtra("author", b.author))));
        if (b.started() || b.finished) add(c, Ui.twice(this, "Forget my place", "Tap again to forget your place",
                v -> change((TextView) v, () -> { App.library.forgetPlace(b.path); return true; })));
        add(c, Ui.twice(this, "Delete from this device", "Tap again to delete the file", v -> change((TextView) v, () -> App.library.delete(b.path))));
        show(c);
    }

    private void add(LinearLayout c, TextView b) { c.addView(b, Ui.spaced(this, -1, Ui.dp(this, 52), 0, 5)); }

    private void change(TextView button, BooleanSupplier job) {
        App.SAVE.execute(() -> {
            boolean ok = job.getAsBoolean();
            App.MAIN.post(() -> {
                if (isDestroyed()) return;
                if (ok) { back(); load(); } else button.setText("That did not work");
            });
        });
    }

    private void back() {
        if (!inside) return;
        inside = false;
        show(main);
    }

    @Override public void onBackPressed() { if (inside) back(); else super.onBackPressed(); }

    @Override void turn(int by) { if (list != null && !inside) list.turn(by); }
}
