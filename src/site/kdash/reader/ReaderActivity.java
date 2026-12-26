package site.kdash.reader;

import android.annotation.SuppressLint;
import android.graphics.Color;
import android.net.Uri;
import android.os.BatteryManager;
import android.os.Bundle;
import android.os.SystemClock;
import android.text.InputType;
import android.text.format.DateFormat;
import android.util.Log;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.json.JSONException;
import org.json.JSONObject;

/**
 * The reading screen. Two web views: one shows the current chapter, the other quietly prepares the next.
 * The book's own scripts never run, and nothing in a book can reach the network.
 */
@SuppressLint("ClickableViewAccessibility")
public final class ReaderActivity extends Screen {
    private static final String HOST = "book.invalid", BASE = "https://" + HOST + "/";
    private static final String POLICY = "default-src 'none'; img-src " + BASE + " data:; font-src " + BASE
            + " data:; style-src " + BASE + " 'unsafe-inline'";

    private final class Pane {
        final WebView web;
        int spine = -1, page, pages, load;
        boolean ready;
        String options;
        Pane() { web = makeWeb(this); }
    }

    private Pane cur, next;
    private Epub epub;
    private Library.Book book;
    private Style style;
    private String[] fontFiles = new String[4];
    private String script;
    private FrameLayout pages;
    private TextView footer;
    private View touch, overlay;
    private Ui.Pager overlayList;
    private ScrollView overlayScroll;
    private final Deque<int[]> history = new ArrayDeque<>(); // {chapter, offset, percent} before each jump
    private int offset, pin = -1, loads, turns, sinceClean, searchId; // pin: the place to hold while settings change
    private boolean moving, dirty, gone; // dirty: settings changed while a chapter was loading
    private int queued, sinceJump; // queued: page turns pressed while busy, forward counted up and back counted down
    private static long lastCrash;
    private double bodySize; // the publisher's paragraph size, once a chapter with enough text has shown it
    private long pressedAt;
    private final Runnable settle = this::settled, relayout = this::relayoutNow;

    // ---- opening

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        String path = getIntent().getStringExtra("path");
        style = App.style();
        TextView wait = message("Opening\u2026");
        frame.addView(wait, new FrameLayout.LayoutParams(-1, -1));
        work(() -> {
            style.font = Fonts.existing(style.font);
            fontFiles = Fonts.sources(style.font);
            try (InputStream in = getAssets().open("reader.js")) { script = new String(Xml.readAll(in), StandardCharsets.UTF_8); }
            book = App.library.get(path);
            if (book == null) book = App.library.add(new File(path));
            return new Epub(new File(path));
        }, e -> { epub = e; build(); }, e -> {
            LinearLayout c = Ui.column(this);
            c.addView(message("This book can't be opened.\n\n" + App.message(e)), Ui.lp(-1, 0, 1));
            c.addView(Ui.button(this, "Library", v -> goLibrary()), Ui.spaced(this, -1, Ui.dp(this, 52), 0, 8));
            show(c);
        });
    }

    private void build() {
        frame.removeAllViews();
        pages = new FrameLayout(this);
        frame.addView(pages, new FrameLayout.LayoutParams(-1, -1));
        cur = new Pane();
        next = new Pane();
        cur.web.bringToFront(); // the prepared chapter must stay underneath
        footer = Ui.line(this, "", 13, false);
        footer.setGravity(Gravity.CENTER);
        frame.addView(footer, new FrameLayout.LayoutParams(-1, Ui.dp(this, 22), Gravity.BOTTOM));
        touch = new View(this);
        listen(touch);
        frame.addView(touch, new FrameLayout.LayoutParams(-1, -1));
        margins();
        pages.addOnLayoutChangeListener((v, l, t, r, bo, ol, ot, or, ob) -> {
            if (cur.spine >= 0 && (r - l != or - ol || bo - t != ob - ot)) restyle(false);
        });
        frame.post(this::openAtSavedPlace);
    }

    /** Page size in the browser's own units. */
    private int css(int px) { return (int) (px / getResources().getDisplayMetrics().density); }

    private void openAtSavedPlace() {
        int spine = Math.max(0, Math.min(epub.spine.size() - 1, book.spine));
        if (book.offset >= 0) open(spine, "offset", book.offset);
        else if (book.xpath != null) open(spine, "path", book.xpath);
        else if (book.percent > 0) goPercent(book.percent);
        else open(0, null, null);
    }

    private void goPercent(double p) {
        double[] at = epub.locate(p);
        open((int) at[0], "fraction", at[1]);
    }

    @SuppressLint("SetJavaScriptEnabled")
    private WebView makeWeb(Pane pane) {
        WebView w = new WebView(this);
        WebSettings s = w.getSettings();
        s.setJavaScriptEnabled(true); // for our page engine only: the policy header stops the book's own scripts
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setDomStorageEnabled(false);
        s.setCacheMode(WebSettings.LOAD_NO_CACHE);
        s.setTextZoom(style.size);
        w.setBackgroundColor(Color.WHITE);
        w.setOverScrollMode(View.OVER_SCROLL_NEVER);
        w.setVerticalScrollBarEnabled(false);
        w.setHorizontalScrollBarEnabled(false);
        w.setFocusable(false);
        w.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) { return serve(r.getUrl()); }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return true; }
            @Override public void onPageFinished(WebView v, String url) {
                if (!String.valueOf(pane.load).equals(Uri.parse(url).getQueryParameter("load"))) return;
                int id = pane.load;
                v.evaluateJavascript(script + "\nPR.open(" + pane.options + ");", x -> poll(pane, id));
            }
            @Override public boolean onRenderProcessGone(WebView v, android.webkit.RenderProcessGoneDetail d) {
                if (gone) return true; // both views share one process
                gone = true;
                boolean again = SystemClock.uptimeMillis() - lastCrash < 20000;
                lastCrash = SystemClock.uptimeMillis();
                Log.w("PalmaReader", "page process ended, crashed: " + d.didCrash());
                App.MAIN.post(() -> { if (again) finish(); else recreate(); }); // reopens at the saved place
                return true;
            }
        });
        pages.addView(w, new FrameLayout.LayoutParams(-1, -1));
        return w;
    }

    /** Runs on a WebView thread. Answers every request itself, so a book cannot load anything from outside. */
    private WebResourceResponse serve(Uri u) {
        Map<String, String> headers = new HashMap<>();
        headers.put("Content-Security-Policy", POLICY);
        headers.put("Cache-Control", "no-store");
        try {
            if (!HOST.equals(u.getHost())) throw new IOException("blocked");
            String path = u.getPath().substring(1);
            if (path.startsWith("__font/")) {
                int i = (path.contains("italic") ? 2 : 0) + (path.endsWith("700") ? 1 : 0);
                if (fontFiles[i] == null) throw new IOException("no such font");
                return new WebResourceResponse("font/ttf", null, 200, "OK", headers, Fonts.open(getAssets(), fontFiles[i]));
            }
            byte[] data = epub.read(path);
            if (u.getQueryParameter("load") != null) {
                boolean[] has = new boolean[4];
                for (int i = 0; i < 4; i++) has[i] = fontFiles[i] != null;
                Html.Page p = Html.prepare(data, "<style>" + style.fontFaces(has) + "html{visibility:hidden}</style>");
                return new WebResourceResponse(p.mime(), "utf-8", 200, "OK", headers,
                        new ByteArrayInputStream(p.text.getBytes(StandardCharsets.UTF_8)));
            }
            String type = epub.type(path);
            return new WebResourceResponse(type, type.startsWith("text/") ? "utf-8" : null, 200, "OK", headers, new ByteArrayInputStream(data));
        } catch (IOException | RuntimeException e) {
            if (u.getQueryParameter("load") != null) return new WebResourceResponse("text/html", "utf-8", 200, "OK", headers, new ByteArrayInputStream(
                    "<!DOCTYPE html><html><head></head><body><p>This chapter is missing from the book's file.</p></body></html>".getBytes(StandardCharsets.UTF_8)));
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", headers, new ByteArrayInputStream(new byte[0]));
        }
    }

    // ---- moving around

    private void open(int spine, String kind, Object value) {
        moving = true;
        pin = -1;
        next.spine = -1;
        load(cur, spine, kind, value);
    }

    private void load(Pane p, int spine, String kind, Object value) {
        JSONObject o = new JSONObject();
        try {
            o.put("css", style.css()).put("bold", style.boldStarts).put("even", true).put("body", bodySize).put("w", css(pages.getWidth())).put("h", css(pages.getHeight()));
            if (kind != null) o.put(kind, value);
        } catch (JSONException e) { throw new IllegalStateException(e); }
        p.spine = spine;
        p.ready = false;
        p.options = o.toString();
        p.load = ++loads;
        p.web.loadUrl(BASE + Uri.encode(epub.spine.get(spine), "/") + "?load=" + p.load);
        int id = p.load;
        App.MAIN.postDelayed(() -> { // a chapter that never answers must not lock the book
            if (isDestroyed() || p.load != id || p.ready) return;
            Log.w("PalmaReader", "chapter " + spine + " did not load in time");
            p.ready = true;
            p.page = 0;
            p.pages = 1;
            p.web.evaluateJavascript("document.documentElement.style.visibility='visible'", null);
            if (p == cur) arrived();
        }, 12000);
    }

    private void poll(Pane p, int id) {
        p.web.evaluateJavascript("PR.ready()", r -> {
            if (isDestroyed() || p.load != id) return;
            if (r == null || r.equals("null")) { App.MAIN.postDelayed(() -> { if (!isDestroyed() && p.load == id) poll(p, id); }, 15); return; }
            p.ready = true;
            if (p.options.contains("\"path\":")) Log.i("PalmaReader", "KOReader place: " + (r.contains("\"exact\":true") ? "exact" : "approximate"));
            position(p, r);
            if (p == cur) arrived();
        });
    }

    private boolean position(Pane p, String json) {
        try {
            JSONObject o = new JSONObject(json);
            p.page = o.getInt("page");
            p.pages = o.getInt("pages");
            if (o.optDouble("body", 0) > 0) bodySize = o.getDouble("body");
            return true;
        } catch (JSONException e) {
            return false;
        }
    }

    /** A new page of the current chapter is on screen. */
    private void arrived() {
        moving = false;
        if (queued != 0) { int q = Integer.signum(queued); queued -= q; App.MAIN.post(() -> step(q, null)); }
        if (dirty) { dirty = false; App.MAIN.post(() -> { if (!isDestroyed()) restyle(true); }); }
        footer();
        if (pressedAt > 0) {
            Log.i("PalmaReader", "turn took " + (SystemClock.uptimeMillis() - pressedAt) + " ms");
            pressedAt = 0;
        }
        int every = App.prefs.getInt("cleanEvery", 12);
        if (every > 0 && ++sinceClean >= every) {
            sinceClean = 0;
            App.MAIN.postDelayed(() -> { if (!isDestroyed()) Eink.clean(frame); }, 60);
        }
        App.MAIN.removeCallbacks(settle);
        App.MAIN.postDelayed(settle, 350);
    }

    /** Once you have stopped turning: save the place, then get the next chapter ready. */
    private void settled() {
        if (isDestroyed() || !cur.ready) return;
        savePlace();
        int n = cur.spine + 1;
        if (n < epub.spine.size() && next.spine != n) load(next, n, null, null);
    }

    private void savePlace() {
        if (cur == null || !cur.ready) return;
        int spine = cur.spine;
        double percent = epub.percentAt(spine, cur.pages < 2 ? 0 : cur.page / (double) cur.pages);
        cur.web.evaluateJavascript("PR.where()", r -> {
            try {
                offset = new JSONObject(r).getInt("offset");
                int at = offset;
                App.SAVE.execute(() -> App.library.savePosition(book.path, spine, at, percent));
            } catch (JSONException | NullPointerException ignored) { }
        });
    }

    @Override void turn(int by) {
        if (overlay != null) {
            if (overlayList != null) overlayList.turn(by);
            else if (overlayScroll != null) {
                if (overlayScroll.canScrollVertically(by)) overlayScroll.scrollBy(0, by * overlayScroll.getHeight() * 9 / 10);
                else closeOverlay();
            }
            return;
        }
        step(by, null);
    }

    /** One round trip to the page: follow the link under a tap, or turn. */
    private void step(int by, float[] tap) {
        if (epub == null || cur == null || isDestroyed()) return;
        if (moving || !cur.ready) { if (tap == null || by != 0) queued = Math.max(-5, Math.min(5, queued + by)); return; }
        moving = true;
        pressedAt = SystemClock.uptimeMillis();
        String go = by > 0 ? "PR.next()" : by < 0 ? "PR.prev()" : "null";
        String js = tap == null ? go : "(function(){var l=PR.link(" + tap[0] + "," + tap[1] + ");return l?{link:l}:" + go + "})()";
        cur.web.evaluateJavascript(js, r -> {
            if (isDestroyed()) return;
            if (r != null && r.startsWith("{\"link\"")) {
                moving = false;
                pressedAt = 0;
                try { follow(new JSONObject(r).getString("link")); } catch (JSONException ignored) { }
            } else if (by == 0) {
                moving = false;
                pressedAt = 0;
                menu();
            } else if (r != null && position(cur, r)) {
                pin = -1;
                turns += by > 0 ? 1 : 0;
                sinceJump++;
                arrived();
            } else chapter(by);
        });
    }

    private void chapter(int by) {
        int to = cur.spine + by;
        if (to < 0) { moving = false; queued = 0; return; }
        if (to >= epub.spine.size()) { moving = false; queued = 0; theEnd(); return; }
        sinceJump++;
        turns += by > 0 ? 1 : 0;
        if (by > 0 && next.spine == to && next.ready) {
            Pane old = cur;
            cur = next;
            next = old;
            pin = -1;
            next.spine = -1;
            next.ready = false;
            cur.web.bringToFront();
            arrived();
        } else open(to, by < 0 ? "last" : null, true);
    }

    private void jump(int spine, String kind, Object value) {
        remember();
        open(spine, kind, value);
    }

    private void remember() {
        history.push(new int[]{cur.spine, offset, (int) Math.round(100 * epub.percentAt(cur.spine, cur.page / (double) Math.max(1, cur.pages)))});
        if (history.size() > 30) history.removeLast();
        sinceJump = queued = 0;
        closeOverlay();
    }

    private void jumpBack() {
        if (history.isEmpty() || moving) return;
        closeOverlay();
        int[] h = history.pop();
        sinceJump = queued = 0;
        open(h[0], "offset", h[1]);
    }

    private void follow(String url) {
        Uri u = Uri.parse(url);
        if (!HOST.equals(u.getHost()) || u.getPath() == null || u.getPath().length() < 2) return; // links to the web do nothing while reading
        int spine = epub.spineIndex(u.getPath().substring(1));
        if (spine < 0) return;
        String f = u.getFragment();
        jump(spine, f == null || f.isEmpty() ? null : "anchor", f);
    }

    private void footer() {
        String mode = App.prefs.getString("footer", "chapter");
        int goal = App.prefs.getInt("goal", 0), left = cur.pages - cur.page - 1;
        String s = "";
        if (mode.equals("chapter")) s = left == 0 ? "Last page of the chapter" : left + (left == 1 ? " page" : " pages") + " left in the chapter";
        else if (mode.equals("percent")) s = Math.round(100 * epub.percentAt(cur.spine, cur.page / (double) cur.pages)) + "%";
        if (goal > 0) s = (turns >= goal ? "Goal done \u2713" : turns + " of " + goal + " pages") + (s.isEmpty() ? "" : "  \u00b7  " + s);
        if (!s.contentEquals(footer.getText())) footer.setText(s);
    }

    // ---- touch: edges turn, the middle opens the menu, holding a word looks it up

    private void listen(View v) {
        GestureDetector g = new GestureDetector(this, new GestureDetector.SimpleOnGestureListener() {
            @Override public boolean onDown(MotionEvent e) { return true; }
            @Override public boolean onSingleTapUp(MotionEvent e) {
                float x = e.getX() / v.getWidth();
                step(x < 0.3f ? -1 : x > 0.7f ? 1 : 0, point(e));
                return true;
            }
            @Override public void onLongPress(MotionEvent e) {
                if (cur == null || !cur.ready) return;
                float[] p = point(e);
                boolean low = e.getY() > v.getHeight() * 0.55f;
                cur.web.evaluateJavascript("PR.word(" + p[0] + "," + p[1] + ")", r -> {
                    try {
                        Object w = new org.json.JSONTokener(r == null ? "null" : r).nextValue();
                        if (w instanceof String && !((String) w).isEmpty() && !isDestroyed()) define((String) w, low);
                    } catch (JSONException ignored) { }
                });
            }
            @Override public boolean onFling(MotionEvent a, MotionEvent b, float vx, float vy) {
                if (a == null || b == null || Math.abs(b.getX() - a.getX()) < Ui.dp(ReaderActivity.this, 40) || Math.abs(vx) < Math.abs(vy)) return false;
                step(vx < 0 ? 1 : -1, null);
                return true;
            }
        });
        v.setOnTouchListener((view, e) -> g.onTouchEvent(e));
    }

    private float[] point(MotionEvent e) {
        float d = getResources().getDisplayMetrics().density;
        return new float[]{(e.getX() - pages.getLeft()) / d, (e.getY() - pages.getTop()) / d};
    }

    // ---- panels

    private void overlay(View v, int height, int gravity) {
        closeOverlay();
        FrameLayout o = new FrameLayout(this);
        o.setOnClickListener(x -> closeOverlay());
        v.setClickable(true);
        o.addView(v, new FrameLayout.LayoutParams(-1, height, gravity));
        overlay = o;
        frame.addView(o, new FrameLayout.LayoutParams(-1, -1));
    }

    private void closeOverlay() {
        if (overlay == null) return;
        searchId++;
        hideKeyboard(overlay);
        Ui.remove(overlay);
        overlay = null;
        overlayList = null;
        overlayScroll = null;
    }

    private void menu() {
        queued = 0;
        LinearLayout top = Ui.column(this);
        top.addView(titleBar(book.title, Ui.button(this, "Library", v -> goLibrary())));
        top.addView(Ui.buttons(this, Ui.button(this, "Contents", v -> contents()), Ui.button(this, "Search", v -> search()),
                Ui.button(this, "Aa", v -> look(0))));
        top.addView(Ui.rule(this));
        overlay(top, -2, Gravity.TOP);
        LinearLayout bottom = Ui.column(this);
        bottom.setClickable(true);
        bottom.addView(Ui.rule(this));
        int t = epub.tocIndexFor(cur.spine);
        double at = epub.percentAt(cur.spine, cur.pages < 2 ? 0 : cur.page / (double) cur.pages);
        LinearLayout info = Ui.row(this);
        info.setPadding(Ui.dp(this, 12), Ui.dp(this, 8), Ui.dp(this, 12), 0);
        info.addView(Ui.line(this, Math.round(at * 100) + "%" + (t < 0 ? "" : " \u00b7 " + epub.toc.get(t).title), 15, false), Ui.lp(0, -2, 1));
        int battery = ((BatteryManager) getSystemService(BATTERY_SERVICE)).getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
        info.addView(Ui.line(this, DateFormat.getTimeFormat(this).format(new Date()) + " \u00b7 battery " + battery + "%", 15, false));
        bottom.addView(info);
        View bar = Ui.bar(this, at);
        bar.setOnTouchListener((v, e) -> { // tap anywhere on it to go there; the way back is offered in this menu
            if (e.getAction() == MotionEvent.ACTION_UP && !moving) {
                double to = Math.max(0, Math.min(0.999, e.getX() / v.getWidth()));
                remember();
                goPercent(to);
            }
            return true;
        });
        LinearLayout.LayoutParams wide = Ui.lp(-1, Ui.dp(this, 40), 0);
        wide.leftMargin = wide.rightMargin = Ui.dp(this, 12);
        bottom.addView(bar, wide);
        if (!history.isEmpty()) {
            bottom.addView(Ui.button(this, "\u21a9 Back to where I was (" + history.peek()[2] + "%)", v -> jumpBack()),
                    Ui.spaced(this, -1, Ui.dp(this, 48), 0, 4));
        }
        TextView back = Ui.button(this, "\u2039 Chapter", v -> { if (cur.spine > 0) jump(cur.spine - 1, null, null); });
        TextView refresh = Ui.button(this, "Refresh", v -> { closeOverlay(); frame.postDelayed(() -> Eink.clean(frame), 60); });
        TextView forward = Ui.button(this, "Chapter \u203a", v -> { if (cur.spine + 1 < epub.spine.size()) jump(cur.spine + 1, null, null); });
        bottom.addView(Ui.buttons(this, back, refresh, forward));
        ((FrameLayout) overlay).addView(bottom, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
    }

    private LinearLayout panel(String title) {
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(title, Ui.button(this, "Close", v -> closeOverlay())));
        c.addView(Ui.rule(this));
        return c;
    }

    private void contents() {
        LinearLayout c = panel("Contents");
        Ui.Pager l = new Ui.Pager(this, 58);
        if (epub.toc.isEmpty()) c.addView(message("This book has no table of contents."));
        c.addView(l, Ui.lp(-1, 0, 1));
        overlay(c, -1, Gravity.TOP);
        overlayList = l;
        int now = epub.tocIndexFor(cur.spine);
        Ui.Pager.Rows rows = new Ui.Pager.Rows() {
            @Override public int count() { return epub.toc.size(); }
            @Override public View row(int i) {
                Epub.TocItem t = epub.toc.get(i);
                TextView v = Ui.text(ReaderActivity.this, (i == now ? "\u25b8 " : "") + t.title, 17, i == now);
                v.setMaxLines(2);
                v.setGravity(Gravity.CENTER_VERTICAL);
                v.setPadding(Ui.dp(ReaderActivity.this, 14 + 16 * Math.min(4, t.depth)), 0, Ui.dp(ReaderActivity.this, 12), 0);
                return v;
            }
            @Override public void click(int i) {
                Epub.TocItem t = epub.toc.get(i);
                int s = epub.spineIndex(t.path);
                if (s >= 0) jump(s, t.fragment.isEmpty() ? null : "anchor", t.fragment);
            }
        };
        l.post(() -> l.set(rows, Math.max(0, now) / l.perPage()));
    }

    private void search() {
        LinearLayout c = panel("Search");
        EditText q = Ui.input(this, "Word or phrase", InputType.TYPE_CLASS_TEXT);
        q.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        TextView status = Ui.line(this, "", 15, false);
        status.setPadding(Ui.dp(this, 14), Ui.dp(this, 4), 0, Ui.dp(this, 4));
        Ui.Pager l = new Ui.Pager(this, 76);
        Runnable go = () -> { hideKeyboard(q); runSearch(q.getText().toString(), l, status); };
        q.setOnEditorActionListener((v, a, e) -> { go.run(); return true; });
        LinearLayout r = Ui.row(this);
        r.addView(q, Ui.spaced(this, 0, Ui.dp(this, 48), 1, 4));
        r.addView(Ui.button(this, "Find", v -> go.run()), Ui.spaced(this, -2, Ui.dp(this, 48), 0, 4));
        c.addView(r);
        c.addView(status);
        c.addView(l, Ui.lp(-1, 0, 1));
        overlay(c, -1, Gravity.TOP);
        overlayList = l;
        q.requestFocus();
    }

    private void runSearch(String query, Ui.Pager l, TextView status) {
        if (query.trim().length() < 2) { status.setText("Type at least two letters."); return; }
        int id = ++searchId;
        status.setText("Searching\u2026");
        work(() -> {
            List<Epub.Hit> hits = new ArrayList<>();
            for (int i = 0; i < epub.spine.size() && hits.size() < 300 && id == searchId; i++)
                try { hits.addAll(epub.search(i, query, 300 - hits.size())); } catch (IOException ignored) { }
            return hits;
        }, hits -> {
            if (id != searchId || overlay == null) return;
            status.setText(hits.isEmpty() ? "Not found." : hits.size() + (hits.size() >= 300 ? "+" : "") + " found");
            l.set(new Ui.Pager.Rows() {
                @Override public int count() { return hits.size(); }
                @Override public View row(int i) {
                    Epub.Hit h = hits.get(i);
                    int t = epub.tocIndexFor(h.spine);
                    LinearLayout v = Ui.item(ReaderActivity.this, h.snippet, t < 0 ? "" : epub.toc.get(t).title, null);
                    ((TextView) ((LinearLayout) v.getChildAt(0)).getChildAt(0)).setTypeface(null);
                    return v;
                }
                @Override public void click(int i) { jump(hits.get(i).spine, "chars", hits.get(i).charIndex); }
            }, 0);
        }, e -> status.setText(App.message(e)));
    }

    private void define(String word, boolean low) {
        work(() -> Dict.lookup(this, word), d -> {
            LinearLayout c = Ui.column(this);
            if (!low) c.addView(Ui.rule(this));
            c.addView(titleBar(d == null ? word : d[0], Ui.button(this, "Close", v -> closeOverlay())));
            TextView t = Ui.text(this, d == null ? "Not in the dictionary." : d[1], 17, false);
            t.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 14), Ui.dp(this, 14));
            ScrollView s = new ScrollView(this);
            s.setOverScrollMode(View.OVER_SCROLL_NEVER);
            s.addView(t);
            c.addView(s, Ui.lp(-1, 0, 1));
            if (low) c.addView(Ui.rule(this));
            overlay(c, frame.getHeight() * 2 / 5, low ? Gravity.TOP : Gravity.BOTTOM);
            overlayScroll = s;
        }, e -> { });
    }

    private void theEnd() {
        LinearLayout c = Ui.column(this);
        c.addView(Ui.rule(this));
        c.addView(message("The end.\n\nMark \u201c" + book.title + "\u201d as finished?"));
        c.addView(Ui.buttons(this, Ui.button(this, "Not yet", v -> closeOverlay()), Ui.button(this, "Finished", v -> {
            App.SAVE.execute(() -> App.library.setFinished(book.path, true));
            goLibrary();
        })));
        overlay(c, -2, Gravity.BOTTOM);
    }

    // ---- Aa: the page stays visible above, and changes as you tap

    private void look(int tab) {
        LinearLayout c = Ui.column(this);
        c.addView(Ui.rule(this));
        String[] names = {"Text", "Layout", "Focus", "Device"};
        TextView[] tabs = new TextView[names.length];
        for (int i = 0; i < names.length; i++) {
            final int t = i;
            tabs[i] = Ui.button(this, names[i], v -> look(t));
            Ui.selected(tabs[i], i == tab);
        }
        c.addView(Ui.buttons(this, tabs));
        if (tab == 0) {
            choice(c, "Font", Fonts.label(style.font), () -> fontList());
            number(c, "Size", style.size, 60, 250, 5, "%", v -> style.size = v);
            number(c, "Boldness", style.weight, 0, 5, 1, "", v -> style.weight = v);
            number(c, "Line spacing", style.line, 100, 240, 5, "%", v -> style.line = v);
        } else if (tab == 1) {
            number(c, "Side margins", style.side, 0, 80, 4, "", v -> style.side = v);
            number(c, "Top and bottom", style.vertical, 0, 80, 4, "", v -> style.vertical = v);
            number(c, "Paragraph gap", style.paragraph, 0, 20, 2, "", v -> style.paragraph = v);
            number(c, "First-line indent", style.indent, 0, 40, 4, "", v -> style.indent = v);
            cycle(c, "Alignment", new String[]{"justify", "left", "book"}, new String[]{"Justified", "Left", "As in the book"}, style.align, v -> { style.align = v; restyle(false); });
            cycle(c, "Hyphens", new String[]{"on", "off"}, new String[]{"On", "Off"}, style.hyphens ? "on" : "off", v -> { style.hyphens = v.equals("on"); restyle(false); });
        } else if (tab == 2) {
            cycle(c, "Show at the bottom", new String[]{"chapter", "percent", "none"}, new String[]{"Pages left", "Percent", "Nothing"},
                    App.prefs.getString("footer", "chapter"), v -> { App.prefs.edit().putString("footer", v).apply(); footer(); });
            number(c, "Page goal (0 = off)", App.prefs.getInt("goal", 0), 0, 50, 1, "", v -> { App.prefs.edit().putInt("goal", v).apply(); footer(); });
            cycle(c, "Bold word starts", new String[]{"off", "on"}, new String[]{"Off", "On"}, style.boldStarts ? "on" : "off", v -> { style.boldStarts = v.equals("on"); restyle(true); });
        } else {
            cycle(c, "Volume keys", new String[]{"down", "up"}, new String[]{"Down = next", "Up = next"}, App.prefs.getBoolean("swapKeys", false) ? "up" : "down",
                    v -> App.prefs.edit().putBoolean("swapKeys", v.equals("up")).apply());
            number(c, "Full refresh every (0 = off)", App.prefs.getInt("cleanEvery", 12), 0, 60, 2, "", v -> App.prefs.edit().putInt("cleanEvery", v).apply());
        }
        c.addView(Ui.button(this, "Done", v -> closeOverlay()), Ui.spaced(this, -1, Ui.dp(this, 48), 0, 4));
        overlay(c, -2, Gravity.BOTTOM);
    }

    private LinearLayout setting(LinearLayout c, String label) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
        r.addView(Ui.line(this, label, 16, false), Ui.lp(0, -2, 1));
        c.addView(r);
        return r;
    }

    private void number(LinearLayout c, String label, int start, int min, int max, int by, String unit, Consumer<Integer> set) {
        LinearLayout r = setting(c, label);
        int[] v = {start};
        TextView value = Ui.line(this, start + unit, 16, true);
        value.setGravity(Gravity.CENTER);
        boolean page = !label.contains("0 = off");
        for (int sign : new int[]{-1, 1}) {
            TextView b = Ui.button(this, sign < 0 ? "\u2212" : "+", x -> {
                int n = Math.max(min, Math.min(max, v[0] + sign * by));
                if (n == v[0]) return;
                v[0] = n;
                value.setText(n + unit);
                set.accept(n);
                if (page) restyle(false);
            });
            if (sign > 0) r.addView(value, Ui.lp(Ui.dp(this, 60), -2, 0));
            r.addView(b, Ui.spaced(this, Ui.dp(this, 56), Ui.dp(this, 44), 0, 3));
        }
    }

    private void choice(LinearLayout c, String label, String value, Runnable open) {
        setting(c, label).addView(Ui.button(this, value, v -> open.run()), Ui.spaced(this, Ui.dp(this, 184), Ui.dp(this, 44), 0, 3));
    }

    private void cycle(LinearLayout c, String label, String[] keys, String[] names, String start, Consumer<String> set) {
        int[] at = {Math.max(0, java.util.Arrays.asList(keys).indexOf(start))};
        TextView[] b = new TextView[1];
        b[0] = Ui.button(this, names[at[0]], v -> {
            at[0] = (at[0] + 1) % keys.length;
            b[0].setText(names[at[0]]);
            set.accept(keys[at[0]]);
        });
        setting(c, label).addView(b[0], Ui.spaced(this, Ui.dp(this, 160), Ui.dp(this, 44), 0, 3));
    }

    private void fontList() {
        work(Fonts::families, names -> {
            LinearLayout c = panel("Font");
            Ui.Pager l = new Ui.Pager(this, 56);
            c.addView(l, Ui.lp(-1, 0, 1));
            overlay(c, -1, Gravity.TOP);
            overlayList = l;
            l.set(new Ui.Pager.Rows() {
                @Override public int count() { return names.size(); }
                @Override public View row(int i) {
                    String n = names.get(i);
                    TextView t = Ui.line(ReaderActivity.this, Fonts.label(n), 18, n.equals(style.font));
                    t.setTypeface(Fonts.typeface(getAssets(), n));
                    if (n.equals(style.font)) t.setText("\u2713 " + t.getText());
                    t.setGravity(Gravity.CENTER_VERTICAL);
                    t.setPadding(Ui.dp(ReaderActivity.this, 14), 0, 0, 0);
                    return t;
                }
                @Override public void click(int i) {
                    style.font = names.get(i);
                    work(() -> Fonts.sources(style.font), f -> { fontFiles = f; restyle(true); look(0); }, e -> { });
                }
            }, 0);
        }, e -> { });
    }

    private void margins() {
        FrameLayout.LayoutParams p = (FrameLayout.LayoutParams) pages.getLayoutParams();
        int m = Ui.dp(this, style.vertical);
        p.topMargin = m;
        p.bottomMargin = Math.max(m, Ui.dp(this, 22));
        pages.setLayoutParams(p);
    }

    /** Applies the settings to the open page. A new font or bold starts need the chapter loaded again. */
    private void restyle(boolean reload) {
        App.save(style);
        next.spine = -1;
        next.ready = false;
        if (!cur.ready) { margins(); dirty = true; return; }
        if (pin >= 0) { apply(reload); return; }
        cur.web.evaluateJavascript("PR.where()", r -> {
            if (isDestroyed()) return;
            if (pin < 0) try { pin = new JSONObject(r).getInt("offset"); } catch (JSONException | NullPointerException e) { pin = offset; }
            apply(reload);
        });
    }

    private void apply(boolean reload) {
        margins();
        cur.web.getSettings().setTextZoom(style.size);
        next.web.getSettings().setTextZoom(style.size);
        App.MAIN.removeCallbacks(settle);
        App.MAIN.removeCallbacks(relayout);
        if (reload) { int at = pin; open(cur.spine, "offset", at); pin = at; }
        else App.MAIN.postDelayed(relayout, 80); // several quick taps become one screen update
    }

    private void relayoutNow() {
        if (isDestroyed() || !cur.ready) return;
        cur.web.evaluateJavascript("PR.restyle(" + JSONObject.quote(style.css()) + "," + css(pages.getWidth()) + ","
                + css(pages.getHeight()) + "," + Math.max(0, pin) + ")", x -> {
            if (isDestroyed() || x == null || !position(cur, x)) return;
            footer();
            App.MAIN.removeCallbacks(settle);
            App.MAIN.postDelayed(settle, 350);
        });
    }

    // ---- leaving

    @Override public void onBackPressed() {
        if (overlay != null) closeOverlay();
        else if (!history.isEmpty() && !moving && sinceJump < 10) jumpBack(); // after ten more pages, Back leaves the book again
        else finish();
    }

    @Override protected void onPause() {
        super.onPause();
        savePlace();
    }

    @Override protected void onDestroy() {
        super.onDestroy();
        App.MAIN.removeCallbacks(settle);
        App.MAIN.removeCallbacks(relayout);
        for (Pane p : new Pane[]{cur, next}) if (p != null) { p.load = -1; Ui.remove(p.web); p.web.destroy(); }
        Epub e = epub;
        if (e != null) App.IO.execute(e::close);
    }
}
