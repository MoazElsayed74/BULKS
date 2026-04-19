package bulktransactionpayment;

import com.sun.net.httpserver.HttpExchange;
import java.io.*;
import java.nio.charset.StandardCharsets;

public class JsonUtil {

    // Original method - sends with 200 status
    public static void sendJson(HttpExchange t, String json) throws IOException {
        sendJson(t, 200, json);
    }

    // Overloaded method - sends with custom status code
    public static void sendJson(HttpExchange t, int statusCode, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        t.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        t.sendResponseHeaders(statusCode, bytes.length);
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

    public static String extractJsonValue(String json, String key) {
        if (json == null || key == null) return "";
        String search = "\"" + key + "\"";
        int idx = json.indexOf(search);
        if (idx < 0) return "";
        idx = json.indexOf(":", idx + search.length());
        if (idx < 0) return "";
        idx++;
        while (idx < json.length() && (json.charAt(idx) == ' ' || json.charAt(idx) == '\t'
                || json.charAt(idx) == '\r' || json.charAt(idx) == '\n')) idx++;
        if (idx >= json.length()) return "";

        if (json.charAt(idx) == '"') {
            int start = idx + 1;
            int end = start;
            while (end < json.length()) {
                char c = json.charAt(end);
                if (c == '\\') {
                    end += 2;
                    continue;
                }
                if (c == '"') break;
                end++;
            }
            if (end > start) {
                String val = json.substring(start, end);
                val = val.replace("\\n", "\n")
                        .replace("\\r", "\r")
                        .replace("\\t", "\t")
                        .replace("\\\"", "\"")
                        .replace("\\\\", "\\");
                return val;
            }
            return "";
        }

        int start = idx;
        int end = start;
        while (end < json.length() && json.charAt(end) != ','
                && json.charAt(end) != '}' && json.charAt(end) != ' '
                && json.charAt(end) != '\n') {
            end++;
        }
        return json.substring(start, end).trim();
    }

    // Overloaded readBody - accepts HttpExchange
    public static String readBody(HttpExchange t) throws IOException {
        return readBody(t.getRequestBody());
    }

    // Original readBody - accepts InputStream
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