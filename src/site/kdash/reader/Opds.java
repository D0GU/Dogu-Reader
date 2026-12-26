package site.kdash.reader;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.function.LongConsumer;
import org.w3c.dom.Element;

/** OPDS catalog client, made for Kavita but using only standard OPDS 1.2. */
class Opds {
    static final class Entry {
        String title = "", authors = "", summary = "";
        String openUrl;     // another list
        String downloadUrl; // an EPUB
        String thumbUrl;
        String otherType;   // set when the only download is not an EPUB
        String format = "", size = ""; // "Epub" and "1.2 MB", when Kavita says so
        int volumes;        // for a random pick: how many books its series has
    }

    static final class Feed {
        String title = "", next, search;
        int total, perPage; // of the whole list, 0 when the server does not say
        final List<Entry> entries = new ArrayList<>();
    }

    private final String home, user, password;

    Opds(String home, String user, String password) {
        this.home = home; this.user = user; this.password = password;
    }

    /** The top of a Kavita catalog, from any address inside it, so every category can be reached. */
    static String root(String url) {
        return url.trim().replaceFirst("(/api/opds/[^/?#]+).*$", "$1");
    }

    /** Hides the key in an address, for messages on screen. */
    static String redact(String s) {
        return s == null ? "" : s.replaceAll("(/api/opds/)[^/?#\\s]+", "$1\u2026").replaceAll("(?i)(apikey=)[^&\\s]+", "$1\u2026");
    }

    Feed feed(String url) throws IOException { return parse(get(url, 16 << 20), url); }

    static Feed parse(byte[] xml, String url) throws IOException {
        Element root = Xml.parse(xml).getDocumentElement();
        if (!"feed".equals(Xml.name(root))) throw new IOException("That address is not an OPDS catalog");
        Feed f = new Feed();
        f.title = Xml.text(Xml.child(root, "title"));
        for (Element l : Xml.children(root, "link")) {
            if ("next".equals(l.getAttribute("rel"))) f.next = resolve(url, l.getAttribute("href"));
            if ("search".equals(l.getAttribute("rel"))) f.search = resolve(url, l.getAttribute("href"));
        }
        f.total = number(Xml.child(root, "totalResults"));
        f.perPage = number(Xml.child(root, "itemsPerPage"));
        for (Element x : Xml.children(root, "entry")) {
            Entry e = new Entry();
            e.title = cleanTitle(Xml.text(Xml.child(x, "title")));
            List<String> names = new ArrayList<>();
            for (Element a : Xml.children(x, "author")) {
                String n = Xml.text(Xml.child(a, "name"));
                if (!n.isEmpty()) names.add(n);
            }
            e.authors = String.join(", ", names);
            Element s = Xml.child(x, "summary");
            if (s == null) s = Xml.child(x, "content");
            e.summary = Html.text(Html.text(Xml.text(s)).replaceAll("<[^>]*>", " ")).replaceAll("\\s+", " ").trim();
            String image = null;
            for (Element l : Xml.children(x, "link")) {
                String rel = l.getAttribute("rel"), type = l.getAttribute("type");
                String href = resolve(url, l.getAttribute("href"));
                if (href == null) continue;
                if (rel.startsWith("http://opds-spec.org/acquisition")) {
                    if (type.startsWith("application/epub")) e.downloadUrl = href;
                    else e.otherType = type;
                } else if (rel.equals("http://opds-spec.org/image/thumbnail")) e.thumbUrl = href;
                else if (rel.equals("http://opds-spec.org/image")) image = href;
                else if (type.startsWith("application/atom+xml") && !rel.equals("self") && !rel.equals("alternate")
                        && e.openUrl == null) e.openUrl = href;
            }
            if (e.thumbUrl == null) e.thumbUrl = image;
            Matcher m = FACTS.matcher(e.summary);
            if (m.matches()) { // Kavita puts file facts in front of the description
                e.format = m.group(1) != null ? m.group(1) : m.group(2).startsWith("epub") ? "Epub" : m.group(2);
                e.size = m.group(3) == null ? "" : m.group(3);
                e.summary = m.group(4) == null ? "" : m.group(4).trim();
            }
            f.entries.add(e);
        }
        return f;
    }

    private static final Pattern FACTS = Pattern.compile("(?:Format: (\\w+)|File Type: (\\S+) - ([\\d.,]+ \\w+))(?: Summary: (.*))?");

    /** Without Kavita's reading-progress symbol, and without the series name when the book's own title repeats it. */
    static String cleanTitle(String t) {
        return t.replaceFirst("^[\\u25A0-\\u25FF\\u2B00-\\u2BFF]\\uFE0F?\\s+", "").replaceFirst("^(.+?) - (\\1(?![\\p{L}\\p{N}]).*)$", "$2");
    }

    private static int number(Element e) {
        try { return Math.max(0, Integer.parseInt(Xml.text(e).trim())); } catch (NumberFormatException | NullPointerException x) { return 0; }
    }

    // ---- a random book

    /** A list of books to pick from, of which only the first part has been fetched. */
    static final class Shelf {
        final List<Entry> known;
        final String next;
        final int total, perPage;
        Shelf(Feed f) {
            known = new ArrayList<>(f.entries);
            next = f.next != null && f.next.matches(".*[?&]pageNumber=\\d+.*") && f.perPage > 0 ? f.next : null;
            total = next == null ? known.size() : Math.max(known.size(), f.total);
            perPage = f.perPage;
        }
    }

    /** True for a book, or a series of EPUBs. Lists of lists, comics and PDFs are not. */
    static boolean readable(Entry e) { return e.downloadUrl != null || (e.openUrl != null && e.format.equalsIgnoreCase("Epub")); }

    static Shelf shelf(Feed f) {
        for (Entry e : f.entries) if (readable(e)) return new Shelf(f);
        return null;
    }

    /** Every library that has EPUBs. */
    List<Shelf> shelves() throws IOException {
        List<Entry> lists = feed(home).entries;
        for (Entry e : lists) if (e.openUrl != null && e.openUrl.matches(".*/libraries/?")) { lists = feed(e.openUrl).entries; break; }
        List<Shelf> out = new ArrayList<>();
        IOException problem = null;
        for (Entry e : lists) if (e.openUrl != null) try {
            Shelf s = shelf(feed(e.openUrl));
            if (s != null) out.add(s);
        } catch (IOException x) { problem = x; }
        if (out.isEmpty()) throw problem != null ? problem : new IOException("No EPUBs were found on the server");
        return out;
    }

    /** Every series has the same chance, whichever library it is in. Of a series, the first book is returned. */
    Entry random(List<Shelf> shelves, Random dice, Predicate<Entry> skip) throws IOException {
        int all = 0;
        for (Shelf s : shelves) all += s.total;
        Entry spare = null;
        for (int tries = 0; all > 0 && tries < 12; tries++) {
            int n = dice.nextInt(all), at = 0;
            while (n >= shelves.get(at).total) n -= shelves.get(at++).total;
            Shelf s = shelves.get(at);
            Entry e = null;
            if (n < s.known.size()) e = s.known.get(n);
            else if (s.next != null) {
                List<Entry> page = feed(s.next.replaceFirst("([?&]pageNumber=)\\d+", "$1" + (n / s.perPage + 1))).entries;
                if (n % s.perPage < page.size()) e = page.get(n % s.perPage);
            }
            if (e == null || !readable(e)) continue;
            Entry book = e.downloadUrl != null ? e : firstBook(e);
            if (book == null) continue;
            if (!skip.test(book)) return book;
            spare = book;
        }
        if (spare == null) throw new IOException("No EPUB turned up. Please try again");
        return spare;
    }

    private Entry firstBook(Entry series) throws IOException {
        Map<String, Entry> books = new LinkedHashMap<>();
        for (Entry b : feed(series.openUrl).entries) if (b.downloadUrl != null) {
            books.remove(b.downloadUrl); // Kavita repeats the book you are in at the top; its normal place counts
            books.put(b.downloadUrl, b);
        }
        if (books.isEmpty()) return null;
        Entry b = books.values().iterator().next();
        b.volumes = books.size();
        if (b.summary.isEmpty()) b.summary = series.summary;
        if (b.authors.isEmpty()) b.authors = series.authors;
        if (b.thumbUrl == null) b.thumbUrl = series.thumbUrl;
        return b;
    }

    /** The address of the results for a search, using the catalog's own search description. */
    String searchUrl(Feed feed, String query) throws IOException {
        String q = URLEncoder.encode(query, "UTF-8").replace("+", "%20");
        if (feed.search == null) throw new IOException("This catalog does not offer search");
        if (feed.search.contains("{searchTerms}")) return feed.search.replace("{searchTerms}", q);
        Element d = Xml.parse(get(feed.search, 1 << 20)).getDocumentElement();
        for (Element u : Xml.children(d, "Url")) {
            String t = u.getAttribute("template");
            if (t.contains("{searchTerms}"))
                return resolve(feed.search, t.replace("{searchTerms}", q).replaceAll("\\{[^}]*\\?\\}", ""));
        }
        throw new IOException("This catalog does not offer search");
    }

    static String resolve(String base, String href) {
        if (href == null || href.isEmpty()) return null;
        try {
            // Braces are legal in search templates but not in addresses, so they are kept aside.
            String safe = href.replace("{", "%7B").replace("}", "%7D").replace(" ", "%20");
            String r = new URL(new URL(base), safe).toString();
            return r.startsWith("http") ? r.replace("%7B", "{").replace("%7D", "}") : null;
        } catch (IOException e) {
            return null;
        }
    }

    byte[] get(String url, int limit) throws IOException {
        HttpURLConnection c = open(url);
        try (InputStream in = c.getInputStream()) {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            byte[] buf = new byte[16384];
            for (int n; (n = in.read(buf)) > 0; ) {
                out.write(buf, 0, n);
                if (out.size() > limit) throw new IOException("The server sent too much data");
            }
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }

    /**
     * Downloads to a .part file and renames it at the end, so a broken download never looks like a book.
     * {@code same} is a file with the same name: when its size matches too, it is this book and is used as it is.
     */
    File download(String url, File target, File same, LongConsumer progress) throws IOException {
        File part = new File(target.getPath() + ".part");
        HttpURLConnection c = open(url);
        try {
            long total = c.getContentLengthLong(), done = 0;
            if (same != null && total > 0 && same.length() == total) return same;
            try (InputStream in = c.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                byte[] buf = new byte[65536];
                for (int n; (n = in.read(buf)) > 0; ) {
                    out.write(buf, 0, n);
                    done += n;
                    progress.accept(total > 0 ? done * 100 / total : -1);
                }
                out.getFD().sync();
            }
            if (total > 0 && done != total) throw new IOException("The download was cut short");
            new Epub(part).close(); // refuses error pages and damaged files
            if (!part.renameTo(target)) throw new IOException("Could not save the book");
            return target;
        } finally {
            c.disconnect();
            part.delete();
        }
    }

    private HttpURLConnection open(String url) throws IOException {
        String at = url;
        for (int hop = 0; hop < 6; hop++) {
            HttpURLConnection c = (HttpURLConnection) new URL(at).openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15000);
            c.setReadTimeout(60000);
            c.setRequestProperty("User-Agent", "PalmaReader/1.0");
            if (!user.isEmpty() && sameServer(home, at))
                c.setRequestProperty("Authorization", "Basic " + Base64.getEncoder()
                        .encodeToString((user + ":" + password).getBytes(StandardCharsets.UTF_8)));
            int code = c.getResponseCode();
            if (code >= 200 && code < 300) return c;
            String to = c.getHeaderField("Location");
            c.disconnect();
            if (code >= 300 && code < 400 && to != null) {
                String next = resolve(at, to);
                if (next == null || (at.startsWith("https:") && !next.startsWith("https:")))
                    throw new IOException("The server sent an unsafe redirect");
                at = next;
                continue;
            }
            if (code == 401 || code == 403) throw new IOException("Kavita refused the login or key (" + code + ")");
            if (code == 404) throw new IOException("Not found on the server (404). Is OPDS turned on in Kavita?");
            throw new IOException("The server answered with error " + code);
        }
        throw new IOException("Too many redirects");
    }

    /** The login is only ever sent to the server it was entered for. */
    static boolean sameServer(String a, String b) {
        try {
            URI x = new URI(a.replaceAll("[{} ]", "")), y = new URI(b.replaceAll("[{} ]", ""));
            return x.getScheme().equalsIgnoreCase(y.getScheme()) && x.getHost().equalsIgnoreCase(y.getHost()) && port(x) == port(y);
        } catch (Exception e) {
            return false;
        }
    }

    private static int port(URI u) {
        return u.getPort() >= 0 ? u.getPort() : u.getScheme().equalsIgnoreCase("https") ? 443 : 80;
    }
}
