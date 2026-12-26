package site.kdash.reader;

import java.io.IOException;
import java.io.StringReader;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.xml.sax.InputSource;

/** Cleans up a chapter for the WebView, and pulls its plain text out for searching. */
final class Html {
    private Html() {}

    private static final Pattern XML_DECL = Pattern.compile("^\\s*<\\?xml[^>]*\\?>");
    private static final Pattern ENCODING = Pattern.compile("encoding\\s*=\\s*[\"']([A-Za-z0-9_.:-]+)[\"']");
    private static final Pattern DOCTYPE = Pattern.compile("<!DOCTYPE[^>\\[]*(\\[.*?\\]\\s*)?>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern SCRIPT = Pattern.compile("<script\\b[^>]*?(/>|>.*?</script\\s*>)",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern ENTITY = Pattern.compile("&([A-Za-z][A-Za-z0-9]*);");
    private static final Pattern HEAD_END = Pattern.compile("</head\\s*>", Pattern.CASE_INSENSITIVE);
    private static final Pattern BODY_START = Pattern.compile("<body\\b", Pattern.CASE_INSENSITIVE);

    private static final Map<String, Integer> ENTITIES = new HashMap<>();
    static {
        // Latin-1 entities are consecutive from U+00A0; the rest are the ones books really use.
        String latin = "nbsp iexcl cent pound curren yen brvbar sect uml copy ordf laquo not shy reg macr deg plusmn sup2 "
                + "sup3 acute micro para middot cedil sup1 ordm raquo frac14 frac12 frac34 iquest Agrave Aacute Acirc "
                + "Atilde Auml Aring AElig Ccedil Egrave Eacute Ecirc Euml Igrave Iacute Icirc Iuml ETH Ntilde Ograve "
                + "Oacute Ocirc Otilde Ouml times Oslash Ugrave Uacute Ucirc Uuml Yacute THORN szlig agrave aacute "
                + "acirc atilde auml aring aelig ccedil egrave eacute ecirc euml igrave iacute icirc iuml eth ntilde "
                + "ograve oacute ocirc otilde ouml divide oslash ugrave uacute ucirc uuml yacute thorn yuml";
        int c = 0xA0;
        for (String n : latin.split(" ")) ENTITIES.put(n, c++);
        Object[] more = {"OElig", 0x152, "oelig", 0x153, "Scaron", 0x160, "scaron", 0x161, "Yuml", 0x178, "circ", 0x2C6,
                "tilde", 0x2DC, "ensp", 0x2002, "emsp", 0x2003, "thinsp", 0x2009, "zwnj", 0x200C, "zwj", 0x200D,
                "ndash", 0x2013, "mdash", 0x2014, "lsquo", 0x2018, "rsquo", 0x2019, "sbquo", 0x201A, "ldquo", 0x201C,
                "rdquo", 0x201D, "bdquo", 0x201E, "dagger", 0x2020, "Dagger", 0x2021, "bull", 0x2022, "hellip", 0x2026,
                "permil", 0x2030, "prime", 0x2032, "Prime", 0x2033, "lsaquo", 0x2039, "rsaquo", 0x203A, "euro", 0x20AC,
                "trade", 0x2122, "larr", 0x2190, "uarr", 0x2191, "rarr", 0x2192, "darr", 0x2193, "harr", 0x2194,
                "minus", 0x2212, "infin", 0x221E, "ne", 0x2260, "le", 0x2264, "ge", 0x2265, "hearts", 0x2665,
                "spades", 0x2660, "clubs", 0x2663, "diams", 0x2666, "loz", 0x25CA, "alpha", 0x3B1, "beta", 0x3B2,
                "gamma", 0x3B3, "delta", 0x3B4, "pi", 0x3C0, "sigma", 0x3C3, "omega", 0x3C9, "Omega", 0x3A9};
        for (int i = 0; i < more.length; i += 2) ENTITIES.put((String) more[i], (Integer) more[i + 1]);
    }

    /** A chapter ready to show: XHTML when it is well formed, otherwise forgiving HTML. */
    static final class Page {
        final String text;
        final boolean xhtml;
        Page(String text, boolean xhtml) { this.text = text; this.xhtml = xhtml; }
        String mime() { return xhtml ? "application/xhtml+xml" : "text/html"; }
    }

    static String decode(byte[] b) {
        if (b.length >= 3 && (b[0] & 255) == 0xEF && (b[1] & 255) == 0xBB && (b[2] & 255) == 0xBF)
            return new String(b, 3, b.length - 3, StandardCharsets.UTF_8);
        if (b.length >= 2 && (b[0] & 255) == 0xFE && (b[1] & 255) == 0xFF) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16BE);
        if (b.length >= 2 && (b[0] & 255) == 0xFF && (b[1] & 255) == 0xFE) return new String(b, 2, b.length - 2, StandardCharsets.UTF_16LE);
        Charset cs = StandardCharsets.UTF_8;
        String start = new String(b, 0, Math.min(b.length, 200), StandardCharsets.ISO_8859_1);
        Matcher decl = XML_DECL.matcher(start);
        if (decl.find()) {
            Matcher m = ENCODING.matcher(decl.group());
            if (m.find()) try { cs = Charset.forName(m.group(1)); } catch (IllegalArgumentException ignored) { }
        }
        return new String(b, cs);
    }

    static Page prepare(byte[] raw, String headExtra) {
        String s = clean(raw);
        boolean ok = wellFormed(s);
        Matcher m = HEAD_END.matcher(s);
        if (m.find()) {
            s = s.substring(0, m.start()) + headExtra + s.substring(m.start());
        } else {
            Matcher b = BODY_START.matcher(s);
            if (b.find()) s = s.substring(0, b.start()) + "<head>" + headExtra + "</head>" + s.substring(b.start());
            else { s = "<html><head>" + headExtra + "</head><body>" + s + "</body></html>"; ok = false; }
        }
        return ok ? new Page(s, true) : new Page("<!DOCTYPE html>\n" + s, false);
    }

    private static String clean(byte[] raw) {
        String s = decode(raw);
        s = XML_DECL.matcher(s).replaceFirst("");
        s = DOCTYPE.matcher(s).replaceFirst("");
        s = SCRIPT.matcher(s).replaceAll("");
        return entities(s, false).trim();
    }

    private static boolean wellFormed(String s) {
        try {
            org.w3c.dom.Element root = Xml.parse(new InputSource(new StringReader(s))).getDocumentElement();
            return "html".equals(Xml.name(root)) && "http://www.w3.org/1999/xhtml".equals(root.getNamespaceURI());
        } catch (IOException | RuntimeException e) {
            return false;
        }
    }

    /** Replaces named entities by characters. Markup-significant ones only when {@code all} is set. */
    static String entities(String s, boolean all) {
        if (s.indexOf('&') < 0) return s;
        Matcher m = ENTITY.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            Integer c = ENTITIES.get(m.group(1));
            String r = c != null ? String.valueOf((char) c.intValue()) : m.group();
            if (all) switch (m.group(1)) {
                case "amp": r = "&"; break;
                case "lt": r = "<"; break;
                case "gt": r = ">"; break;
                case "quot": r = "\""; break;
                case "apos": r = "'"; break;
                default:
            }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        return m.appendTail(out).toString();
    }

    private static final Pattern NUMERIC = Pattern.compile("&#([xX]?)([0-9A-Fa-f]+);");

    /** Plain text of a chapter body. A newline stands for every tag that ends a line of text. */
    static String plain(byte[] raw) {
        String s = clean(raw);
        Matcher b = BODY_START.matcher(s);
        if (b.find()) s = s.substring(b.start());
        s = s.replaceAll("(?s)<!--.*?-->", "").replaceAll("(?is)<style\\b.*?</style\\s*>", "");
        s = s.replaceAll("(?i)</?(p|div|h[1-6]|li|ul|ol|br|hr|tr|td|th|table|blockquote|section|article|aside|pre|dt|dd|body|figure|figcaption)\\b[^>]*>", "\n");
        s = s.replaceAll("(?s)<[^>]*>", "");
        return text(s);
    }

    /** Replaces every entity, by name or number, by its character. */
    static String text(String s) {
        Matcher m = NUMERIC.matcher(s);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String r = "\uFFFD";
            try { r = new String(Character.toChars(Integer.parseInt(m.group(2), m.group(1).isEmpty() ? 10 : 16))); }
            catch (IllegalArgumentException ignored) { }
            m.appendReplacement(out, Matcher.quoteReplacement(r));
        }
        return entities(m.appendTail(out).toString(), true);
    }

    /** Must stay identical to isSpace() in reader.js: search hits are counted in non-space characters. */
    static boolean isSpace(char c) {
        return c <= 32 || c == 0xA0 || (c >= 0x2000 && c <= 0x200A) || c == 0x2028 || c == 0x2029
                || c == 0x202F || c == 0x205F || c == 0x3000 || c == 0xFEFF;
    }
}
