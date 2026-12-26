package site.kdash.reader;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.os.Bundle;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.concurrent.Callable;
import java.util.function.Consumer;

/** Shared behaviour: no window animations, page keys, and background work that ends on the main thread. */
abstract class Screen extends Activity {
    FrameLayout frame;
    private boolean leaving; // a second tap before the next screen appears must not open it twice

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        overridePendingTransition(0, 0);
        frame = new FrameLayout(this);
        frame.setBackgroundColor(Color.WHITE);
        setContentView(frame);
        hideBars();
    }

    /** Full screen everywhere. Swiping in from the edge shows the system buttons for a moment. */
    @SuppressWarnings("deprecation")
    private void hideBars() {
        getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_STABLE
                | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);
    }

    @Override public void onWindowFocusChanged(boolean focus) {
        super.onWindowFocusChanged(focus);
        if (focus) hideBars();
    }

    @Override public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
    }

    @Override protected void onResume() {
        super.onResume();
        leaving = false;
    }

    void go(Class<?> c) { go(new Intent(this, c)); }

    void go(Intent i) {
        if (leaving) return;
        leaving = true;
        startActivity(i);
        overridePendingTransition(0, 0);
    }

    /** The library itself, also from a book that was opened somewhere else. */
    void goLibrary() {
        go(new Intent(this, LibraryActivity.class).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP));
        finish();
    }

    void show(View v) {
        frame.removeAllViews();
        frame.addView(v, new FrameLayout.LayoutParams(-1, -1));
    }

    /** +1 forward, -1 back. */
    abstract void turn(int by);

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int by = direction(e.getKeyCode());
        if (by == 0) return super.dispatchKeyEvent(e);
        if (e.getAction() == KeyEvent.ACTION_DOWN && e.getRepeatCount() == 0) turn(by);
        return true;
    }

    static int direction(int key) {
        int swap = App.prefs.getBoolean("swapKeys", false) ? -1 : 1;
        switch (key) {
            case KeyEvent.KEYCODE_VOLUME_DOWN: return swap;
            case KeyEvent.KEYCODE_VOLUME_UP: return -swap;
            case KeyEvent.KEYCODE_PAGE_DOWN: return 1;
            case KeyEvent.KEYCODE_PAGE_UP: return -1;
            default: return 0;
        }
    }

    <T> void work(Callable<T> job, Consumer<T> done, Consumer<Throwable> failed) {
        App.IO.execute(() -> {
            try {
                T r = job.call();
                App.MAIN.post(() -> { if (!isDestroyed()) done.accept(r); });
            } catch (Exception | OutOfMemoryError e) {
                App.MAIN.post(() -> { if (!isDestroyed()) failed.accept(e); });
            }
        });
    }

    LinearLayout titleBar(String title, TextView... buttons) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 4), 0);
        TextView t = Ui.line(this, title, 20, true);
        r.addView(t, Ui.lp(0, -2, 1));
        for (TextView b : buttons) r.addView(b, Ui.spaced(this, -2, Ui.dp(this, 48), 0, 4));
        return r;
    }

    TextView message(String s) {
        TextView t = Ui.text(this, s, 18, false);
        t.setGravity(Gravity.CENTER);
        t.setPadding(Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24), Ui.dp(this, 24));
        return t;
    }

    void hideKeyboard(View v) {
        ((InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(v.getWindowToken(), 0);
    }

    void openBook(String path) {
        go(new Intent(this, ReaderActivity.class).putExtra("path", path));
    }
}
