package site.kdash.reader;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.provider.Settings;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.List;

/** First run: file access, KOReader progress, then Kavita. Settings can open the last two again ("only"). */
public final class SetupActivity extends Screen {
    private Ui.Pager list;
    private String only;
    private boolean waiting;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        only = getIntent().getStringExtra("only");
        if (!Environment.isExternalStorageManager()) askAccess();
        else if ("kavita".equals(only)) kavita();
        else scan();
    }

    @Override protected void onResume() {
        super.onResume();
        if (waiting && Environment.isExternalStorageManager()) { waiting = false; scan(); }
    }

    private void page(String title, String text, View middle, TextView... buttons) {
        list = middle instanceof Ui.Pager ? (Ui.Pager) middle : null;
        LinearLayout c = Ui.column(this);
        c.addView(titleBar(title), Ui.lp(-1, Ui.dp(this, 56), 0));
        TextView t = message(text);
        t.setGravity(Gravity.START);
        t.setPadding(Ui.dp(this, 16), 0, Ui.dp(this, 16), Ui.dp(this, 8));
        c.addView(t);
        c.addView(middle == null ? new View(this) : middle, Ui.lp(-1, 0, 1));
        for (TextView b : buttons) c.addView(b, Ui.spaced(this, -1, Ui.dp(this, 52), 0, 6));
        show(c);
    }

    private void askAccess() {
        page("Welcome", "Palma Reader needs access to your files, so it can find the EPUBs in your Books folder and read your "
                + "progress from KOReader.\n\nIt never changes KOReader's files.", null,
                Ui.button(this, "Allow file access", v -> {
                    waiting = true;
                    startActivity(new Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:" + getPackageName())));
                }));
    }

    private void scan() {
        page("One moment", "Looking for books and KOReader progress\u2026", null);
        work(() -> { App.library.scan(); return App.library.findKoReader(); }, this::review,
                e -> page("KOReader", "Could not read the progress: " + App.message(e), null, Ui.button(this, "Continue", v -> afterImport())));
    }

    private void review(List<Library.Found> found) {
        if (found.isEmpty()) {
            page("KOReader", "No KOReader progress was found.", null, Ui.button(this, "Continue", v -> afterImport()));
            return;
        }
        int missing = 0;
        for (Library.Found f : found) if (f.book == null) missing++;
        Ui.Pager p = new Ui.Pager(this, 72);
        TextView go = Ui.button(this, "", v -> {
            v.setEnabled(false);
            work(() -> App.library.importAll(found), n -> afterImport(), e -> {
                v.setEnabled(true);
                ((TextView) v).setText("Import failed, try again");
            });
        });
        Runnable count = () -> {
            int n = 0;
            for (Library.Found f : found) if (f.selected) n++;
            go.setText(n == 0 ? "Continue without importing" : "Import " + n);
        };
        count.run();
        page("KOReader progress", "Tap a book to tick or untick it. Only ticked books are imported." + (missing > 0
                ? " Books not on this device are remembered for when you download them." : ""), p, go);
        p.set(new Ui.Pager.Rows() {
            @Override public int count() { return found.size(); }
            @Override public View row(int i) {
                Library.Found f = found.get(i);
                String d = f.progress.finished ? "Finished" : Math.round(f.progress.percent * 100) + "%";
                if (!f.progress.finished) d += f.exact ? "" : " \u00b7 approximate place";
                if (f.book == null) d += " \u00b7 not on this device";
                return Ui.item(SetupActivity.this, (f.selected ? "\u2611  " : "\u2610  ") + f.title(), d, null);
            }
            @Override public void click(int i) {
                found.get(i).selected ^= true;
                count.run();
                p.refresh();
            }
        }, 0);
    }

    private void afterImport() {
        if ("koreader".equals(only)) finish(); else kavita();
    }

    private void kavita() {
        page("Kavita", "Looking for your server\u2026", null);
        work(() -> KoReader.servers(App.koreader()), s -> {
            if (s.isEmpty()) { form("", "", "", ""); return; }
            KoReader.Server k = s.get(0);
            page("Kavita", "KOReader already knows a Kavita server:\n\n" + Uri.parse(k.url).getHost()
                    + "\n\nUse the same address and login here?", null,
                    Ui.button(this, "Use it", v -> connect(k.url, k.user, k.password)),
                    Ui.button(this, "Enter another", v -> form("", "", "", "")),
                    Ui.button(this, only == null ? "Skip" : "Cancel", v -> done()));
        }, e -> form("", "", "", ""));
    }

    private void form(String address, String name, String secret, String error) {
        LinearLayout c = Ui.column(this);
        int plain = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        EditText url = Ui.input(this, "OPDS address", plain | InputType.TYPE_TEXT_VARIATION_URI);
        EditText user = Ui.input(this, "Username (often not needed)", plain);
        EditText pass = Ui.input(this, "Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        url.setText(address);
        user.setText(name);
        pass.setText(secret);
        for (EditText e : new EditText[]{url, user, pass}) c.addView(e, Ui.spaced(this, -1, -2, 0, 8));
        page("Kavita", error.isEmpty() ? "In Kavita, copy the OPDS link from your account settings." : error, c,
                Ui.button(this, "Connect", v -> { hideKeyboard(v); connect(url.getText().toString().trim(), user.getText().toString().trim(), pass.getText().toString()); }),
                Ui.button(this, only == null ? "Skip" : "Cancel", v -> done()));
    }

    private void connect(String address, String user, String pass) {
        String full = address.matches("(?i)https?://.*") ? address : "https://" + address;
        String root = Opds.root(full);
        page("Kavita", "Connecting\u2026", null);
        work(() -> new Opds(root, user, pass).feed(root), f -> {
            App.prefs.edit().putString("catalog", root).putString("user", user).putString("password", pass).apply();
            done();
        }, e -> form(address, user, pass, "That did not work. " + App.message(e)));
    }

    private void done() {
        App.prefs.edit().putBoolean("ready", true).apply();
        if (only == null) go(LibraryActivity.class);
        finish();
    }

    @Override void turn(int by) { if (list != null) list.turn(by); }
}
