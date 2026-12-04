package coft.config;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 极简 JSON 读取器：只解析，不序列化。
 *
 * 允许 // 与 /* *\/ 注释、尾逗号；数字一律存 Double，对象用 LinkedHashMap，数组用 ArrayList。
 * 出错时带文件名/行列信息，启动阶段直接炸，避免带病运行。
 */
public final class Json {

    private Json() {
    }

    public static Object parse(String text) {
        Parser p = new Parser(text);
        Object v = p.value();
        p.skip();
        if (!p.eof()) {
            throw p.error("多余内容");
        }
        return v;
    }

    private static final class Parser {
        private final String s;
        private int i;

        Parser(String s) {
            this.s = s;
        }

        boolean eof() {
            return i >= s.length();
        }

        char peek() {
            return i < s.length() ? s.charAt(i) : '\0';
        }

        char next() {
            return i < s.length() ? s.charAt(i++) : '\0';
        }

        void skip() {
            while (i < s.length()) {
                char c = s.charAt(i);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') {
                    i++;
                } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '/') {
                    i += 2;
                    while (i < s.length() && s.charAt(i) != '\n') {
                        i++;
                    }
                } else if (c == '/' && i + 1 < s.length() && s.charAt(i + 1) == '*') {
                    i += 2;
                    while (i + 1 < s.length() && !(s.charAt(i) == '*' && s.charAt(i + 1) == '/')) {
                        i++;
                    }
                    i = Math.min(s.length(), i + 2);
                } else {
                    break;
                }
            }
        }

        Object value() {
            skip();
            char c = peek();
            if (c == '{') {
                return object();
            }
            if (c == '[') {
                return array();
            }
            if (c == '"') {
                return string();
            }
            if (c == 't' || c == 'f') {
                return bool();
            }
            if (c == 'n') {
                literal("null");
                return null;
            }
            return number();
        }

        Map<String, Object> object() {
            Map<String, Object> m = new LinkedHashMap<>();
            expect('{');
            skip();
            if (peek() == '}') {
                next();
                return m;
            }
            while (true) {
                skip();
                String k = string();
                skip();
                expect(':');
                m.put(k, value());
                skip();
                char c = next();
                if (c == '}') {
                    return m;
                }
                if (c != ',') {
                    throw error("对象里应为 ',' 或 '}'");
                }
                skip();
                if (peek() == '}') {
                    next();
                    return m;
                }
            }
        }

        List<Object> array() {
            List<Object> a = new ArrayList<>();
            expect('[');
            skip();
            if (peek() == ']') {
                next();
                return a;
            }
            while (true) {
                a.add(value());
                skip();
                char c = next();
                if (c == ']') {
                    return a;
                }
                if (c != ',') {
                    throw error("数组里应为 ',' 或 ']'");
                }
                skip();
                if (peek() == ']') {
                    next();
                    return a;
                }
            }
        }

        String string() {
            skip();
            expect('"');
            StringBuilder b = new StringBuilder();
            while (true) {
                if (eof()) {
                    throw error("字符串未结束");
                }
                char c = next();
                if (c == '"') {
                    return b.toString();
                }
                if (c != '\\') {
                    b.append(c);
                    continue;
                }
                char e = next();
                switch (e) {
                    case '"': b.append('"'); break;
                    case '\\': b.append('\\'); break;
                    case '/': b.append('/'); break;
                    case 'b': b.append('\b'); break;
                    case 'f': b.append('\f'); break;
                    case 'n': b.append('\n'); break;
                    case 'r': b.append('\r'); break;
                    case 't': b.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) {
                            throw error("\\u 转义不完整");
                        }
                        int cp = 0;
                        for (int k = 0; k < 4; k++) {
                            int d = Character.digit(s.charAt(i++), 16);
                            if (d < 0) {
                                throw error("\\u 转义非法");
                            }
                            cp = cp * 16 + d;
                        }
                        b.append((char) cp);
                        break;
                    default:
                        throw error("非法转义 \\" + e);
                }
            }
        }

        Boolean bool() {
            if (peek() == 't') {
                literal("true");
                return Boolean.TRUE;
            }
            literal("false");
            return Boolean.FALSE;
        }

        void literal(String lit) {
            if (!s.startsWith(lit, i)) {
                throw error("应为 " + lit);
            }
            i += lit.length();
        }

        Double number() {
            int st = i;
            if (peek() == '-' || peek() == '+') {
                i++;
            }
            while (i < s.length()) {
                char c = s.charAt(i);
                if ((c >= '0' && c <= '9') || c == '.' || c == 'e' || c == 'E' || c == '-' || c == '+') {
                    i++;
                } else {
                    break;
                }
            }
            if (st == i) {
                throw error("应为数字");
            }
            try {
                return Double.parseDouble(s.substring(st, i));
            } catch (NumberFormatException ex) {
                throw error("数字格式错误: " + s.substring(st, i));
            }
        }

        void expect(char c) {
            if (next() != c) {
                throw error("应为 '" + c + "'");
            }
        }

        RuntimeException error(String msg) {
            int line = 1;
            int col = 1;
            for (int k = 0; k < Math.min(i, s.length()); k++) {
                if (s.charAt(k) == '\n') {
                    line++;
                    col = 1;
                } else {
                    col++;
                }
            }
            return new IllegalStateException("JSON " + msg + " @" + line + ":" + col);
        }
    }
}
