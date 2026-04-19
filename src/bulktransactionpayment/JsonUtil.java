package bulktransactionpayment;

import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class JsonUtil {

    public static void sendJson(HttpExchange t, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        t.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        t.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(bytes);
        }
    }

    public static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    public static String nvl(String s) {
        return (s == null) ? "" : s.trim();
    }

    /**
     * Extract a value from a simple JSON string.
     * Handles multi-line string values (like CSV content) by counting escaped quotes.
     */
    public static String extractJsonValue(String json, String key) {
        if (json == null || key == null) return "";
        String search = "\"" + key + "\"";
        int idx = json.indexOf(search);
        if (idx < 0) return "";
        idx = json.indexOf(":", idx + search.length());
        if (idx < 0) return "";
        idx++;
        // Skip whitespace
        while (idx < json.length() && (json.charAt(idx) == ' ' || json.charAt(idx) == '\t'
                || json.charAt(idx) == '\r' || json.charAt(idx) == '\n')) idx++;
        if (idx >= json.length()) return "";

        if (json.charAt(idx) == '"') {
            // String value - find matching close quote (skip escaped quotes)
            int start = idx + 1;
            int end = start;
            while (end < json.length()) {
                char c = json.charAt(end);
                if (c == '\\') {
                    end += 2; // skip escaped character
                    continue;
                }
                if (c == '"') break;
                end++;
            }
            if (end > start) {
                String val = json.substring(start, end);
                // Unescape common sequences
                val = val.replace("\\n", "\n")
                        .replace("\\r", "\r")
                        .replace("\\t", "\t")
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\");
                return val;
            }
            return "";
        }

        // Non-string value (number, boolean, null)
        int start = idx;
        int end = start;
        while (end < json.length() && json.charAt(end) != ','
                && json.charAt(end) != '}' && json.charAt(end) != ' '
                && json.charAt(end) != '\n') {
            end++;
        }
        return json.substring(start, end).trim();
    }

    public static String readBody(InputStream is) throws IOException {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] tmp = new byte[4096];
        int n;
        while ((n = is.read(tmp)) != -1) {
            buf.write(tmp, 0, n);
        }
        return buf.toString(StandardCharsets.UTF_8.name());
    }
}