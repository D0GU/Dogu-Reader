package site.kdash.reader;

import android.content.Intent;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.text.InputType;
import android.util.Log;
import android.util.LruCache;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.File;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

/** Kavita: categories, lists, search, random books and downloads. */
public final class CatalogActivity extends Screen {
    private static final class Place {
        String url, title, query; // a search has no address until the server's search description is read
        int page;
        boolean loadingMore;
        Opds.Feed feed;
        Place(String url, String title) { this.url = url; this.title = title; }
    }

    private static final Bitmap NONE = Bitmap.createBitmap(1, 1, Bitmap.Config.RGB_565);
    private static final Random DICE = new Random();
    private static List<Opds.Shelf> everything; // all libraries with EPUBs, remembered while the app runs
    private static String everythingAt;
    private final LruCache<String, Bitmap> thumbs = new LruCache<>(200);
    private final Deque<Place> stack = new ArrayDeque<>();
    private final Set<String> offered = new HashSet<>(); // random books already shown
    private Opds opds;
    private String home;
    private Ui.Pager list;
    private ScrollView scroll;
    private EditText query;
    private String searchLink, startSearch;
    private int turnId, luckId;
    private boolean detail; // one book is shown on top of the current list

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        home = App.prefs.getString("catalog", "");
        if (home.isEmpty()) {
            go(new Intent(this, SetupActivity.class).putExtra("only", "kavita"));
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
        note(p.title, p.query == null ? "Loading\u2026" : "Searching\u2026", null);
        String link = searchLink;
        work(() -> {
            if (p.url == null) {
                Opds.Feed f = new Opds.Feed();
                f.search = link;
                p.url = opds.searchUrl(f, p.query);
            }
            return opds.feed(p.url);
        }, f -> {
            if (stack.peek() != p) return;
            p.feed = f;
            if (f.search != null) searchLink = f.search;
            if (startSearch != null && searchLink != null) {
                String q = startSearch;
                startSearch = null;
                stack.clear(); // Back then returns to where the search came from
                search(q);
            } else render(p);
        }, e -> { if (stack.peek() == p) note(p.title, App.message(e), Ui.button(this, "Try again", v -> load(p))); });
    }

    private void note(String title, String text, TextView button) {
        list = null;
        scroll = null;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(title, Ui.button(this, "Back", v -> onBackPressed())));
        c.addView(Ui.rule(this));
        c.addView(message(text));
        if (button != null) c.addView(button, Ui.spaced(this, -1, Ui.dp(this, 52), 0, 6));
        show(c);
    }

    private void render(Place p) {
        detail = false;
        scroll = null;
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
        boolean top = home.equals(p.url);
        if (top || severalSeries(p.feed)) c.addView(Ui.button(this, top ? "Random book" : "Random book from this list", v -> random(p)),
                Ui.spaced(this, -1, Ui.dp(this, 48), 0, 4));
        c.addView(Ui.rule(this));
        if (p.feed.entries.isEmpty()) c.addView(message(p.query == null ? "Nothing here." : "Nothing was found."));
        list = new Ui.Pager(this, 84);
        c.addView(list, Ui.lp(-1, 0, 1));
        show(c);
        Ui.Pager mine = list;
        list.set(new Ui.Pager.Rows() {
            @Override public int count() { return p.feed.entries.size(); }
            @Override public int total() { return p.feed.next == null ? count() : Math.max(count(), p.feed.total); }
            @Override public View row(int i) { return entryRow(p, mine, i); }
            @Override public void click(int i) {
                p.page = mine.page;
                Opds.Entry e = p.feed.entries.get(i);
                if (e.downloadUrl == null && e.openUrl != null) open(new Place(e.openUrl, e.title));
                else details(p.title, e, null);
            }
            @Override public boolean more() { return loadMore(p, mine); }
        }, p.page);
    }

    private static boolean severalSeries(Opds.Feed f) {
        int n = 0;
        for (Opds.Entry e : f.entries) if (e.openUrl != null && Opds.readable(e)) n++;
        return n > 1;
    }

    private View entryRow(Place p, Ui.Pager pager, int i) {
        Opds.Entry e = p.feed.entries.get(i);
        if (i == pager.page * pager.perPage()) loadThumbs(p, pager);
        View pic = null;
        if (e.thumbUrl != null) {
            Bitmap b = thumbs.get(e.thumbUrl);
            pic = b == null ? new View(this) : Ui.cover(this, b == NONE ? null : b, e.title); // empty until it has been fetched
        }
        String d = !e.authors.isEmpty() ? e.authors : e.downloadUrl != null ? e.size : home.equals(p.url) ? "" : e.summary; // the top list only repeats its titles
        if (Downloads.find(this, e) != null) d = "On this device" + (d.isEmpty() ? "" : " \u00b7 " + d);
        return Ui.item(this, e.title, d, pic);
    }

    /** Fetches all covers of the visible page, then draws them in one go. */
    private void loadThumbs(Place p, Ui.Pager pager) {
        int from = pager.page * pager.perPage(), to = Math.min(p.feed.entries.size(), from + pager.perPage());
        List<String> want = new ArrayList<>();
        for (int i = from; i < to; i++) {
            String u = p.feed.entries.get(i).thumbUrl;
            if (u != null && thumbs.get(u) == null && !want.contains(u)) want.add(u);
        }
        if (want.isEmpty()) return;
        int id = ++turnId;
        AtomicInteger left = new AtomicInteger(want.size());
        for (String u : want) App.NET.execute(() -> {
            if (id == turnId) thumbs.put(u, fetch(u, 160));
            if (left.decrementAndGet() == 0) App.MAIN.post(() -> {
                if (!isDestroyed() && id == turnId && list == pager) pager.refresh();
            });
        });
    }

    private Bitmap fetch(String url, int height) {
        try {
            Bitmap b = Library.shrink(opds.get(url, 12 << 20), height);
            return b == null ? NONE : b;
        } catch (IOException | RuntimeException | OutOfMemoryError x) {
            return NONE;
        }
    }

    private boolean loadMore(Place p, Ui.Pager pager) {
        if (p.feed.next == null) return false;
        if (p.loadingMore) return true;
        p.loadingMore = true;
        String next = p.feed.next;
        work(() -> opds.feed(next), f -> {
            p.loadingMore = false;
            p.feed.next = f.entries.isEmpty() || next.equals(f.next) ? null : f.next;
            p.feed.entries.addAll(f.entries);
            if (list == pager) pager.refresh();
        }, e -> {
            p.loadingMore = false;
            pager.failed = true;
            if (list == pager) pager.refresh();
        });
        return true;
    }

    private void search() {
        String q = query.getText().toString().trim();
        if (q.isEmpty()) return;
        hideKeyboard(query);
        search(q);
    }

    private void search(String q) {
        Place p = new Place(null, "\u201c" + q + "\u201d");
        p.query = q;
        open(p);
    }

    // ---- random book: from everything, or from the list on screen

    private void random(Place p) {
        if (list != null) p.page = list.page;
        detail = true;
        int id = ++luckId;
        note("Random book", "Picking a book\u2026", null);
        boolean all = home.equals(p.url);
        Opds.Shelf here = all ? null : Opds.shelf(p.feed);
        long start = System.currentTimeMillis();
        work(() -> {
            List<Opds.Shelf> from = here != null ? Collections.singletonList(here) : everything();
            return opds.random(from, DICE, e -> offered.contains(e.downloadUrl) || Downloads.find(this, e) != null);
        }, e -> {
            if (id != luckId) return;
            Log.i("PalmaReader", "random book took " + (System.currentTimeMillis() - start) + " ms");
            offered.add(e.downloadUrl);
            details("Random book", e, p);
        }, e -> { if (id == luckId) note("Random book", App.message(e), Ui.button(this, "Try again", v -> random(p))); });
    }

    private List<Opds.Shelf> everything() throws IOException {
        synchronized (CatalogActivity.class) {
            if (everything == null || !home.equals(everythingAt)) {
                everything = opds.shelves();
                everythingAt = home;
            }
            return everything;
        }
    }

    // ---- one book

    /** {@code luck} is the list a random book came from, or null. */
    private void details(String title, Opds.Entry e, Place luck) {
        detail = true;
        list = null;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(title, Ui.button(this, "Back", v -> onBackPressed())));
        c.addView(Ui.rule(this));
        LinearLayout inner = Ui.column(this);
        inner.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14));
        FrameLayout cover = new FrameLayout(this);
        inner.addView(Ui.header(this, cover, e.title, e.authors, e.volumes > 1 ? "First of " + e.volumes + " books" : "", e.size));
        if (!e.summary.isEmpty()) {
            TextView s = Ui.text(this, e.summary, 17, false);
            s.setLineSpacing(0, 1.15f);
            s.setPadding(0, Ui.dp(this, 14), 0, 0);
            inner.addView(s);
        }
        scroll = new ScrollView(this);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.addView(inner);
        c.addView(scroll, Ui.lp(-1, 0, 1));
        c.addView(Ui.rule(this));
        if (e.downloadUrl == null) {
            c.addView(message(e.otherType == null ? "There is nothing to download here." : "This one is not an EPUB, so it can't be opened here."));
        } else {
            TextView b = Ui.button(this, "", null);
            c.addView(b, Ui.spaced(this, -1, Ui.dp(this, 56), 0, 6));
            Runnable[] draw = new Runnable[1];
            draw[0] = () -> {
                File have = Downloads.find(this, e);
                Downloads.Job job = Downloads.job(e);
                boolean busy = have == null && job != null && job.error == null;
                b.setText(have != null ? "Read" : job == null ? "Download" : busy ? "Downloading\u2026 " + (job.percent > 0 ? job.percent + "%" : "")
                        : "Try again: " + job.error);
                Ui.selected(b, !busy);
                b.setOnClickListener(busy ? null : v -> {
                    File now = Downloads.find(this, e);
                    if (now != null) openBook(now.getPath());
                    else { Downloads.start(this, opds, e, draw[0]); draw[0].run(); }
                });
            };
            if (Downloads.job(e) != null) Downloads.job(e).changed = draw[0];
            draw[0].run();
        }
        TextView club = Ui.button(this, "Add to book club", v ->
                go(new Intent(this, ClubActivity.class).putExtra("title", e.title).putExtra("author", e.authors)));
        if (luck == null) c.addView(club, Ui.spaced(this, -1, Ui.dp(this, 48), 0, 6));
        else c.addView(Ui.buttons(this, Ui.button(this, "Another one", v -> random(luck)), club));
        show(c);
        bigCover(e, cover);
    }

    private void bigCover(Opds.Entry e, FrameLayout holder) {
        FrameLayout.LayoutParams fill = new FrameLayout.LayoutParams(-1, -1);
        if (e.thumbUrl == null) { holder.addView(Ui.cover(this, null, e.title), fill); return; }
        String key = "big " + e.thumbUrl;
        Bitmap known = thumbs.get(key);
        if (known != null) { holder.addView(Ui.cover(this, known == NONE ? null : known, e.title), fill); return; }
        App.NET.execute(() -> {
            Bitmap b = fetch(e.thumbUrl, 280);
            thumbs.put(key, b);
            App.MAIN.post(() -> { if (!isDestroyed()) holder.addView(Ui.cover(this, b == NONE ? null : b, e.title), fill); });
        });
    }

    @Override public void onBackPressed() {
        luckId++;
        if (!detail) stack.poll();
        Place p = stack.peek();
        if (p == null) finish();
        else if (p.feed == null) load(p);
        else render(p);
    }

    @Override void turn(int by) {
        if (list != null) list.turn(by);
        else if (scroll != null) scroll.scrollBy(0, by * scroll.getHeight() * 9 / 10);
    }
}
