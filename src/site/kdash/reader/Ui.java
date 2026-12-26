package site.kdash.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/** Plain black-on-white building blocks. No ripples, shadows, fades or scrolling. */
final class Ui {
    private Ui() {}

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    static TextView text(Context c, String s, float sp, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(Color.BLACK);
        if (bold) t.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return t;
    }

    static TextView line(Context c, String s, float sp, boolean bold) {
        TextView t = text(c, s, sp, bold);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        return t;
    }

    static GradientDrawable box(Context c, boolean filled) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(filled ? Color.BLACK : Color.WHITE);
        d.setStroke(dp(c, 1.5f), Color.BLACK);
        d.setCornerRadius(dp(c, 6));
        return d;
    }

    static TextView button(Context c, String s, View.OnClickListener onClick) {
        TextView b = line(c, s, 16, true);
        b.setGravity(Gravity.CENTER);
        b.setMinHeight(dp(c, 48));
        b.setMinWidth(dp(c, 48));
        b.setPadding(dp(c, 12), 0, dp(c, 12), 0);
        b.setBackground(box(c, false));
        b.setSoundEffectsEnabled(false);
        b.setOnClickListener(onClick);
        return b;
    }

    static void selected(TextView b, boolean on) {
        b.setBackground(box(b.getContext(), on));
        b.setTextColor(on ? Color.WHITE : Color.BLACK);
    }

    static LinearLayout column(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        l.setBackgroundColor(Color.WHITE);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static View rule(Context c) {
        View v = new View(c);
        v.setBackgroundColor(Color.BLACK);
        v.setLayoutParams(new LinearLayout.LayoutParams(-1, Math.max(1, dp(c, 1))));
        return v;
    }

    static LinearLayout.LayoutParams lp(int w, int h, float weight) { return new LinearLayout.LayoutParams(w, h, weight); }

    static LinearLayout.LayoutParams spaced(Context c, int w, int h, float weight, int margin) {
        LinearLayout.LayoutParams p = lp(w, h, weight);
        p.setMargins(dp(c, margin), dp(c, margin), dp(c, margin), dp(c, margin));
        return p;
    }

    /** Buttons side by side in equal widths. */
    static LinearLayout buttons(Context c, TextView... list) {
        LinearLayout r = row(c);
        for (TextView b : list) r.addView(b, spaced(c, 0, dp(c, 48), 1, 4));
        return r;
    }

    static EditText input(Context c, String hint, int type) {
        EditText e = new EditText(c);
        e.setHint(hint);
        e.setInputType(type);
        e.setTextSize(17);
        e.setTextColor(Color.BLACK);
        e.setHintTextColor(0xFF555555);
        e.setBackground(box(c, false));
        e.setPadding(dp(c, 10), dp(c, 10), dp(c, 10), dp(c, 10));
        return e;
    }

    static ImageView image(Context c) {
        ImageView i = new ImageView(c);
        i.setScaleType(ImageView.ScaleType.FIT_CENTER);
        return i;
    }

    /** A list shown one full page at a time, so each move is a single screen update. */
    static final class Pager extends LinearLayout {
        interface Rows {
            int count();
            View row(int i);
            /** The size of the whole list, when only part of it has been fetched. */
            default int total() { return count(); }
            void click(int i);
            /** A long press. */
            default void hold(int i) { }
            /** Asked for once the last page is shown. Returns true when more is on its way. */
            default boolean more() { return false; }
        }

        private final LinearLayout body;
        private final TextView back, label, forward;
        private final int rowHeight;
        private Rows rows;
        int page;
        boolean failed; // the rest of the list could not be fetched

        Pager(Context c, int rowDp) {
            super(c);
            setOrientation(VERTICAL);
            rowHeight = dp(c, rowDp);
            body = column(c);
            addView(body, lp(-1, 0, 1));
            addView(rule(c));
            back = button(c, "\u2039", v -> turn(-1));
            forward = button(c, "\u203a", v -> turn(1));
            label = line(c, "", 15, false);
            label.setGravity(Gravity.CENTER);
            label.setOnClickListener(v -> { if (failed) { failed = false; refresh(); } });
            label.setMinHeight(dp(c, 48));
            LinearLayout foot = row(c);
            foot.addView(back, spaced(c, 0, dp(c, 48), 1, 4));
            foot.addView(label, lp(0, -2, 1));
            foot.addView(forward, spaced(c, 0, dp(c, 48), 1, 4));
            addView(foot);
        }

        void set(Rows r, int startPage) { rows = r; page = startPage; refresh(); }

        int perPage() { return Math.max(1, body.getHeight() / rowHeight); }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            post(this::refresh);
        }

        void refresh() {
            if (rows == null || body.getHeight() == 0) return;
            int n = rows.count(), per = perPage(), pages = Math.max(1, (n + per - 1) / per);
            page = Math.max(0, Math.min(page, pages - 1));
            boolean more = page >= pages - 2 && !failed && rows.more(); // asked one page early, so turning rarely waits
            body.removeAllViews();
            for (int i = page * per; i < Math.min(n, (page + 1) * per); i++) {
                final int at = i;
                FrameLayout holder = new FrameLayout(getContext());
                View v = rows.row(i);
                holder.addView(v, new FrameLayout.LayoutParams(-1, -1));
                View line = new View(getContext());
                line.setBackgroundColor(0xFF999999);
                holder.addView(line, new FrameLayout.LayoutParams(-1, 1, Gravity.BOTTOM));
                holder.setSoundEffectsEnabled(false);
                holder.setOnClickListener(x -> rows.click(at));
                holder.setOnLongClickListener(x -> { rows.hold(at); return true; });
                body.addView(holder, new LayoutParams(-1, rowHeight));
            }
            label.setText(failed && page == pages - 1 ? "Tap for more" : (page + 1) + " / " + Math.max(pages, (rows.total() + per - 1) / per) + (more && rows.total() <= n ? "+" : ""));
            back.setVisibility(page > 0 ? VISIBLE : INVISIBLE);
            forward.setVisibility(page < pages - 1 ? VISIBLE : INVISIBLE);
        }

        void turn(int by) {
            int old = page;
            page = Math.max(0, page + by);
            int pages = rows == null ? 1 : Math.max(1, (rows.count() + perPage() - 1) / perPage());
            if (page >= pages) page = pages - 1;
            if (page != old) refresh();
        }
    }

    /** A cover, or the first letter of the title when there is none. */
    static View cover(Context c, Bitmap b, String title) {
        if (b != null) { ImageView i = image(c); i.setImageBitmap(b); return i; }
        String t = title.replaceAll("^[^\\p{L}\\p{N}]+", "");
        TextView v = text(c, t.isEmpty() ? "" : t.substring(0, t.offsetByCodePoints(0, 1)).toUpperCase(java.util.Locale.ROOT), 24, true);
        v.setGravity(Gravity.CENTER);
        v.setBackground(box(c, false));
        return v;
    }

    /** Cover on the left, title and other lines beside it. Used for one book at a time. */
    static LinearLayout header(Context c, View cover, String title, String... lines) {
        LinearLayout r = row(c);
        r.setGravity(Gravity.TOP);
        LinearLayout.LayoutParams p = lp(dp(c, 96), dp(c, 140), 0);
        p.rightMargin = dp(c, 14);
        r.addView(cover, p);
        LinearLayout t = column(c);
        TextView head = text(c, title, 21, true);
        head.setMaxLines(4);
        head.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(head);
        for (String l : lines) if (l != null && !l.isEmpty()) {
            TextView v = text(c, l, 15, false);
            v.setMaxLines(2);
            v.setEllipsize(TextUtils.TruncateAt.END);
            v.setPadding(0, dp(c, 4), 0, 0);
            t.addView(v);
        }
        r.addView(t, lp(0, -2, 1));
        return r;
    }

    /** How far along, as a thin bar. */
    static View bar(Context c, double fraction) {
        android.graphics.Paint ink = new android.graphics.Paint();
        int line = dp(c, 1), thick = dp(c, 8);
        return new View(c) {
            @Override protected void onDraw(android.graphics.Canvas g) {
                int top = (getHeight() - thick) / 2, bottom = top + thick;
                ink.setStyle(android.graphics.Paint.Style.FILL);
                g.drawRect(0, top, getWidth(), bottom, ink);
                ink.setColor(Color.WHITE);
                g.drawRect(Math.max(line, (float) (getWidth() * Math.min(1, fraction))), top + line, getWidth() - line, bottom - line, ink);
                ink.setColor(Color.BLACK);
            }
        };
    }

    /** Needs a second tap, for things that cannot be undone. */
    static TextView twice(Context c, String label, String sure, View.OnClickListener l) {
        return button(c, label, v -> {
            if (sure.contentEquals(((TextView) v).getText())) { l.onClick(v); return; }
            ((TextView) v).setText(sure);
            selected((TextView) v, true);
        });
    }

    /** Title and one line of detail, with room for a picture. */
    static LinearLayout item(Context c, String title, String detail, View picture) {
        LinearLayout r = row(c);
        r.setPadding(dp(c, 12), dp(c, 6), dp(c, 12), dp(c, 6));
        if (picture != null) {
            LinearLayout.LayoutParams p = lp(dp(c, 50), -1, 0);
            p.rightMargin = dp(c, 12);
            r.addView(picture, p);
        }
        LinearLayout t = new LinearLayout(c);
        t.setOrientation(LinearLayout.VERTICAL);
        TextView head = text(c, title, 17, true);
        head.setMaxLines(detail.isEmpty() ? 3 : 2);
        head.setEllipsize(TextUtils.TruncateAt.END);
        t.addView(head);
        if (!detail.isEmpty()) t.addView(line(c, detail, 14, false));
        r.addView(t, lp(0, -2, 1));
        return r;
    }

    static void remove(View v) {
        if (v != null && v.getParent() != null) ((ViewGroup) v.getParent()).removeView(v);
    }
}
