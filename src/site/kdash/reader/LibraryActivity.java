package site.kdash.reader;

import android.graphics.Bitmap;
import android.os.Bundle;
import android.os.Environment;
import android.view.View;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Home: what you are reading, everything else, and what is finished. */
public final class LibraryActivity extends Screen {
    private static final String[] TABS = {"Reading", "All", "Finished"};
    private final List<Library.Book> shown = new ArrayList<>();
    private List<Library.Book> books = new ArrayList<>();
    private final TextView[] tabs = new TextView[3];
    private Ui.Pager list;
    private TextView empty;
    private int tab;
    private boolean scanned;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        if (!App.prefs.getBoolean("ready", false)) { go(SetupActivity.class); finish(); return; }
        LinearLayout c = Ui.column(this);
        c.addView(titleBar("Library", Ui.button(this, "Book club", v -> go(ClubActivity.class)),
                Ui.button(this, "Kavita", v -> go(CatalogActivity.class)),
                Ui.button(this, "\u2026", v -> go(SettingsActivity.class))));
        for (int i = 0; i < 3; i++) { final int t = i; tabs[i] = Ui.button(this, TABS[i], v -> select(t)); }
        c.addView(Ui.buttons(this, tabs));
        c.addView(Ui.rule(this));
        empty = message("");
        c.addView(empty);
        list = new Ui.Pager(this, 84);
        c.addView(list, Ui.lp(-1, 0, 1));
        show(c);
        tab = App.prefs.getInt("tab", 0);
    }

    @Override protected void onResume() {
        super.onResume();
        if (list == null) return;
        if (!Environment.isExternalStorageManager()) { go(SetupActivity.class); finish(); return; }
        load();
        if (!scanned) {
            scanned = true;
            work(() -> App.library.scan(), n -> load(), e -> { });
        }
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
                    || !a.title.equals(b.title) || (int) (a.percent * 100) != (int) (b.percent * 100)) return false;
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
        empty.setText(t == 0 ? "Nothing on the go. Pick a book from All or Kavita." : t == 1
                ? "No books yet. Get one from Kavita, or copy EPUBs into the Books folder." : "Finished books will be listed here.");
        list.set(new Ui.Pager.Rows() {
            @Override public int count() { return shown.size(); }
            @Override public View row(int i) { return bookRow(shown.get(i)); }
            @Override public void click(int i) { openBook(shown.get(i).path); }
        }, page);
    }

    private View bookRow(Library.Book b) {
        ImageView pic = Ui.image(this);
        Bitmap cover = App.library.cover(b.path); // tiny and already grey, so quick to read
        if (cover != null) pic.setImageBitmap(cover); else pic.setBackground(Ui.box(this, false));
        StringBuilder d = new StringBuilder();
        if (b.finished) d.append("Finished");
        else if (b.started() && !App.prefs.getBoolean("hidePercent", false)) d.append(String.format(Locale.ROOT, "%d%%", Math.round(b.percent * 100)));
        if (!b.author.isEmpty()) d.append(d.length() > 0 ? " \u00b7 " : "").append(b.author);
        return Ui.item(this, b.title, d.toString(), pic);
    }

    @Override void turn(int by) { if (list != null) list.turn(by); }
}
