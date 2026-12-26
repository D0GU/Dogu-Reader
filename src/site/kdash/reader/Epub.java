package site.kdash.reader;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

/** An open EPUB: metadata, reading order, contents, and access to the files inside. */
final class Epub implements Closeable {
    static final class TocItem {
        final String title, path, fragment;
        final int depth;
        TocItem(String title, String path, String fragment, int depth) {
            this.title = title; this.path = path; this.fragment = fragment; this.depth = depth;
        }
    }

    static final class Hit {
        final int spine, charIndex; // charIndex counts non-space characters from the start of the chapter
        final String snippet;
        Hit(int spine, int charIndex, String snippet) { this.spine = spine; this.charIndex = charIndex; this.snippet = snippet; }
    }

    String title = "", author = "", series = "", seriesIndex = "", language = "";
    String coverPath;
    final List<String> spine = new ArrayList<>();
    final List<TocItem> toc = new ArrayList<>();

    private final ZipFile zip;
    private final Map<String, String> lower = new HashMap<>();
    private final Map<String, String> types = new HashMap<>();
    private long[] before; // before[i] = size of all chapters ahead of i; last = total

    Epub(File file) throws IOException {
        zip = new ZipFile(file);
        try {
            zip.stream().forEach(e -> lower.put(e.getName().toLowerCase(Locale.ROOT), e.getName()));
            load();
        } catch (IOException | RuntimeException e) {
            zip.close();
            throw e instanceof IOException ? (IOException) e : new IOException("Not a readable EPUB", e);
        }
    }

    private void load() throws IOException {
        if (has("META-INF/rights.xml") && has("META-INF/encryption.xml")) throw new IOException("This book is copy-protected, so only the shop's own app can open it");
        Element rootfile = Xml.find(Xml.parse(read("META-INF/container.xml")), "rootfile");
        if (rootfile == null) throw new IOException("Not an EPUB: no package file");
        String opfPath = rootfile.getAttribute("full-path");
        Element pkg = Xml.parse(read(opfPath)).getDocumentElement();

        Map<String, String> hrefs = new HashMap<>();
        String nav = null;
        Element manifest = Xml.child(pkg, "manifest");
        for (Element i : Xml.children(manifest, "item")) {
            String path = resolve(opfPath, i.getAttribute("href"));
            hrefs.put(i.getAttribute("id"), path);
            types.put(path, i.getAttribute("media-type"));
            String props = " " + i.getAttribute("properties") + " ";
            if (props.contains(" nav ")) nav = path;
            if (props.contains(" cover-image ")) coverPath = path;
        }
        readMetadata(Xml.child(pkg, "metadata"), hrefs);
        if (coverPath == null || !has(coverPath)) {
            coverPath = null;
            for (String p : new java.util.TreeSet<>(types.keySet())) // no cover named: an image called "cover" will do
                if (coverPath == null && types.get(p).startsWith("image/") && p.toLowerCase(Locale.ROOT).matches(".*cover[^/]*$") && has(p)) coverPath = p;
        }

        Element sp = Xml.child(pkg, "spine");
        for (Element r : Xml.children(sp, "itemref")) {
            String p = hrefs.get(r.getAttribute("idref"));
            if (p != null) spine.add(p);
        }
        if (spine.isEmpty()) throw new IOException("This EPUB has no chapters");
        before = new long[spine.size() + 1];
        for (int i = 0; i < spine.size(); i++) {
            ZipEntry e = entry(spine.get(i));
            before[i + 1] = before[i] + (e == null ? 1 : Math.max(1, e.getSize()));
        }

        String ncx = sp == null ? null : hrefs.get(sp.getAttribute("toc"));
        if (ncx == null) for (Map.Entry<String, String> t : types.entrySet())
            if ("application/x-dtbncx+xml".equals(t.getValue())) ncx = t.getKey();
        try { if (nav != null) readNav(nav); } catch (IOException | RuntimeException ignored) { toc.clear(); }
        try { if (toc.isEmpty() && ncx != null) readNcx(ncx); } catch (IOException | RuntimeException ignored) { }
    }

    private void readMetadata(Element md, Map<String, String> hrefs) {
        if (md == null) return;
        List<String> authors = new ArrayList<>();
        for (Element e : Xml.children(md, null)) {
            String v = Xml.text(e);
            switch (Xml.name(e)) {
                case "title": if (title.isEmpty()) title = v; break;
                case "creator": if (!v.isEmpty() && !authors.contains(v)) authors.add(v); break;
                case "language": if (language.isEmpty()) language = v; break;
                case "meta":
                    String content = e.getAttribute("content").trim();
                    switch (e.getAttribute("name")) {
                        case "calibre:series": series = content; break;
                        case "calibre:series_index": seriesIndex = content; break;
                        case "cover": if (coverPath == null) coverPath = hrefs.get(content); break;
                        default:
                    }
                    String prop = e.getAttribute("property");
                    if (prop.equals("belongs-to-collection") && series.isEmpty()) series = v;
                    if (prop.equals("group-position") && seriesIndex.isEmpty()) seriesIndex = v;
                    break;
                default:
            }
        }
        author = String.join(", ", authors);
        seriesIndex = seriesIndex.replaceAll("\\.0+$", "");
        String type = coverPath == null ? null : types.get(coverPath);
        if (type != null && type.contains("html")) coverPath = null;
    }

    private void readNav(String path) throws IOException {
        Document d = Xml.parse(new org.xml.sax.InputSource(new java.io.StringReader(
                Html.prepare(read(path), "").text)));
        Element nav = findToc(d.getDocumentElement());
        if (nav != null) navList(path, Xml.child(nav, "ol"), 0);
    }

    private static Element findToc(Element e) {
        if (Xml.name(e).equals("nav")) {
            String t = e.getAttributeNS("http://www.idpf.org/2007/ops", "type");
            if (t.contains("toc") || e.getAttribute("role").equals("doc-toc")) return e;
        }
        for (Element c : Xml.children(e, null)) {
            Element r = findToc(c);
            if (r != null) return r;
        }
        return null;
    }

    private void navList(String base, Element ol, int depth) {
        for (Element li : Xml.children(ol, "li")) {
            Element a = Xml.child(li, "a");
            if (a == null) a = Xml.child(li, "span");
            if (a != null) addToc(base, Xml.text(a), a.getAttribute("href"), depth);
            navList(base, Xml.child(li, "ol"), depth + 1);
        }
    }

    private void readNcx(String path) throws IOException {
        ncxList(path, Xml.find(Xml.parse(read(path)), "navMap"), 0);
    }

    private void ncxList(String base, Element parent, int depth) {
        for (Element p : Xml.children(parent, "navPoint")) {
            Element c = Xml.child(p, "content");
            addToc(base, Xml.text(Xml.child(p, "navLabel")), c == null ? "" : c.getAttribute("src"), depth);
            ncxList(base, p, depth + 1);
        }
    }

    private void addToc(String base, String title, String href, int depth) {
        if (title.isEmpty()) return;
        int h = href.indexOf('#');
        String file = h < 0 ? href : href.substring(0, h);
        toc.add(new TocItem(title, file.isEmpty() ? (h < 0 ? null : base) : resolve(base, file),
                h < 0 ? "" : unescape(href.substring(h + 1)), depth));
    }

    /** Index of the chapter with this path, or -1. */
    int spineIndex(String path) {
        return path == null ? -1 : spine.indexOf(path);
    }

    /** The last contents entry at or before this chapter, or -1. */
    int tocIndexFor(int spineIndex) {
        int best = -1, bestSpine = -1;
        for (int i = 0; i < toc.size(); i++) {
            int s = spineIndex(toc.get(i).path);
            if (s >= 0 && s <= spineIndex && s > bestSpine) { best = i; bestSpine = s; }
        }
        return best;
    }

    double percentAt(int spineIndex, double fraction) {
        return (before[spineIndex] + fraction * (before[spineIndex + 1] - before[spineIndex])) / before[spine.size()];
    }

    /** Turns a whole-book fraction into {chapter, fraction inside that chapter}. */
    double[] locate(double percent) {
        double at = Math.max(0, Math.min(1, percent)) * before[spine.size()];
        for (int i = 0; i < spine.size(); i++)
            if (at < before[i + 1]) return new double[]{i, (at - before[i]) / (before[i + 1] - before[i])};
        return new double[]{spine.size() - 1, 1};
    }

    List<Hit> search(int spineIndex, String query, int limit) throws IOException {
        List<Hit> hits = new ArrayList<>();
        String q = query.trim().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ").replace('\u2019', '\'');
        if (q.isEmpty()) return hits;
        String text = Html.plain(read(spine.get(spineIndex)));
        // One space per run of spaces, remembering how many real characters came before each position.
        StringBuilder sb = new StringBuilder(text.length());
        int[] count = new int[text.length() + 1];
        int seen = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            boolean space = Html.isSpace(c);
            if (space && (sb.length() == 0 || sb.charAt(sb.length() - 1) == ' ')) continue;
            count[sb.length()] = seen;
            sb.append(space ? ' ' : c);
            if (!space) seen++;
        }
        StringBuilder low = new StringBuilder(sb.length());
        for (int i = 0; i < sb.length(); i++) { // per character, so positions never shift
            char c = Character.toLowerCase(sb.charAt(i));
            low.append(c == '\u2019' ? '\'' : c);
        }
        for (int at = low.indexOf(q); at >= 0 && hits.size() < limit; at = low.indexOf(q, at + q.length())) {
            int a = Math.max(0, at - 40), b = Math.min(sb.length(), at + q.length() + 60);
            hits.add(new Hit(spineIndex, count[at], (a > 0 ? "\u2026" : "") + sb.substring(a, b).trim() + "\u2026"));
        }
        return hits;
    }

    private ZipEntry entry(String path) {
        ZipEntry e = zip.getEntry(path);
        if (e == null) {
            String real = lower.get(path.toLowerCase(Locale.ROOT));
            if (real != null) e = zip.getEntry(real);
        }
        return e;
    }

    boolean has(String path) { return entry(path) != null; }

    byte[] read(String path) throws IOException {
        ZipEntry e = entry(path);
        if (e == null) throw new IOException("Missing from the book: " + path);
        return Xml.readAll(zip.getInputStream(e));
    }

    String type(String path) {
        String p = path.toLowerCase(Locale.ROOT);
        if (p.endsWith(".css")) return "text/css";
        if (p.endsWith(".png")) return "image/png";
        if (p.endsWith(".jpg") || p.endsWith(".jpeg")) return "image/jpeg";
        if (p.endsWith(".gif")) return "image/gif";
        if (p.endsWith(".webp")) return "image/webp";
        if (p.endsWith(".svg")) return "image/svg+xml";
        if (p.endsWith(".ttf")) return "font/ttf";
        if (p.endsWith(".otf")) return "font/otf";
        if (p.endsWith(".woff")) return "font/woff";
        if (p.endsWith(".woff2")) return "font/woff2";
        String t = types.get(path);
        return t == null || t.isEmpty() ? "application/octet-stream" : t;
    }

    static String unescape(String s) {
        try { return URLDecoder.decode(s.replace("+", "%2B"), "UTF-8"); }
        catch (Exception e) { return s; }
    }

    static String resolve(String base, String href) {
        String h = unescape(href);
        String full = h.startsWith("/") ? h.substring(1) : base.substring(0, base.lastIndexOf('/') + 1) + h;
        List<String> out = new ArrayList<>();
        for (String part : full.split("/")) {
            if (part.equals("..")) { if (!out.isEmpty()) out.remove(out.size() - 1); }
            else if (!part.isEmpty() && !part.equals(".")) out.add(part);
        }
        return String.join("/", out);
    }

    @Override public void close() {
        try { zip.close(); } catch (IOException ignored) { }
    }
}
