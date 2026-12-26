package site.kdash.reader;

import android.content.res.AssetManager;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Bundled fonts, plus any in the device's Fonts folder and KOReader's fonts folder. */
final class Fonts {
    private Fonts() {}

    static final List<String> BUILT_IN = Arrays.asList("Readerly", "Literata", "Bitter", "SourceSerif", "Atkinson", "Serif", "Sans", "Book");
    /** Kindle's own font. It belongs to Amazon, so it is only used when the device already has it. */
    static final String KINDLE = "Bookerly";
    private static final Pattern NAME = Pattern.compile("(?i)^(.+?)(?:[-_ ]?(Regular|Roman|Book|BoldItalic|Bold[-_ ]Italic|Bold|Italic))?\\.(ttf|otf)$");
    /** The order Style.fontFaces() expects: regular, bold, italic, bold italic. */
    private static final String[] STYLES = {"", "bold", "italic", "bolditalic"};

    private static File[] folders() {
        return new File[]{new File(App.storage(), "Fonts"), new File(App.storage(), "fonts"), new File(App.koreader(), "fonts")};
    }

    private static void files(File dir, int depth, List<File> out) {
        File[] l = depth > 3 ? null : dir.listFiles();
        if (l == null) return;
        for (File f : l) if (f.isDirectory()) files(f, depth + 1, out); else if (NAME.matcher(f.getName()).matches()) out.add(f);
    }

    static List<String> families() {
        TreeSet<String> own = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        for (File d : folders()) {
            List<File> l = new ArrayList<>();
            files(d, 0, l);
            for (File f : l) { Matcher m = NAME.matcher(f.getName()); if (m.matches()) own.add(m.group(1)); }
        }
        own.removeAll(BUILT_IN);
        List<String> out = new ArrayList<>();
        if (own.remove(KINDLE)) out.add(KINDLE);
        out.addAll(BUILT_IN);
        out.addAll(own);
        return out;
    }

    /** Sources for the four styles: "asset:name", a file path, or null when the font lacks that style. */
    static String[] sources(String family) {
        String[] out = new String[4];
        if (family.equals("Readerly")) {
            String[] names = {"Regular", "Bold", "Italic", "BoldItalic"};
            for (int i = 0; i < 4; i++) out[i] = "asset:fonts/Readerly-" + names[i] + ".ttf";
            return out;
        }
        if (Arrays.asList("Literata", "Bitter", "SourceSerif", "Atkinson").contains(family)) { // variable: one file covers both weights
            out[0] = out[1] = "asset:fonts/" + family + ".ttf";
            out[2] = out[3] = "asset:fonts/" + family + "-Italic.ttf";
            return out;
        }
        if (BUILT_IN.contains(family)) return out;
        for (File d : folders()) {
            List<File> l = new ArrayList<>();
            files(d, 0, l);
            for (File f : l) {
                Matcher m = NAME.matcher(f.getName());
                if (!m.matches() || !m.group(1).equalsIgnoreCase(family)) continue;
                String s = m.group(2) == null ? "" : m.group(2).toLowerCase(Locale.ROOT).replaceAll("[-_ ]|regular|roman|book", "");
                int i = Arrays.asList(STYLES).indexOf(s);
                if (i >= 0 && out[i] == null) out[i] = f.getPath();
            }
        }
        return out;
    }

    /** Bookerly when the device has it, as on a Kindle; otherwise the free font made to resemble it. */
    static String preferred() {
        for (File d : folders()) if (new File(d, KINDLE + "-Regular.ttf").isFile()) return KINDLE;
        return "Readerly";
    }

    /** Falls back when a font file has been removed since it was chosen. */
    static String existing(String family) {
        return Arrays.asList("Serif", "Sans", "Book").contains(family) || sources(family)[0] != null ? family : preferred();
    }

    /** The name to show. */
    static String label(String family) {
        switch (family) {
            case "SourceSerif": return "Source Serif";
            case "Atkinson": return "Atkinson Hyperlegible";
            case "Serif": return "Android serif";
            case "Sans": return "Android sans";
            case "Book": return "The book's own font";
            default: return family;
        }
    }

    static android.graphics.Typeface typeface(AssetManager assets, String family) {
        try {
            if (family.equals("Serif")) return android.graphics.Typeface.SERIF;
            String s = sources(family)[0];
            if (s == null) return android.graphics.Typeface.DEFAULT;
            if (!s.startsWith("asset:")) return android.graphics.Typeface.createFromFile(s);
            android.graphics.Typeface t = new android.graphics.Typeface.Builder(assets, s.substring(6)).setFontVariationSettings("'wght' 400").build();
            return t == null ? android.graphics.Typeface.DEFAULT : t;
        } catch (RuntimeException e) { // damaged font file
            return android.graphics.Typeface.DEFAULT;
        }
    }

    static InputStream open(AssetManager assets, String source) throws IOException {
        return source.startsWith("asset:") ? assets.open(source.substring(6)) : new FileInputStream(source);
    }
}
