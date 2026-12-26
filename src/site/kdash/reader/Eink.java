package site.kdash.reader;

import android.graphics.Color;
import android.util.Log;
import android.view.View;
import android.widget.FrameLayout;
import java.lang.reflect.Method;

/** Full e-ink refresh, to clear leftover shadows. Uses the call KOReader uses on Boox devices. */
final class Eink {
    private static final int FULL = 32, WAIT = 64, GC16 = 2; // Onyx's own update flags
    private static Method refresh;
    private static boolean looked;

    private Eink() {}

    static void clean(FrameLayout frame) {
        if (!looked) {
            looked = true;
            try {
                refresh = View.class.getMethod("refreshScreen", int.class, int.class, int.class, int.class, int.class);
            } catch (NoSuchMethodException e) {
                Log.i("PalmaReader", "No Boox refresh call here, using a black flash instead");
            }
        }
        if (refresh != null) try {
            refresh.invoke(frame, 0, 0, frame.getWidth(), frame.getHeight(), FULL | WAIT | GC16);
            return;
        } catch (ReflectiveOperationException | RuntimeException e) {
            Log.w("PalmaReader", "Boox refresh failed", e);
            refresh = null;
        }
        View black = new View(frame.getContext());
        black.setBackgroundColor(Color.BLACK);
        frame.addView(black, new FrameLayout.LayoutParams(-1, -1));
        frame.postDelayed(() -> frame.removeView(black), 120);
    }
}
