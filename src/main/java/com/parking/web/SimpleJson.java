package com.parking.web;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Bộ tuần tự hóa / phân tích JSON gọn nhẹ không phụ thuộc thư viện ngoài.
 * Hỗ trợ Map, List, String (escape UTF-8 chuẩn), Number, Boolean, null, int[], long[], double[].
 */
public final class SimpleJson {

    private SimpleJson() {
    }

    public static String toJson(Object value) {
        StringBuilder sb = new StringBuilder(256);
        writeValue(value, sb);
        return sb.toString();
    }

    private static void writeValue(Object value, StringBuilder sb) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            writeString(s, sb);
        } else if (value instanceof Boolean b) {
            sb.append(b ? "true" : "false");
        } else if (value instanceof Double d) {
            sb.append(Double.isFinite(d) ? d.toString() : "0");
        } else if (value instanceof Float f) {
            sb.append(Float.isFinite(f) ? f.toString() : "0");
        } else if (value instanceof Number n) {
            sb.append(n.toString());
        } else if (value instanceof Enum<?> e) {
            writeString(e.name(), sb);
        } else if (value instanceof Map<?, ?> map) {
            sb.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) sb.append(',');
                first = false;
                writeString(String.valueOf(entry.getKey()), sb);
                sb.append(':');
                writeValue(entry.getValue(), sb);
            }
            sb.append('}');
        } else if (value instanceof Iterable<?> it) {
            sb.append('[');
            boolean first = true;
            for (Object item : it) {
                if (!first) sb.append(',');
                first = false;
                writeValue(item, sb);
            }
            sb.append(']');
        } else if (value instanceof long[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(arr[i]);
            }
            sb.append(']');
        } else if (value instanceof int[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(arr[i]);
            }
            sb.append(']');
        } else if (value instanceof double[] arr) {
            sb.append('[');
            for (int i = 0; i < arr.length; i++) {
                if (i > 0) sb.append(',');
                sb.append(Double.isFinite(arr[i]) ? arr[i] : 0);
            }
            sb.append(']');
        } else {
            writeString(String.valueOf(value), sb);
        }
    }

    private static void writeString(String s, StringBuilder sb) {
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> sb.append("\\\"");
                case '\\' -> sb.append("\\\\");
                case '\b' -> sb.append("\\b");
                case '\f' -> sb.append("\\f");
                case '\n' -> sb.append("\\n");
                case '\r' -> sb.append("\\r");
                case '\t' -> sb.append("\\t");
                default -> {
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                }
            }
        }
        sb.append('"');
    }

    public static Map<String, Object> parseObject(String json) {
        if (json == null || json.isBlank()) {
            return new LinkedHashMap<>();
        }
        Parser parser = new Parser(json);
        Object result = parser.parseValue();
        parser.skipWhitespace();
        if (result instanceof Map<?, ?> map) {
            @SuppressWarnings("unchecked")
            Map<String, Object> typed = (Map<String, Object>) map;
            return typed;
        }
        throw new IllegalArgumentException("JSON payload phải là object {...}");
    }

    public static String str(Map<String, Object> map, String key, String fallback) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) return fallback;
        String s = String.valueOf(map.get(key));
        return s;
    }

    public static String strNonBlank(Map<String, Object> map, String key, String fallback) {
        String s = str(map, key, fallback);
        return (s == null || s.isBlank()) ? fallback : s.trim();
    }

    public static boolean bool(Map<String, Object> map, String key, boolean fallback) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) return fallback;
        Object v = map.get(key);
        if (v instanceof Boolean b) return b;
        return "true".equalsIgnoreCase(String.valueOf(v).trim());
    }

    public static int intVal(Map<String, Object> map, String key, int fallback) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) return fallback;
        Object v = map.get(key);
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? n.intValue() : fallback;
        }
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? (int) Math.round(d) : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static long longVal(Map<String, Object> map, String key, long fallback) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) return fallback;
        Object v = map.get(key);
        if (v instanceof Long l) return l;
        if (v instanceof Integer i) return i.longValue();
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? Math.round(d) : fallback;
        }
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? Math.round(d) : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    public static double doubleVal(Map<String, Object> map, String key, double fallback) {
        if (map == null || !map.containsKey(key) || map.get(key) == null) return fallback;
        Object v = map.get(key);
        if (v instanceof Number n) {
            double d = n.doubleValue();
            return Double.isFinite(d) ? d : fallback;
        }
        try {
            double d = Double.parseDouble(String.valueOf(v).trim());
            return Double.isFinite(d) ? d : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> mapVal(Map<String, Object> map, String key) {
        if (map == null || !map.containsKey(key)) return null;
        Object v = map.get(key);
        if (v instanceof Map<?, ?> m) return (Map<String, Object>) m;
        return null;
    }

    private static final class Parser {
        private final String s;
        private int pos;

        Parser(String s) {
            this.s = s;
        }

        void skipWhitespace() {
            while (pos < s.length()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\n' || c == '\r' || c == '\t') pos++;
                else break;
            }
        }

        Object parseValue() {
            skipWhitespace();
            if (pos >= s.length()) throw new IllegalArgumentException("JSON kết thúc đột ngột");
            char c = s.charAt(pos);
            return switch (c) {
                case '{' -> parseObject();
                case '[' -> parseArray();
                case '"' -> parseString();
                case 't' -> parseLiteral("true", Boolean.TRUE);
                case 'f' -> parseLiteral("false", Boolean.FALSE);
                case 'n' -> parseLiteral("null", null);
                default -> {
                    if (c == '-' || (c >= '0' && c <= '9')) yield parseNumber();
                    throw new IllegalArgumentException("Ký tự JSON không hợp lệ tại vị trí " + pos + ": " + c);
                }
            };
        }

        private static final int MAX_DEPTH = 64;
        private int depth = 0;

        Map<String, Object> parseObject() {
            if (++depth > MAX_DEPTH) {
                throw new IllegalArgumentException("JSON lồng quá sâu (tối đa " + MAX_DEPTH + " cấp)");
            }
            try {
                Map<String, Object> map = new LinkedHashMap<>();
                pos++; // '{'
                skipWhitespace();
                if (pos < s.length() && s.charAt(pos) == '}') {
                    pos++;
                    return map;
                }
                while (pos < s.length()) {
                    skipWhitespace();
                    String key = parseString();
                    skipWhitespace();
                    if (pos >= s.length() || s.charAt(pos) != ':') {
                        throw new IllegalArgumentException("Thiếu dấu ':' tại vị trí " + pos);
                    }
                    pos++;
                    Object val = parseValue();
                    map.put(key, val);
                    skipWhitespace();
                    if (pos >= s.length()) throw new IllegalArgumentException("Object JSON chưa đóng '}'");
                    char next = s.charAt(pos++);
                    if (next == '}') return map;
                    if (next != ',') throw new IllegalArgumentException("Thiếu ',' hoặc '}' tại vị trí " + (pos - 1));
                }
                throw new IllegalArgumentException("Object JSON chưa đóng '}'");
            } finally {
                depth--;
            }
        }

        List<Object> parseArray() {
            if (++depth > MAX_DEPTH) {
                throw new IllegalArgumentException("JSON lồng quá sâu (tối đa " + MAX_DEPTH + " cấp)");
            }
            try {
                List<Object> list = new ArrayList<>();
                pos++; // '['
                skipWhitespace();
                if (pos < s.length() && s.charAt(pos) == ']') {
                    pos++;
                    return list;
                }
                while (pos < s.length()) {
                    list.add(parseValue());
                    skipWhitespace();
                    if (pos >= s.length()) throw new IllegalArgumentException("Array JSON chưa đóng ']'");
                    char next = s.charAt(pos++);
                    if (next == ']') return list;
                    if (next != ',') throw new IllegalArgumentException("Thiếu ',' hoặc ']' tại vị trí " + (pos - 1));
                }
                throw new IllegalArgumentException("Array JSON chưa đóng ']'");
            } finally {
                depth--;
            }
        }

        String parseString() {
            skipWhitespace();
            if (pos >= s.length() || s.charAt(pos) != '"') {
                throw new IllegalArgumentException("Mong đợi '\"' tại vị trí " + pos);
            }
            pos++;
            StringBuilder sb = new StringBuilder();
            while (pos < s.length()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (pos >= s.length()) throw new IllegalArgumentException("Escape không hoàn tất");
                    char esc = s.charAt(pos++);
                    switch (esc) {
                        case '"' -> sb.append('"');
                        case '\\' -> sb.append('\\');
                        case '/' -> sb.append('/');
                        case 'b' -> sb.append('\b');
                        case 'f' -> sb.append('\f');
                        case 'n' -> sb.append('\n');
                        case 'r' -> sb.append('\r');
                        case 't' -> sb.append('\t');
                        case 'u' -> {
                            if (pos + 4 > s.length()) throw new IllegalArgumentException("Unicode escape lỗi");
                            int code = Integer.parseInt(s.substring(pos, pos + 4), 16);
                            sb.append((char) code);
                            pos += 4;
                        }
                        default -> sb.append(esc);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new IllegalArgumentException("Chuỗi JSON chưa đóng '\"'");
        }

        Object parseLiteral(String literal, Object value) {
            if (s.startsWith(literal, pos)) {
                pos += literal.length();
                return value;
            }
            throw new IllegalArgumentException("Giá trị không hợp lệ tại vị trí " + pos);
        }

        Number parseNumber() {
            int start = pos;
            if (s.charAt(pos) == '-') pos++;
            while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            boolean isFloat = false;
            if (pos < s.length() && s.charAt(pos) == '.') {
                isFloat = true;
                pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            if (pos < s.length() && (s.charAt(pos) == 'e' || s.charAt(pos) == 'E')) {
                isFloat = true;
                pos++;
                if (pos < s.length() && (s.charAt(pos) == '+' || s.charAt(pos) == '-')) pos++;
                while (pos < s.length() && Character.isDigit(s.charAt(pos))) pos++;
            }
            String num = s.substring(start, pos);
            if (isFloat) {
                double dv = Double.parseDouble(num);
                if (!Double.isFinite(dv)) {
                    throw new IllegalArgumentException("Giá trị số JSON không hợp lệ: " + num);
                }
                return dv;
            }
            long lv = Long.parseLong(num);
            return (lv >= Integer.MIN_VALUE && lv <= Integer.MAX_VALUE) ? (Number) (int) lv : lv;
        }
    }
}
