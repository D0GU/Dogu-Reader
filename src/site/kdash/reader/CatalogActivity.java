package site.kdash.reader;

import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.text.InputType;
import android.util.LruCache;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

/** Kavita: categories, lists, search and downloads. */
public final class CatalogActivity extends Screen {
    private static final class Place {
        String url, title;
        int page;
        Opds.Feed feed;
        Place(String url, String title) { this.url = url; this.title = title; }
    }

    private static final Bitmap NONE = Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565);
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(200);
    private final Deque<Place> stack = new ArrayDeque<>();
    private Opds opds;
    private String home;
    private Ui.Pager list;
    private EditText query;
    private String searchLink, startSearch;
    private int turnId;
    private boolean loadingMore, detail;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        home = App.prefs.getString("catalog", "");
        if (home.isEmpty()) {
            startActivity(new Intent(this, SetupActivity.class).putExtra("only", "kavita"));
            finish();
            return;
        }
        opds = App.catalog();
        startSearch = getIntent().getStringExtra("search");
        open(new Place(home, "Kavita"));
    }

    private void open(Place p) {
        stack.push(p);
        load(p);
    }

    private void load(Place p) {
        detail = false;
        note(p.title, "Loading\u2026", null);
        work(() -> opds.feed(p.url), f -> {
            if (stack.peek() != p) return;
            p.feed = f;
            if (f.search != null) searchLink = f.search;
            render(p);
            if (startSearch != null && searchLink != null) { String q = startSearch; startSearch = null; search(q); }
        }, e -> { if (stack.peek() == p) note(p.title, App.message(e), Ui.button(this, "Try again", v -> load(p))); });
    }

    private void note(String title, String text, TextView button) {
        list = null;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(title, Ui.button(this, "Back", v -> onBackPressed())));
        c.addView(Ui.rule(this));
        c.addView(message(text));
        if (button != null) c.addView(button, Ui.spaced(this, -1, Ui.dp(this, 52), 0, 6));
        show(c);
    }

    private void render(Place p) {
        detail = false;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(p.title, Ui.button(this, "Back", v -> onBackPressed())));
        if (searchLink != null) {
            LinearLayout r = Ui.row(this);
            query = Ui.input(this, "Search Kavita", InputType.TYPE_CLASS_TEXT);
            query.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
            query.setOnEditorActionListener((v, a, e) -> { search(); return true; });
            r.addView(query, Ui.spaced(this, 0, Ui.dp(this, 48), 1, 4));
            r.addView(Ui.button(this, "Search", v -> search()), Ui.spaced(this, -2, Ui.dp(this, 48), 0, 4));
            c.addView(r);
        }
        c.addView(Ui.rule(this));
        if (p.feed.entries.isEmpty()) c.addView(message("Nothing here."));
        list = new Ui.Pager(this, 84);
        c.addView(list, Ui.lp(-1, 0, 1));
        show(c);
        Ui.Pager mine = list;
        list.set(new Ui.Pager.Rows() {
            @Override public int count() { return p.feed.entries.size(); }
            @Override public View row(int i) { return entryRow(p, mine, i); }
            @Override public void click(int i) {
                p.page = mine.page;
                Opds.Entry e = p.feed.entries.get(i);
                if (e.downloadUrl != null) details(p, e);
                else if (e.openUrl != null) open(new Place(e.openUrl, e.title));
                else details(p, e);
            }
            @Override public boolean more() { return loadMore(p, mine); }
        }, p.page);
    }

    private View entryRow(Place p, Ui.Pager pager, int i) {
        Opds.Entry e = p.feed.entries.get(i);
        ImageView pic = null;
        if (e.thumbUrl != null) {
            pic = Ui.image(this);
            Bitmap b = thumbs.get(e.thumbUrl);
            if (b != null && b != NONE) pic.setImageBitmap(b);
        }
        if (i == pager.page * pager.perPage()) loadThumbs(p, pager);
        String d = !e.authors.isEmpty() ? e.authors : e.downloadUrl == null ? e.summary : "";
        if (e.downloadUrl != null && target(e).exists()) d = "On this device" + (d.isEmpty() ? "" : " \u00b7 " + d);
        return Ui.item(this, e.title, d, pic);
    }

    /** Fetches all covers of the visible page, then draws them in one go. */
    private void loadThumbs(Place p, Ui.Pager pager) {
        int from = pager.page * pager.perPage(), to = Math.min(p.feed.entries.size(), from + pager.perPage());
        List<String> want = new ArrayList<>();
        for (int i = from; i < to; i++) {
            String u = p.feed.entries.get(i).thumbUrl;
            if (u != null && thumbs.get(u) == null) want.add(u);
        }
        if (want.isEmpty()) return;
        int id = ++turnId;
        AtomicInteger left = new AtomicInteger(want.size());
        for (String u : want) App.IO.execute(() -> {
            Bitmap b = null;
            if (id == turnId) try { b = Library.shrink(opds.get(u, 12 << 20)); thumbs.put(u, b == null ? NONE : b); }
            catch (IOException | RuntimeException | OutOfMemoryError x) { thumbs.put(u, NONE); }
            if (left.decrementAndGet() == 0) App.MAIN.post(() -> {
                if (!isDestroyed() && id == turnId && list == pager) pager.refresh();
            });
        });
    }

    private boolean loadMore(Place p, Ui.Pager pager) {
        if (p.feed.next == null) return false;
        if (loadingMore) return true;
        loadingMore = true;
        String next = p.feed.next;
        work(() -> opds.feed(next), f -> {
            loadingMore = false;
            p.feed.next = f.entries.isEmpty() || next.equals(f.next) ? null : f.next;
            p.feed.entries.addAll(f.entries);
            if (list == pager) pager.refresh();
        }, e -> { loadingMore = false; p.feed.next = null; });
        return true;
    }

    private void search() {
        String q = query.getText().toString().trim();
        if (q.isEmpty()) return;
        hideKeyboard(query);
        search(q);
    }

    private void search(String q) {
        Opds.Feed f = new Opds.Feed();
        f.search = searchLink;
        note("Search", "Searching\u2026", null);
        Place now = stack.peek();
        work(() -> opds.searchUrl(f, q), u -> { if (stack.peek() == now) open(new Place(u, "\u201c" + q + "\u201d")); },
                e -> note("Search", App.message(e), null));
    }

    /** Where a download is saved: Kavita's own file name, made safe. */
    private static File target(Opds.Entry e) {
        String last = Uri.parse(e.downloadUrl).getLastPathSegment();
        String n = (last == null ? e.title : last).replaceAll("(?i)\\.epub$", "").replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceFirst("^\\.+", "").trim();
        if (n.length() > 90) n = n.substring(0, 90).trim();
        return new File(App.books(), (n.isEmpty() ? "book" : n) + ".epub");
    }

    private void details(Place p, Opds.Entry e) {
        detail = true;
        list = null;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(p.title, Ui.button(this, "Back", v -> onBackPressed())));
        c.addView(Ui.rule(this));
        LinearLayout inner = Ui.column(this);
        inner.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12));
        inner.addView(Ui.text(this, e.title, 22, true));
        inner.addView(Ui.text(this, e.authors, 16, false));
        TextView s = Ui.text(this, "\n" + e.summary, 16, false);
        s.setMaxLines(18);
        s.setEllipsize(android.text.TextUtils.TruncateAt.END);
        inner.addView(s);
        c.addView(inner, Ui.lp(-1, 0, 1));
        if (e.downloadUrl == null) {
            c.addView(message(e.otherType == null ? "There is nothing to download here." : "This one is not an EPUB, so it can't be opened here."));
        } else {
            File to = target(e);
            TextView b = Ui.button(this, to.exists() ? "Read" : "Download", null);
            b.setOnClickListener(v -> { if (to.exists()) openBook(to.getPath()); else download(e, to, b); });
            c.addView(b, Ui.spaced(this, -1, Ui.dp(this, 56), 0, 8));
        }
        // Kavita marks reading progress with a symbol and repeats the name of one-book series.
        String title = e.title.replaceFirst("^[^\\p{L}\\p{N}]+\\s", "").replaceFirst("^(.+) - \\1$", "$1");
        c.addView(Ui.button(this, "Add to book club", v -> {
            startActivity(new Intent(this, ClubActivity.class).putExtra("title", title).putExtra("author", e.authors));
            overridePendingTransition(0, 0);
        }), Ui.spaced(this, -1, Ui.dp(this, 48), 0, 8));
        show(c);
    }

    private void download(Opds.Entry e, File to, TextView b) {
        b.setEnabled(false);
        b.setText("Downloading\u2026");
        int[] shown = {0};
        work(() -> {
            App.books().mkdirs();
            opds.download(e.downloadUrl, to, pc -> {
                if (pc < shown[0] + 25) return; // a few updates are enough on e-ink
                shown[0] = (int) pc;
                App.MAIN.post(() -> b.setText("Downloading\u2026 " + shown[0] + "%"));
            });
            return App.library.add(to);
        }, x -> { b.setEnabled(true); b.setText("Read"); }, x -> { b.setEnabled(true); b.setText("Try again: " + App.message(x)); });
    }

    @Override public void onBackPressed() {
        if (detail && stack.peek() != null) { render(stack.peek()); return; }
        stack.poll();
        Place p = stack.peek();
        if (p == null) finish();
        else if (p.feed == null) load(p);
        else render(p);
    }

    @Override void turn(int by) { if (list != null) list.turn(by); }
}
