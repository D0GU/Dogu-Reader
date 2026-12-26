package site.kdash.reader;

import android.app.Application;
import android.content.Context;
import android.content.SharedPreferences;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Shared settings, storage and background threads. */
public final class App extends Application {
    static final Handler MAIN = new Handler(Looper.getMainLooper());
    static final ExecutorService IO = Executors.newFixedThreadPool(3);
    static final ExecutorService NET = Executors.newFixedThreadPool(4); // covers and downloads, so a slow server never holds up a book
    static final ExecutorService SAVE = Executors.newSingleThreadExecutor(); // keeps saves in order
    static SharedPreferences prefs;
    static Library library;

    @Override public void onCreate() {
        super.onCreate();
        prefs = getSharedPreferences("settings", Context.MODE_PRIVATE);
        library = new Library(this);
    }

    static File storage() { return Environment.getExternalStorageDirectory(); }
    static File books() { return new File(storage(), "Books"); }
    static File koreader() { return new File(storage(), "koreader"); }

    static Opds catalog() {
        return new Opds(prefs.getString("catalog", ""), prefs.getString("user", ""), prefs.getString("password", ""));
    }

    static Style style() {
        Style s = new Style();
        s.font = prefs.contains("font") ? prefs.getString("font", s.font) : Fonts.preferred();
        s.size = prefs.getInt("size", s.size);
        s.weight = prefs.getInt("weight", s.weight);
        s.line = prefs.getInt("line", s.line);
        s.paragraph = prefs.getInt("paragraph", s.paragraph);
        s.indent = prefs.getInt("indent", s.indent);
        s.side = prefs.getInt("side", s.side);
        s.vertical = prefs.getInt("vertical", s.vertical);
        s.align = prefs.getString("align", s.align);
        s.hyphens = prefs.getBoolean("hyphens", s.hyphens);
        s.boldStarts = prefs.getBoolean("boldStarts", s.boldStarts);
        return s;
    }

    static void save(Style s) {
        prefs.edit().putString("font", s.font).putInt("size", s.size).putInt("weight", s.weight).putInt("line", s.line)
                .putInt("paragraph", s.paragraph).putInt("indent", s.indent).putInt("side", s.side)
                .putInt("vertical", s.vertical).putString("align", s.align).putBoolean("hyphens", s.hyphens)
                .putBoolean("boldStarts", s.boldStarts).apply();
    }

    static String message(Throwable t) {
        if (t instanceof java.net.UnknownHostException) return "Could not reach the server. Is Wi-Fi on?";
        if (t instanceof java.net.SocketTimeoutException) return "The server took too long to answer.";
        if (t instanceof java.net.ConnectException) return "Could not connect to the server.";
        if (t instanceof javax.net.ssl.SSLException) return "The secure connection to the server failed.";
        String m = t.getMessage();
        if (m != null && m.contains("Cleartext")) return "Only https addresses are allowed, so your login stays private.";
        return Opds.redact(m == null ? t.getClass().getSimpleName() : m);
    }
}
