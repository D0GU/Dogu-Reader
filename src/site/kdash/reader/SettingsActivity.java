package site.kdash.reader;

import android.content.Intent;
import android.os.Bundle;
import android.widget.LinearLayout;
import android.widget.TextView;

/** The few settings that are not about the page itself. Those live in the reader under Aa. */
public final class SettingsActivity extends Screen {
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        LinearLayout c = Ui.column(this);
        c.addView(titleBar("Settings", Ui.button(this, "Close", v -> finish())));
        c.addView(Ui.rule(this));
        toggle(c, "swapKeys", "Volume up turns forward", false);
        toggle(c, "hidePercent", "Hide percentages in the library", false);
        c.addView(Ui.button(this, "Import KOReader progress again", v -> setup("koreader")), Ui.spaced(this, -1, Ui.dp(this, 52), 0, 6));
        c.addView(Ui.button(this, "Change Kavita server", v -> setup("kavita")), Ui.spaced(this, -1, Ui.dp(this, 52), 0, 6));
        TextView about = Ui.text(this, "Fonts: Readerly, Literata, Bitter, Source Serif 4 and Atkinson Hyperlegible Next (SIL Open Font License). Your own fonts: put .ttf or .otf files in "
                + "the Fonts folder; KOReader's fonts are found too.\n\nDictionary: WordNet 3.1, \u00a9 Princeton University.", 14, false);
        about.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), 0);
        c.addView(about);
        show(c);
    }

    private void toggle(LinearLayout c, String key, String label, boolean otherwise) {
        LinearLayout r = Ui.row(this);
        r.setPadding(Ui.dp(this, 14), 0, Ui.dp(this, 4), 0);
        r.addView(Ui.line(this, label, 17, false), Ui.lp(0, -2, 1));
        TextView b = Ui.button(this, App.prefs.getBoolean(key, otherwise) ? "On" : "Off", null);
        b.setOnClickListener(v -> {
            boolean on = !App.prefs.getBoolean(key, otherwise);
            App.prefs.edit().putBoolean(key, on).apply();
            b.setText(on ? "On" : "Off");
        });
        r.addView(b, Ui.spaced(this, Ui.dp(this, 80), Ui.dp(this, 48), 0, 4));
        c.addView(r);
    }

    private void setup(String only) {
        startActivity(new Intent(this, SetupActivity.class).putExtra("only", only));
        overridePendingTransition(0, 0);
        finish();
    }

    @Override void turn(int by) { }
}
