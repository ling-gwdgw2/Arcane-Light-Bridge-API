// Copyright (c) 2026 Aling7788565 | Licensed under the Apache License, Version 2.0 (SPDX: Apache-2.0)
package com.frierenflight.arcanelight.patcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Zero-dependency RFC 8259 JSON parser & pretty printer for {@link PatchRecipe} and {@link PatchManifest}.
 * Avoids any compile-time or runtime Gson classpath assumptions across Minecraft loaders.
 */
final class MiniJson {

    private static final int MAX_DEPTH = 128;

    private final String src;
    private int pos;
    private int depth;

    private MiniJson(String src) {
        this.src = src;
        this.pos = 0;
        this.depth = 0;
    }

    static Object parse(String json) {
        if (json == null) {
            throw new IllegalArgumentException("JSON input is null");
        }
        MiniJson parser = new MiniJson(json);
        parser.skipWs();
        Object value = parser.parseValue();
        parser.skipWs();
        if (parser.pos < parser.src.length()) {
            throw new IllegalArgumentException("Trailing characters at offset " + parser.pos);
        }
        return value;
    }

    @SuppressWarnings("unchecked")
    static Map<String, Object> parseObject(String json) {
        Object v = parse(json);
        if (!(v instanceof Map<?, ?>)) {
            throw new IllegalArgumentException("Expected JSON object at root");
        }
        return (Map<String, Object>) v;
    }

    static String toPrettyJson(Object value) {
        StringBuilder sb = new StringBuilder(512);
        writePretty(sb, value, 0);
        sb.append('\n');
        return sb.toString();
    }

    static String asString(Map<String, Object> map, String key, String fallback) {
        Object v = map.get(key);
        return (v instanceof String s) ? s : fallback;
    }

    static boolean asBoolean(Map<String, Object> map, String key, boolean fallback) {
        Object v = map.get(key);
        return (v instanceof Boolean b) ? b : fallback;
    }

    static int asInt(Map<String, Object> map, String key, int fallback) {
        Object v = map.get(key);
        return (v instanceof Number n) ? n.intValue() : fallback;
    }

    static List<String> asStringList(Map<String, Object> map, String key) {
        Object v = map.get(key);
        if (!(v instanceof List<?> raw)) {
            return new ArrayList<>();
        }
        List<String> out = new ArrayList<>(raw.size());
        for (Object item : raw) {
            if (item != null) {
                out.add(item.toString());
            }
        }
        return out;
    }

    static Map<String, Integer> asIntMap(Map<String, Object> map, String key) {
        Object v = map.get(key);
        Map<String, Integer> out = new LinkedHashMap<>();
        if (v instanceof Map<?, ?> raw) {
            for (Map.Entry<?, ?> e : raw.entrySet()) {
                if (e.getKey() != null && e.getValue() instanceof Number n) {
                    out.put(e.getKey().toString(), n.intValue());
                }
            }
        }
        return out;
    }

    private Object parseValue() {
        skipWs();
        if (pos >= src.length()) {
            throw new IllegalArgumentException("Unexpected end of JSON");
        }
        char c = src.charAt(pos);
        return switch (c) {
            case '{' -> parseObj();
            case '[' -> parseArr();
            case '"' -> parseStr();
            case 't' -> parseLiteral("true", Boolean.TRUE);
            case 'f' -> parseLiteral("false", Boolean.FALSE);
            case 'n' -> parseLiteral("null", null);
            default -> {
                if (c == '-' || (c >= '0' && c <= '9')) {
                    yield parseNumber();
                }
                throw new IllegalArgumentException("Unexpected char '" + c + "' at offset " + pos);
            }
        };
    }

    private Map<String, Object> parseObj() {
        if (++depth > MAX_DEPTH) {
            throw new IllegalArgumentException("JSON nesting exceeds maximum depth of " + MAX_DEPTH);
        }
        try {
            expect('{');
            Map<String, Object> map = new LinkedHashMap<>();
            skipWs();
            if (peek('}')) {
                pos++;
                return map;
            }
            while (true) {
                skipWs();
                String key = parseStr();
                skipWs();
                expect(':');
                Object val = parseValue();
                map.put(key, val);
                skipWs();
                if (peek(',')) {
                    pos++;
                } else {
                    expect('}');
                    return map;
                }
            }
        } finally {
            depth--;
        }
    }

    private List<Object> parseArr() {
        if (++depth > MAX_DEPTH) {
            throw new IllegalArgumentException("JSON nesting exceeds maximum depth of " + MAX_DEPTH);
        }
        try {
            expect('[');
            List<Object> list = new ArrayList<>();
            skipWs();
            if (peek(']')) {
                pos++;
                return list;
            }
            while (true) {
                list.add(parseValue());
                skipWs();
                if (peek(',')) {
                    pos++;
                } else {
                    expect(']');
                    return list;
                }
            }
        } finally {
            depth--;
        }
    }

    private String parseStr() {
        expect('"');
        StringBuilder sb = new StringBuilder();
        while (pos < src.length()) {
            char c = src.charAt(pos++);
            if (c == '"') {
                return sb.toString();
            }
            if (c == '\\') {
                if (pos >= src.length()) {
                    throw new IllegalArgumentException("Unterminated escape in JSON string");
                }
                char esc = src.charAt(pos++);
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
                        if (pos + 4 > src.length()) {
                            throw new IllegalArgumentException("Invalid \\u escape at offset " + pos);
                        }
                        int cp = Integer.parseInt(src.substring(pos, pos + 4), 16);
                        sb.append((char) cp);
                        pos += 4;
                    }
                    default -> throw new IllegalArgumentException("Invalid escape \\" + esc);
                }
            } else {
                sb.append(c);
            }
        }
        throw new IllegalArgumentException("Unterminated JSON string");
    }

    private static boolean isAsciiDigit(char c) {
        return c >= '0' && c <= '9';
    }

    private Number parseNumber() {
        int start = pos;
        if (peek('-')) {
            pos++;
        }
        if (pos >= src.length() || !isAsciiDigit(src.charAt(pos))) {
            throw new IllegalArgumentException("Invalid JSON number at offset " + start);
        }
        if (src.charAt(pos) == '0') {
            pos++;
            if (pos < src.length() && isAsciiDigit(src.charAt(pos))) {
                throw new IllegalArgumentException("Leading zero not allowed in JSON number at offset " + start);
            }
        } else {
            while (pos < src.length() && isAsciiDigit(src.charAt(pos))) {
                pos++;
            }
        }
        boolean isFloat = false;
        if (pos < src.length() && src.charAt(pos) == '.') {
            isFloat = true;
            pos++;
            int fracStart = pos;
            while (pos < src.length() && isAsciiDigit(src.charAt(pos))) {
                pos++;
            }
            if (pos == fracStart) {
                throw new IllegalArgumentException("Expected fractional digits in JSON number at offset " + start);
            }
        }
        if (pos < src.length() && (src.charAt(pos) == 'e' || src.charAt(pos) == 'E')) {
            isFloat = true;
            pos++;
            if (pos < src.length() && (src.charAt(pos) == '+' || src.charAt(pos) == '-')) {
                pos++;
            }
            int expStart = pos;
            while (pos < src.length() && isAsciiDigit(src.charAt(pos))) {
                pos++;
            }
            if (pos == expStart) {
                throw new IllegalArgumentException("Expected exponent digits in JSON number at offset " + start);
            }
        }
        String num = src.substring(start, pos);
        try {
            if (isFloat) {
                double d = Double.parseDouble(num);
                if (!Double.isFinite(d)) {
                    throw new IllegalArgumentException("JSON number out of finite double range at offset " + start);
                }
                return d;
            }
            return Long.parseLong(num);
        } catch (NumberFormatException ex) {
            if (!isFloat) {
                try {
                    double d = Double.parseDouble(num);
                    if (Double.isFinite(d)) {
                        return d;
                    }
                } catch (NumberFormatException ignored) {
                }
            }
            throw new IllegalArgumentException("Invalid JSON number '" + num + "' at offset " + start, ex);
        }
    }

    private Object parseLiteral(String expected, Object value) {
        if (!src.startsWith(expected, pos)) {
            throw new IllegalArgumentException("Expected '" + expected + "' at offset " + pos);
        }
        pos += expected.length();
        return value;
    }

    private void skipWs() {
        while (pos < src.length()) {
            char c = src.charAt(pos);
            if (c == ' ' || c == '\t' || c == '\r' || c == '\n') {
                pos++;
            } else {
                break;
            }
        }
    }

    private boolean peek(char c) {
        return pos < src.length() && src.charAt(pos) == c;
    }

    private void expect(char c) {
        if (pos >= src.length() || src.charAt(pos) != c) {
            throw new IllegalArgumentException("Expected '" + c + "' at offset " + pos);
        }
        pos++;
    }

    private static void writePretty(StringBuilder sb, Object value, int indent) {
        if (value == null) {
            sb.append("null");
        } else if (value instanceof String s) {
            writeEscapedString(sb, s);
        } else if (value instanceof Boolean || value instanceof Number) {
            sb.append(value);
        } else if (value instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                sb.append("{}");
                return;
            }
            sb.append("{\n");
            int idx = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                appendIndent(sb, indent + 2);
                writeEscapedString(sb, String.valueOf(e.getKey()));
                sb.append(": ");
                writePretty(sb, e.getValue(), indent + 2);
                if (++idx < map.size()) sb.append(',');
                sb.append('\n');
            }
            appendIndent(sb, indent);
            sb.append('}');
        } else if (value instanceof List<?> list) {
            if (list.isEmpty()) {
                sb.append("[]");
                return;
            }
            sb.append("[\n");
            for (int i = 0; i < list.size(); i++) {
                appendIndent(sb, indent + 2);
                writePretty(sb, list.get(i), indent + 2);
                if (i + 1 < list.size()) sb.append(',');
                sb.append('\n');
            }
            appendIndent(sb, indent);
            sb.append(']');
        } else {
            writeEscapedString(sb, value.toString());
        }
    }

    private static void appendIndent(StringBuilder sb, int spaces) {
        for (int i = 0; i < spaces; i++) sb.append(' ');
    }

    private static void writeEscapedString(StringBuilder sb, String s) {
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
}
