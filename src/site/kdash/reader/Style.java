package site.kdash.reader;

import java.util.Locale;

/** Reading settings, and the CSS they turn into. reader.js fills in __W__, __H__ and __IMG__. */
final class Style {
    String font = "Literata";        // a font file name without extension, or "Book" for the publisher's choice
    int size = 100;                  // percent, applied through the WebView's text zoom
    int weight = 1;                  // 0..5, thickens strokes for e-ink
    int line = 150;                  // percent
    int paragraph = 0;               // tenths of a line between paragraphs
    int indent = 12;                 // tenths of an em
    int side = 20;                   // dp
    int vertical = 16;               // dp
    String align = "justify";        // justify, left, book
    boolean hyphens = true;
    boolean boldStarts = false;

    String css() {
        StringBuilder s = new StringBuilder();
        s.append("html{visibility:hidden;margin:0!important;padding:0!important;width:__W__!important;height:__H__!important;")
         .append("max-width:none!important;overflow:hidden!important;columns:auto!important;background:#fff!important;")
         .append("writing-mode:horizontal-tb!important}");
        s.append("body{direction:ltr!important;margin:0!important;padding:0!important;border:0!important;width:__W__!important;height:__H__!important;")
         .append("max-width:none!important;min-height:0!important;max-height:none!important;box-sizing:border-box!important;")
         .append("display:block!important;position:static!important;float:none!important;overflow:hidden!important;")
         .append("column-count:auto!important;column-width:__W__!important;column-gap:0!important;column-fill:auto!important;")
         .append("background:#fff!important;overflow-wrap:break-word;orphans:2;widows:2;-webkit-text-size-adjust:none}");
        s.append("#pr-box{display:block!important;margin:0!important;padding:0 ").append(side).append("px!important;")
         .append("width:auto!important;height:auto!important;float:none!important}");        s.append("*{color:#000!important;background-color:transparent!important;text-shadow:none!important;")
         .append("animation:none!important;transition:none!important}");
        s.append("img,svg,video{max-width:100%!important;max-height:__IMG__!important;object-fit:contain;break-inside:avoid}");
        s.append("h1,h2,h3,h4,h5,h6{break-after:avoid;break-inside:avoid;text-align-last:auto}");
        s.append("pre,code{white-space:pre-wrap!important}table{max-width:100%!important}");
        s.append("a{text-decoration:underline;text-decoration-thickness:1px}");

        // pr-p marks ordinary paragraphs and pr-w the wrappers around them; reader.js decides which those are.
        if (!font.equals("Book")) {
            s.append("body{font-family:").append(family()).append("!important}");
            s.append("#pr-box :not(pre):not(code){font-family:inherit!important}");
        }
        s.append("body,p,li,blockquote,dd,div{line-height:").append(num(line / 100.0)).append("!important}");
        s.append("span,a,em,i,b,strong{line-height:inherit!important}");
        s.append("#pr-box .pr-w{margin:0!important;padding:0!important;border:0!important;width:auto!important;max-width:none!important}");
        if (weight > 0) s.append("body{-webkit-text-stroke:").append(num(weight * 0.12)).append("px #000}");
        if (!align.equals("book")) {
            s.append("#pr-box{text-align:").append(align).append("}");
            s.append("#pr-box .pr-p{text-align:").append(align).append("!important;margin:0 0 ").append(num(paragraph * line / 1000.0))
             .append("em!important;padding:0!important;text-indent:").append(num(indent / 10.0))
             .append("em!important;letter-spacing:normal!important;word-spacing:normal!important}");
        }        s.append("body{-webkit-hyphens:").append(hyphens ? "auto" : "manual").append(";hyphens:").append(hyphens ? "auto" : "manual").append("}");
        s.append("h1,h2,h3,h4,h5,h6{hyphens:manual!important;-webkit-hyphens:manual!important}");
        s.append("b.pr-b{font-weight:700!important}");
        return s.toString();
    }

    private String family() {
        if (font.equals("Serif")) return "serif";
        if (font.equals("Sans")) return "sans-serif";
        return "'PR-Reading',serif";
    }

    /**
     * Font files are served by the app from /__font/. Only the styles the font really has are declared
     * (regular, bold, italic, bold italic), so the browser can fake a missing bold or italic.
     */
    String fontFaces(boolean[] has) {
        if (font.equals("Book") || font.equals("Serif") || font.equals("Sans")) return "";
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 4; i++) {
            if (!has[i]) continue;
            String style = i < 2 ? "normal" : "italic", w = i % 2 == 0 ? "400" : "700";
            s.append("@font-face{font-family:'PR-Reading';font-style:").append(style).append(";font-weight:").append(w)
             .append(";src:url('/__font/").append(style).append('/').append(w).append("')}");
        }
        return s.toString();
    }
    private static String num(double d) { return String.format(Locale.ROOT, "%.3f", d); }
}
