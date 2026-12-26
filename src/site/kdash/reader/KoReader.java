package site.kdash.reader;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Reads KOReader's progress files and its Kavita address. Never writes to KOReader's folders. */
final class KoReader {
    private KoReader() {}

    static final class Progress {
        File sidecar;
        String title = "", authors = "", md5 = "", xpointer = "", docPath = "";
        double percent;
        boolean finished;
        long modified;

        /** 0-based chapter from the saved position, or -1 when there is none. */
        int fragment() {
            Matcher m = FRAGMENT.matcher(xpointer);
            return m.find() ? Integer.parseInt(m.group(1)) - 1 : -1;
        }

        /** The part of the saved position below the chapter's body element. */
        String path() {
            Matcher m = FRAGMENT.matcher(xpointer);
            return m.find() ? xpointer.substring(m.end()) : "";
        }

        boolean exactIn(int chapters) { return fragment() >= 0 && fragment() < chapters; }
    }

    static final class Server {
        final String title, url, user, password;
        Server(String title, String url, String user, String password) {
            this.title = title; this.url = url; this.user = user; this.password = password;
        }
    }

    private static final Pattern FRAGMENT = Pattern.compile("^/body/DocFragment\\[(\\d{1,6})\\](?:/body(?=[/.\\[]|$)(?:\\[1\\])?)?");

    static Progress read(File sidecar) throws IOException {
        if (sidecar.length() > 32L << 20) throw new IOException("KOReader file is unexpectedly large");
        Map<String, Object> m = Lua.parse(Xml.readAll(new FileInputStream(sidecar)));
        Progress p = new Progress();
        p.sidecar = sidecar;
        p.modified = sidecar.lastModified();
        p.xpointer = Lua.str(m, "last_xpointer");
        p.md5 = Lua.str(m, "partial_md5_checksum").toLowerCase(Locale.ROOT);
        p.docPath = Lua.str(m, "doc_path");
        p.percent = Math.max(0, Math.min(1, Lua.num(m, "percent_finished", 0)));
        Map<String, Object> props = Lua.table(m, "doc_props");
        p.title = Lua.str(props, "title");
        p.authors = Lua.str(props, "authors").replace('\n', ',').replaceAll(",\\s*", ", ");
        p.finished = "complete".equals(Lua.str(Lua.table(m, "summary"), "status"));
        return p;
    }

    /** Finds a book's progress in any of the three places KOReader can keep it. The newest one wins. */
    static Progress forBook(File book, File koreader) {
        String path = book.getAbsolutePath();
        String stem = path.replaceFirst("\\.[^./]*$", "");
        String ext = path.substring(Math.min(path.length(), stem.length() + 1));
        String name = "/metadata." + ext + ".lua";
        List<File> places = new ArrayList<>();
        places.add(new File(stem + ".sdr" + name));
        places.add(new File(koreader, "docsettings" + stem + ".sdr" + name));
        File hashed = new File(koreader, "hashdocsettings");
        if (hashed.isDirectory()) try {
            String md5 = partialMd5(book);
            places.add(new File(hashed, md5.substring(0, 2) + "/" + md5 + ".sdr" + name));
        } catch (IOException ignored) { }
        Progress best = null;
        for (File f : places) if (f.isFile()) try {
            Progress p = read(f);
            if (best == null || p.modified > best.modified) best = p;
        } catch (IOException ignored) { }
        return best;
    }

    /** Every EPUB progress file under a folder, including ones whose book is gone. */
    static void collect(File dir, int depth, List<File> out) {
        File[] list = depth > 12 ? null : dir.listFiles();
        if (list == null) return;
        for (File f : list) {
            if (f.isDirectory()) collect(f, depth + 1, out);
            else if (f.getName().equals("metadata.epub.lua")) out.add(f);
        }
    }

    /** KOReader's own quick fingerprint: 1 KB samples at 0, 1K, 4K, 16K, ... */
    static String partialMd5(File file) throws IOException {
        try (RandomAccessFile f = new RandomAccessFile(file, "r")) {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] buf = new byte[1024];
            for (int k = -1; k <= 10; k++) {
                long at = k < 0 ? 0 : 1024L << (2 * k);
                if (at >= f.length()) break;
                f.seek(at);
                int n = 0;
                for (int r; n < buf.length && (r = f.read(buf, n, buf.length - n)) > 0; ) n += r;
                md.update(buf, 0, n);
            }
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format(Locale.ROOT, "%02x", b & 255));
            return sb.toString();
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
    }

    /** Catalogs saved in KOReader that look like Kavita, so the long address need not be typed again. */
    static List<Server> servers(File koreader) {
        List<Server> out = new ArrayList<>();
        try {
            Map<String, Object> all = Lua.parse(Xml.readAll(new FileInputStream(new File(koreader, "settings/opds.lua"))));
            Map<String, Object> list = Lua.table(all, "servers");
            for (String k : list.keySet()) {
                Map<String, Object> s = Lua.table(list, k);
                String url = Lua.str(s, "url");
                if (url.contains("/api/opds/")) out.add(new Server(Lua.str(s, "title"), url, Lua.str(s, "username"), Lua.str(s, "password")));
            }
        } catch (IOException ignored) { }
        return out;
    }
}
