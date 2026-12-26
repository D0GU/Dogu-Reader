package site.kdash.reader;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Reads the data files KOReader writes ("return { ["key"] = value, ... }"). It only reads values and
 * never runs anything. Tables become maps; list entries get the keys "1", "2", ...
 */
final class Lua {
    private final byte[] s;
    private int i;

    private Lua(byte[] s) { this.s = s; }

    static Map<String, Object> parse(byte[] data) throws IOException {
        try {
            Lua p = new Lua(data);
            p.space();
            if (p.word("return")) p.space();
            Object v = p.value(0);
            if (!(v instanceof Map)) throw new IOException("Not a KOReader data file");
            @SuppressWarnings("unchecked") Map<String, Object> m = (Map<String, Object>) v;
            return m;
        } catch (IndexOutOfBoundsException | NumberFormatException e) {
            throw new IOException("Damaged KOReader data file", e);
        }
    }

    static String str(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof String ? (String) v : "";
    }

    static double num(Map<String, Object> m, String key, double otherwise) {
        Object v = m.get(key);
        return v instanceof Double ? (Double) v : otherwise;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> table(Map<String, Object> m, String key) {
        Object v = m.get(key);
        return v instanceof Map ? (Map<String, Object>) v : new LinkedHashMap<>();
    }

    private void space() {
        while (i < s.length) {
            if (s[i] <= 32 && s[i] >= 0) i++;
            else if (s[i] == '-' && i + 1 < s.length && s[i + 1] == '-') while (i < s.length && s[i] != '\n') i++;
            else break;
        }
    }

    private boolean word(String w) {
        for (int k = 0; k < w.length(); k++) if (i + k >= s.length || s[i + k] != w.charAt(k)) return false;
        i += w.length();
        return true;
    }

    private void expect(char c) throws IOException {
        space();
        if (s[i] != c) throw new IOException("Damaged KOReader data file at byte " + i);
        i++;
    }

    private Object value(int depth) throws IOException {
        if (depth > 60) throw new IOException("KOReader data file is nested too deeply");
        space();
        byte c = s[i];
        if (c == '{') return tableAt(depth);
        if (c == '"' || c == '\'') return string();
        if (word("true")) return Boolean.TRUE;
        if (word("false")) return Boolean.FALSE;
        if (word("nil")) return null;
        int from = i;
        while (i < s.length && "+-.0123456789abcdefxABCDEFX".indexOf(s[i]) >= 0) i++;
        String n = new String(s, from, i - from, StandardCharsets.US_ASCII);
        if (n.startsWith("0x")) return (double) Long.parseLong(n.substring(2), 16);
        return Double.valueOf(n);
    }

    private Map<String, Object> tableAt(int depth) throws IOException {
        Map<String, Object> m = new LinkedHashMap<>();
        int next = 1;
        i++;
        for (;;) {
            space();
            if (s[i] == '}') { i++; return m; }
            String key = null;
            if (s[i] == '[') {
                i++;
                Object k = value(depth + 1);
                key = k instanceof Double && (Double) k == Math.rint((Double) k)
                        ? String.valueOf(((Double) k).longValue()) : String.valueOf(k);
                expect(']');
                expect('=');
            } else if (Character.isLetter(s[i]) || s[i] == '_') {
                int from = i;
                while (i < s.length && (Character.isLetterOrDigit(s[i]) || s[i] == '_')) i++;
                int end = i;
                space();
                if (s[i] == '=') { key = new String(s, from, end - from, StandardCharsets.US_ASCII); i++; }
                else i = from; // a bare true/false in a list
            }
            Object v = value(depth + 1);
            m.put(key != null ? key : String.valueOf(next++), v);
            space();
            if (s[i] == ',' || s[i] == ';') i++;
        }
    }

    private String string() throws IOException {
        byte quote = s[i++];
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        while (s[i] != quote) {
            byte c = s[i++];
            if (c != '\\') { out.write(c); continue; }
            c = s[i++];
            switch (c) {
                case 'n': out.write('\n'); break;
                case 't': out.write('\t'); break;
                case 'r': out.write('\r'); break;
                case 'a': out.write(7); break;
                case 'b': out.write(8); break;
                case 'f': out.write(12); break;
                case 'v': out.write(11); break;
                default:
                    if (c >= '0' && c <= '9') {
                        int v = c - '0';
                        for (int k = 0; k < 2 && s[i] >= '0' && s[i] <= '9'; k++) v = v * 10 + s[i++] - '0';
                        out.write(v);
                    } else out.write(c); // quotes, backslash, and an escaped line break
            }
        }
        i++;
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }
}
