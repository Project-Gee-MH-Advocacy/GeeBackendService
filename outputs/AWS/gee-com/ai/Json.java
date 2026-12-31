import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/** Compact UTF-8 JSON for the public catalogue, evidence digests and AWS wire protocol. */
final class Json {
    private static final Pattern NUMBER = Pattern.compile("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?");
    private static final int MAX_DEPTH = 64;
    private final String text;
    private int pos;

    private Json(String text) { this.text = text; }

    static Object parse(String text) {
        Json parser = new Json(text);
        Object result = parser.value(0);
        parser.space();
        if (parser.pos != text.length()) throw invalid();
        return result;
    }

    static String stringify(Object value) { return encode(value, false); }
    static String stringifySorted(Object value) { return encode(value, true); }

    private static String encode(Object value, boolean sort) {
        var out = new StringBuilder();
        write(out, value, sort, 0);
        return out.toString();
    }

    private static IllegalArgumentException invalid() {
        // Never echo a value, a source span or a caller's message into an exception.
        return new IllegalArgumentException("Invalid JSON");
    }

    private void space() {
        while (pos < text.length() && " \t\n\r".indexOf(text.charAt(pos)) >= 0) pos++;
    }

    private boolean take(char c) {
        if (pos >= text.length() || text.charAt(pos) != c) return false;
        pos++;
        return true;
    }

    private Object value(int depth) {
        space();
        if (depth > MAX_DEPTH || pos == text.length()) throw invalid();
        if (take('{')) {
            var object = new LinkedHashMap<String,Object>();
            space();
            if (take('}')) return object;
            do {
                space();
                String name = string();
                space();
                if (!take(':') || object.containsKey(name)) throw invalid();
                object.put(name, value(depth + 1));
                space();
            } while (take(','));
            if (!take('}')) throw invalid();
            return object;
        }
        if (take('[')) {
            var list = new ArrayList<>();
            space();
            if (take(']')) return list;
            do {
                list.add(value(depth + 1));
                space();
            } while (take(','));
            if (!take(']')) throw invalid();
            return list;
        }
        if (text.charAt(pos) == '"') return string();
        if (text.startsWith("true", pos)) { pos += 4; return true; }
        if (text.startsWith("false", pos)) { pos += 5; return false; }
        if (text.startsWith("null", pos)) { pos += 4; return null; }
        var number = NUMBER.matcher(text).region(pos, text.length());
        if (!number.lookingAt() || number.end() - pos > 128) throw invalid();
        pos = number.end();
        String raw = number.group();
        try {
            if (raw.indexOf('.') < 0 && raw.indexOf('e') < 0 && raw.indexOf('E') < 0) {
                long n = Long.parseLong(raw);
                if (n >= Integer.MIN_VALUE && n <= Integer.MAX_VALUE) return (int)n;
                return n;
            }
            double n = Double.parseDouble(raw);
            if (Double.isFinite(n)) return n;
        } catch (NumberFormatException ignored) {}
        throw invalid();
    }

    private String string() {
        if (!take('"')) throw invalid();
        var out = new StringBuilder();
        while (pos < text.length()) {
            char c = text.charAt(pos++);
            if (c == '"') {
                String result = out.toString();
                checkUnicode(result);
                return result;
            }
            if (c < 32) throw invalid();
            if (c != '\\') { out.append(c); continue; }
            if (pos == text.length()) throw invalid();
            c = text.charAt(pos++);
            int escaped = "\"\\/bfnrt".indexOf(c);
            if (escaped >= 0) out.append("\"\\/\b\f\n\r\t".charAt(escaped));
            else if (c == 'u' && pos + 4 <= text.length()) {
                int code = 0;
                for (int i = 0; i < 4; i++) {
                    char hex = text.charAt(pos++);
                    int n = Character.digit(hex, 16);
                    if (hex > 127 || n < 0) throw invalid();
                    code = (code << 4) + n;
                }
                out.append((char)code);
            } else throw invalid();
        }
        throw invalid();
    }

    private static void checkUnicode(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isSurrogate(c) &&
                (i + 1 == s.length() || !Character.isSurrogatePair(c, s.charAt(++i)))) throw invalid();
        }
    }

    private static void quote(StringBuilder out, String s) {
        checkUnicode(s);
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            int escape = "\"\\\b\f\n\r\t".indexOf(c);
            if (escape >= 0) out.append('\\').append("\"\\bfnrt".charAt(escape));
            else if (c < 32) out.append("\\u00").append(java.util.HexFormat.of().toHexDigits((byte)c));
            else out.append(c);
        }
        out.append('"');
    }

    private static void write(StringBuilder out, Object value, boolean sort, int depth) {
        if (depth > MAX_DEPTH) throw invalid();
        if (value instanceof String s) quote(out, s);
        else if (value == null || value instanceof Boolean || value instanceof Integer ||
                value instanceof Long || value instanceof Double d && Double.isFinite(d)) out.append(value);
        else if (value instanceof Map<?,?> map) {
            out.append('{');
            boolean first = true;
            Map<?,?> entries = sort ? new TreeMap<>(map) : map;
            for (var entry : entries.entrySet()) {
                if (!(entry.getKey() instanceof String key)) throw invalid();
                if (!first) out.append(',');
                first = false;
                quote(out, key);
                out.append(':');
                write(out, entry.getValue(), sort, depth + 1);
            }
            out.append('}');
        } else if (value instanceof List<?> list) {
            out.append('[');
            for (int i = 0; i < list.size(); i++) {
                if (i > 0) out.append(',');
                write(out, list.get(i), sort, depth + 1);
            }
            out.append(']');
        } else throw invalid();
    }
}
