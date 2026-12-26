package site.kdash.reader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.stream.*;
import java.util.zip.*;

/** Tests for everything that does not need Android. Run through tests/run.sh. */
public class CoreTest {
    static int passed, failed;

    static void eq(String what, Object want, Object got) {
        if (Objects.equals(want, got)) passed++;
        else { failed++; System.out.println("FAIL " + what + "\n  want: " + want + "\n  got:  " + got); }
    }

    static byte[] b(String s) { return s.getBytes(StandardCharsets.UTF_8); }

    public static void main(String[] a) throws Exception {
        if (a.length > 0 && a[0].equals("library")) { library(a); return; }
        if (a.length > 0 && a[0].equals("page")) { page(a); return; }
        lua(); koreader(); opds(); random(); html(); epub();
        System.out.println(passed + " passed, " + failed + " failed");
        if (failed > 0) System.exit(1);
    }

    static final String SIDECAR = "-- we can read Lua syntax here!\nreturn {\n    [\"annotations\"] = {\n        [1] = {\n"
            + "            [\"text\"] = \"a \\\"quote\\\"\\\nnext\",\n        },\n    },\n    [\"doc_props\"] = {\n        [\"authors\"] = \"A One\\\nB Two\",\n"
            + "        [\"title\"] = \"Caf\u00e9 \\\\ Night\",\n    },\n    [\"last_xpointer\"] = \"/body/DocFragment[12]/body/div[2]/p[14]/text()[1].120\",\n"
            + "    [\"partial_md5_checksum\"] = \"ABC123\",\n    [\"percent_finished\"] = 0.43210000000000004,\n    [\"neg\"] = -1.5e-05,\n"
            + "    [\"flag\"] = false,\n    [\"list\"] = { \"x\", \"y\" },\n    [\"summary\"] = {\n        [\"status\"] = \"complete\",\n    },\n}\n";

    static void lua() throws Exception {
        Map<String, Object> m = Lua.parse(b(SIDECAR));
        eq("lua title", "Caf\u00e9 \\ Night", Lua.str(Lua.table(m, "doc_props"), "title"));
        eq("lua quote", "a \"quote\"\nnext", Lua.str(Lua.table(Lua.table(m, "annotations"), "1"), "text"));
        eq("lua exponent", -1.5e-05, Lua.num(m, "neg", 0));
        eq("lua list", "y", Lua.str(Lua.table(m, "list"), "2"));
        eq("lua bool", false, m.get("flag"));
        for (String bad : new String[]{"", "return", "return {", "return { [\"a\"] = os.exit() }", "return { [\"a\"] = \"x"})
            try { Lua.parse(b(bad)); eq("rejects " + bad, "error", "accepted"); } catch (IOException e) { passed++; }
    }

    static void koreader() throws Exception {
        Path dir = Files.createTempDirectory("prtest");
        Path book = dir.resolve("Books/My.Book.epub");
        Files.createDirectories(dir.resolve("Books/My.Book.sdr"));
        byte[] data = new byte[300000];
        new Random(1).nextBytes(data);
        Files.write(book, data);
        Path side = dir.resolve("Books/My.Book.sdr/metadata.epub.lua");
        Files.write(side, b(SIDECAR));
        File ko = dir.resolve("koreader").toFile();
        KoReader.Progress p = KoReader.forBook(book.toFile(), ko);
        eq("sidecar found", true, p != null);
        eq("percent", 0.43210000000000004, p.percent);
        eq("finished", true, p.finished);
        eq("authors", "A One, B Two", p.authors);
        eq("fragment", 11, p.fragment());
        eq("path", "/div[2]/p[14]/text()[1].120", p.path());
        p.xpointer = "/body/DocFragment[3].0";
        eq("bare fragment", 2, p.fragment());
        p.xpointer = "/body/p[3]";
        eq("no fragment", -1, p.fragment());

        // Newer copy in the central folder wins.
        Path central = Paths.get(ko.getPath() + "/docsettings" + dir + "/Books/My.Book.sdr/metadata.epub.lua");
        Files.createDirectories(central.getParent());
        Files.write(central, b(SIDECAR.replace("0.43210000000000004", "0.9")));
        central.toFile().setLastModified(side.toFile().lastModified() + 60000);
        eq("newest wins", 0.9, KoReader.forBook(book.toFile(), ko).percent);

        java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
        for (int at : new int[]{0, 1024, 4096, 16384, 65536, 262144}) md.update(data, at, 1024);
        StringBuilder want = new StringBuilder();
        for (byte x : md.digest()) want.append(String.format("%02x", x & 255));
        eq("partial md5", want.toString(), KoReader.partialMd5(book.toFile()));

        Files.createDirectories(ko.toPath().resolve("settings"));
        Files.write(ko.toPath().resolve("settings/opds.lua"), b("return { [\"servers\"] = { { [\"title\"] = \"Lib\", "
                + "[\"url\"] = \"https://k.test/api/opds/KEY/libraries/1\", [\"username\"] = \"me\" }, { [\"title\"] = \"G\", [\"url\"] = \"https://x.test/\" } } }"));
        List<KoReader.Server> s = KoReader.servers(ko);
        eq("one kavita server", 1, s.size());
        eq("server user", "me", s.get(0).user);
    }

    static void opds() throws Exception {
        String base = "https://k.test/api/opds/KEY/series/5";
        String feed = "<?xml version=\"1.0\" encoding=\"utf-8\"?><feed xmlns=\"http://www.w3.org/2005/Atom\"><title>S</title>"
                + "<link rel=\"next\" href=\"/api/opds/KEY/series/5?pageNumber=2\" type=\"application/atom+xml\"/>"
                + "<link rel=\"search\" type=\"application/opensearchdescription+xml\" href=\"/api/opds/KEY/search\"/>"
                + "<entry><title>Vol 1</title><author><name>A</name></author><author><name>B</name></author><summary>Nice &amp;amp; &lt;b&gt;short&lt;/b&gt;</summary>"
                + "<link rel=\"http://opds-spec.org/image\" type=\"image/jpeg\" href=\"/api/image/c?id=1&amp;apiKey=KEY\"/>"
                + "<link rel=\"http://opds-spec.org/acquisition/open-access\" type=\"application/epub+zip\" href=\"/api/opds/KEY/series/5/volume/1/chapter/1/download/A%20B.epub\"/></entry>"
                + "<entry><title>Cat</title><link rel=\"subsection\" type=\"application/atom+xml;profile=opds-catalog;kind=navigation\" href=\"/api/opds/KEY/libraries\"/></entry>"
                + "<entry><title>Pdf</title><link rel=\"http://opds-spec.org/acquisition/open-access\" type=\"application/pdf\" href=\"/x.pdf\"/></entry></feed>";
        Opds.Feed f = Opds.parse(b(feed), base);
        eq("entries", 3, f.entries.size());
        eq("next", "https://k.test/api/opds/KEY/series/5?pageNumber=2", f.next);
        eq("download", "https://k.test/api/opds/KEY/series/5/volume/1/chapter/1/download/A%20B.epub", f.entries.get(0).downloadUrl);
        eq("authors", "A, B", f.entries.get(0).authors);
        eq("summary", "Nice & short", f.entries.get(0).summary);
        eq("category", "https://k.test/api/opds/KEY/libraries", f.entries.get(1).openUrl);
        eq("pdf refused", null, f.entries.get(2).downloadUrl);
        eq("pdf type", "application/pdf", f.entries.get(2).otherType);
        eq("root", "https://k.test/api/opds/KEY", Opds.root("https://k.test/api/opds/KEY/libraries/1?x=1"));
        eq("key hidden", "GET https://k.test/api/opds/\u2026/x", Opds.redact("GET https://k.test/api/opds/KEY/x"));
        eq("template", "https://k.test/s?query={searchTerms}", Opds.resolve(base, "/s?query={searchTerms}"));
        eq("same server", true, Opds.sameServer("https://k.test/a", "https://K.test:443/b"));
        eq("other host", false, Opds.sameServer("https://k.test/a", "https://evil.test/b"));
        eq("downgrade", false, Opds.sameServer("https://k.test/a", "http://k.test/b"));
        eq("no javascript links", null, Opds.resolve(base, "javascript:alert(1)"));
    }

    static Opds.Entry entry(String title, String format, String open, String download) {
        Opds.Entry e = new Opds.Entry();
        e.title = title; e.format = format; e.openUrl = open; e.downloadUrl = download;
        return e;
    }

    /** A pretend Kavita: one library of 45 book series over three pages, one of comics, and one mixed. */
    static class FakeKavita extends Opds {
        int asked;
        FakeKavita() { super("https://k.test/api/opds/KEY", "", ""); }
        @Override Feed feed(String url) throws IOException {
            asked++;
            Feed f = new Feed();
            String p = url.replace("https://k.test/api/opds/KEY", "");
            java.util.regex.Matcher m = java.util.regex.Pattern.compile("/libraries/(\\d)(?:\\?pageNumber=(\\d+))?").matcher(p);
            if (p.isEmpty()) { f.entries.add(entry("On deck", "", url + "/on-deck", null)); f.entries.add(entry("Libraries", "", url + "/libraries", null)); }
            else if (p.equals("/libraries")) for (int i = 1; i <= 4; i++) f.entries.add(entry("L" + i, "", url + "/" + i, null));
            else if (p.startsWith("/libraries/4")) throw new IOException("no access");
            else if (m.matches()) {
                int lib = Integer.parseInt(m.group(1)), page = m.group(2) == null ? 1 : Integer.parseInt(m.group(2)), all = lib == 1 ? 45 : 5;
                for (int i = (page - 1) * 20; i < Math.min(all, page * 20); i++)
                    f.entries.add(entry("S" + lib + "-" + i, lib == 1 || (lib == 3 && i > 0) ? "Epub" : "Archive", "https://k.test/api/opds/KEY/series/" + lib + "-" + i, null));
                f.total = all; f.perPage = 20;
                if (page * 20 < all) f.next = "https://k.test/api/opds/KEY/libraries/" + lib + "?pageNumber=" + (page + 1);
            } else if (p.startsWith("/series/")) {
                if (p.endsWith("3-1")) return f; // an empty series
                f.entries.add(entry("Continue Reading from: two", "Epub", null, url + "/2"));
                f.entries.add(entry("one", "Epub", null, url + "/1"));
                f.entries.add(entry("two", "Epub", null, url + "/2"));
            } else throw new IOException("unexpected " + url);
            return f;
        }
    }

    static void random() throws Exception {
        FakeKavita k = new FakeKavita();
        List<Opds.Shelf> shelves = k.shelves();
        eq("only libraries with books, and one broken library is no problem", 2, shelves.size());
        eq("size of a long library", 45, shelves.get(0).total);
        Set<String> seen = new HashSet<>();
        Random dice = new Random(3);
        for (int i = 0; i < 2000; i++) {
            Opds.Entry e = k.random(shelves, dice, x -> false);
            if (!e.title.equals("one") || e.volumes != 2) { eq("first book of a series", "one of 2", e.title + " of " + e.volumes); break; }
            seen.add(e.downloadUrl);
        }
        eq("every readable series can come up", 48, seen.size()); // 45, and 3 of the mixed library
        k.asked = 0;
        k.random(shelves, dice, x -> false);
        eq("a pick takes few requests", true, k.asked <= 6);
        String first = k.random(shelves, new Random(5), x -> false).downloadUrl;
        eq("no repeats", false, first.equals(k.random(shelves, new Random(5), x -> x.downloadUrl.equals(first)).downloadUrl));
        eq("everything seen already still gives a book", true, k.random(shelves, dice, x -> true) != null);
        Opds.Feed lists = new Opds.Feed();
        lists.entries.add(entry("Collection", "", "https://k.test/c", null));
        eq("no random from a list of lists", null, Opds.shelf(lists));

        eq("progress symbol", "Goth", Opds.cleanTitle("\u2b58 Goth"));
        eq("repeated series name", "Space Cats 1: Up", Opds.cleanTitle("\u25d4 Space Cats - Space Cats 1: Up"));
        eq("one-book series", "Goth", Opds.cleanTitle("Goth - Goth"));
        eq("only whole names count", "A - Another", Opds.cleanTitle("A - Another"));
        eq("normal title", "Re:Zero - Volume 2", Opds.cleanTitle("Re:Zero - Volume 2"));
        String x = "<feed xmlns=\"http://www.w3.org/2005/Atom\" xmlns:o=\"http://a9.com/-/spec/opensearch/1.1/\"><o:totalResults>45</o:totalResults><o:itemsPerPage>20</o:itemsPerPage>"
                + "<entry><title>S</title><summary>Format: Epub     Summary: Nice.</summary></entry><entry><title>B</title><summary>File Type: epub+zip - 909.74 KB</summary></entry>"
                + "<entry><title>C</title><summary>Browse by Libraries</summary></entry></feed>";
        Opds.Feed f = Opds.parse(b(x), "https://k.test/");
        eq("totals", "45/20", f.total + "/" + f.perPage);
        eq("series facts", "Epub|Nice.", f.entries.get(0).format + "|" + f.entries.get(0).summary);
        eq("file facts", "Epub|909.74 KB|", f.entries.get(1).format + "|" + f.entries.get(1).size + "|" + f.entries.get(1).summary);
        eq("numbered characters in a description", "a\u2014b & c", Opds.parse(b("<feed><entry><title>x</title><summary>a&amp;#8212;b &amp;amp; &amp;lt;i&amp;gt;c</summary></entry></feed>"), "https://k.test/").entries.get(0).summary);
        eq("other text stays", "|Browse by Libraries", f.entries.get(2).format + "|" + f.entries.get(2).summary);
    }

    static void html() {
        Html.Page p = Html.prepare(b("<?xml version='1.0'?><!DOCTYPE html PUBLIC \"x\" \"y\"><html xmlns=\"http://www.w3.org/1999/xhtml\"><head><title/></head>"
                + "<body><p>A&nbsp;b &amp; c&mdash;d<script>evil()</script></p></body></html>"), "<style>x</style>");
        eq("xhtml kept", true, p.xhtml);
        eq("script gone", false, p.text.contains("evil"));
        eq("entities", true, p.text.contains("A\u00a0b &amp; c\u2014d"));
        eq("style added", true, p.text.contains("<style>x</style></head>"));
        eq("broken becomes html", false, Html.prepare(b("<html><head></head><body><p>x<br>y</body></html>"), "").xhtml);
        eq("fragment wrapped", true, Html.prepare(b("<p>hi</p>"), "").text.contains("<body><p>hi</p></body>"));
        eq("plain", "Tom & \u201cJo\u201d", Html.plain(b("<html><body><p>Tom &amp; <i>&#8220;Jo&#x201d;</i></p></body></html>")).trim());
    }

    static File makeEpub() throws IOException {
        File f = File.createTempFile("prtest", ".epub");
        try (ZipOutputStream z = new ZipOutputStream(new FileOutputStream(f))) {
            String[][] files = {
                {"META-INF/container.xml", "<container xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles><rootfile full-path=\"OEBPS/c.opf\"/></rootfiles></container>"},
                {"OEBPS/c.opf", "<package xmlns=\"http://www.idpf.org/2007/opf\"><metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:title>T</dc:title><dc:creator>A</dc:creator>"
                    + "<meta name=\"calibre:series\" content=\"S\"/><meta name=\"calibre:series_index\" content=\"2.0\"/><meta name=\"cover\" content=\"i\"/></metadata><manifest>"
                    + "<item id=\"a\" href=\"Text/a%20b.xhtml\" media-type=\"application/xhtml+xml\"/><item id=\"b\" href=\"Text/b.xhtml\" media-type=\"application/xhtml+xml\"/>"
                    + "<item id=\"i\" href=\"i.jpg\" media-type=\"image/jpeg\"/><item id=\"n\" href=\"toc.ncx\" media-type=\"application/x-dtbncx+xml\"/></manifest>"
                    + "<spine toc=\"n\"><itemref idref=\"a\"/><itemref idref=\"b\"/></spine></package>"},
                {"OEBPS/toc.ncx", "<!DOCTYPE ncx PUBLIC \"-//NISO//DTD ncx 2005-1//EN\" \"http://localhost:1/ncx.dtd\"><ncx xmlns=\"http://www.daisy.org/z3986/2005/ncx/\"><navMap><navPoint><navLabel><text>One</text></navLabel>"
                    + "<content src=\"Text/a%20b.xhtml\"/><navPoint><navLabel><text>Sub</text></navLabel><content src=\"Text/b.xhtml#x\"/></navPoint></navPoint></navMap></ncx>"},
                {"OEBPS/Text/a b.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><p>One two</p><p>Don\u2019t  stop</p></body></html>"},
                {"OEBPS/Text/b.xhtml", "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><p>b</p></body></html>"}, {"OEBPS/i.jpg", "x"}};
            for (String[] e : files) { z.putNextEntry(new ZipEntry(e[0])); z.write(b(e[1])); z.closeEntry(); }
        }
        return f;
    }

    static void epub() throws Exception {
        try (Epub e = new Epub(makeEpub())) {
            eq("title", "T", e.title);
            eq("series", "S 2", e.series + " " + e.seriesIndex);
            eq("cover", "OEBPS/i.jpg", e.coverPath);
            eq("spine", Arrays.asList("OEBPS/Text/a b.xhtml", "OEBPS/Text/b.xhtml"), e.spine);
            eq("toc", "One0 Sub1x", e.toc.get(0).title + e.toc.get(0).depth + " " + e.toc.get(1).title + e.toc.get(1).depth + e.toc.get(1).fragment);
            eq("toc index", 1, e.tocIndexFor(1));
            List<Epub.Hit> h = e.search(0, "don't stop", 9);
            eq("search hits", 1, h.size());
            eq("search position", 6, h.get(0).charIndex);
            double[] l = e.locate(e.percentAt(1, 0.5));
            eq("locate", 1.0, l[0]);
            eq("locate fraction", true, Math.abs(l[1] - 0.5) < 1e-9);
        }
        eq("resolve", "a/c/d e.html", Epub.resolve("a/b/x.html", "../c/d%20e.html"));
        eq("resolve cannot escape", "etc/passwd", Epub.resolve("a/x", "../../../etc/passwd"));
    }

    /** Opens real books (read-only) and reports the ones that fail. */
    static void library(String[] a) throws Exception {
        int limit = Integer.parseInt(a[2]);
        List<Path> books;
        try (Stream<Path> s = Files.walk(Paths.get(a[1]))) { books = s.filter(p -> p.toString().endsWith(".epub")).collect(Collectors.toList()); }
        Collections.shuffle(books, new Random(7));
        int ok = 0, noToc = 0, noCover = 0, html = 0, chapters = 0;
        long t0 = System.nanoTime();
        List<Path> pick = books.subList(0, Math.min(limit, books.size()));
        for (Path p : pick) {
            try (Epub e = new Epub(p.toFile())) {
                if (e.toc.isEmpty()) noToc++;
                if (e.coverPath == null) noCover++;
                for (String c : e.spine) { chapters++; if (!Html.prepare(e.read(c), "").xhtml) html++; }
                ok++;
            } catch (Exception x) { System.out.println("could not read a book: " + x.getMessage()); }
        }
        System.out.printf("%d of %d sampled books opened (%d in library), %d without contents, %d without a cover, %d of %d chapters need forgiving mode, %.1fs%n",
                ok, pick.size(), books.size(), noToc, noCover, html, chapters, (System.nanoTime() - t0) / 1e9);
    }

    /** Writes the longest chapter of a real book, as the app would serve it, for the page engine test. */
    static void page(String[] a) throws Exception {
        List<Path> books;
        try (Stream<Path> s = Files.walk(Paths.get(a[1]))) { books = s.filter(p -> p.toString().endsWith(".epub")).collect(Collectors.toList()); }
        Collections.shuffle(books, new Random(7));
        Path out = Paths.get(a[2]);
        int n = 0;
        for (Path p : books.subList(0, Math.min(60, books.size()))) try (Epub e = new Epub(p.toFile())) {
            String best = null; int size = 0;
            for (String c : e.spine) { int l = e.read(c).length; if (l > size) { size = l; best = c; } }
            if (best == null || size < 30000) continue;
            Html.Page h = Html.prepare(e.read(best), "");
            Files.write(out.resolve("real" + n++ + (h.xhtml ? ".xhtml" : ".html")), b(h.text));
            if (n == 12) break;
        } catch (IOException ignored) { }
        Files.write(out.resolve("style.css"), b(new Style().css()));
    }
}
