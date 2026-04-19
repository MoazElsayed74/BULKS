package bulktransactionpayment;

import java.io.UnsupportedEncodingException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.*;
import java.util.*;

public class DBHelper {

    public static Connection getConnection() throws SQLException {
        return DriverManager.getConnection(
                AppConfig.DB_URL, AppConfig.DB_USER, AppConfig.DB_PASS);
    }

    // ======================== EOD CHECK ========================
    public static boolean isEodRunning() {
        try (Connection conn = getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT EOD_STATUS FROM EOD_CONTROL ORDER BY CONTROL_ID DESC FETCH FIRST 1 ROW ONLY");
             ResultSet rs = ps.executeQuery()) {
            if (rs.next()) {
                String st = rs.getString("EOD_STATUS");
                return "EOD_RUNNING".equals(st) || "CLOSED".equals(st);
            }
        } catch (Exception e) {
            e.printStackTrace();
        }
        return false;
    }

    // ======================== AUDIT (with connection, 5 params) ========================
    public static void audit(Connection conn, String actionType, String entityType,
                             String entityId, String description, String userId) {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO AUDIT_TRAIL (ACTION_TYPE, ENTITY_TYPE, ENTITY_ID, "
                        + "DESCRIPTION, USER_ID, IP_ADDRESS) "
                        + "VALUES (?, ?, ?, ?, ?, '127.0.0.1')")) {
            ps.setString(1, actionType);
            ps.setString(2, entityType);
            ps.setString(3, entityId);
            ps.setString(4, description != null && description.length() > 500
                    ? description.substring(0, 500) : description);
            ps.setString(5, userId);
            ps.executeUpdate();
        } catch (Exception e) {
            System.err.println("Audit failed: " + e.getMessage());
        }
    }

    // ======================== INSERT AUDIT (7 params - used by ProcessHandler) ========================
    public static void insertAudit(Connection conn, String actionType, String entityType,
                                   String entityId, String description,
                                   String userId, String ipAddress) {
        try (PreparedStatement ps = conn.prepareStatement(
                "INSERT INTO AUDIT_TRAIL (ACTION_TYPE, ENTITY_TYPE, ENTITY_ID, "
                        + "DESCRIPTION, USER_ID, IP_ADDRESS) "
                        + "VALUES (?, ?, ?, ?, ?, ?)")) {
            ps.setString(1, actionType);
            ps.setString(2, entityType);
            ps.setString(3, entityId);
            ps.setString(4, description != null && description.length() > 500
                    ? description.substring(0, 500) : description);
            ps.setString(5, userId);
            ps.setString(6, ipAddress);
            ps.executeUpdate();
        } catch (Exception e) {
            System.err.println("InsertAudit failed: " + e.getMessage());
        }
    }

    // ======================== AUDIT (auto-commit, own connection) ========================
    public static void auditAutoCommit(String actionType, String entityType,
                                       String entityId, String description, String userId) {
        try (Connection conn = getConnection()) {
            audit(conn, actionType, entityType, entityId, description, userId);
        } catch (Exception e) {
            System.err.println("AuditAutoCommit failed: " + e.getMessage());
        }
    }

    // ======================== PASSWORD HASH ========================
    public static String hashPassword(String username, String password) {
        try {
            String input = AppConfig.PASSWORD_HASH_SECRET_TOKEN + username + "|" + password;
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] hash = md.digest(input.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : hash) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException("Hash failed", e);
        }
    }

    // ======================== FORM PARSE ========================
    public static Map<String, String> parseForm(String body) {
        Map<String, String> map = new LinkedHashMap<>();
        if (body == null || body.trim().isEmpty()) return map;

        String trimmed = body.trim();
        if (trimmed.startsWith("{")) {
            return parseJsonForm(trimmed);
        }

        String[] pairs = body.split("&");
        for (String pair : pairs) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                try {
                    String key = URLDecoder.decode(pair.substring(0, eq), "UTF-8");
                    String val = URLDecoder.decode(pair.substring(eq + 1), "UTF-8");
                    map.put(key, val);
                } catch (UnsupportedEncodingException e) {
                    map.put(pair.substring(0, eq), pair.substring(eq + 1));
                }
            }
        }
        return map;
    }

    private static Map<String, String> parseJsonForm(String json) {
        Map<String, String> map = new LinkedHashMap<>();
        json = json.trim();
        if (json.startsWith("{")) json = json.substring(1);
        if (json.endsWith("}")) json = json.substring(0, json.length() - 1);

        String[] entries = json.split(",");
        for (String entry : entries) {
            int colon = entry.indexOf(':');
            if (colon > 0) {
                String key = entry.substring(0, colon).trim().replace("\"", "");
                String val = entry.substring(colon + 1).trim().replace("\"", "");
                map.put(key, val);
            }
        }
        return map;
    }

    // ======================== MULTIPART FORM PARSE ========================
    public static Map<String, String> parseMultipart(String body, String boundary) {
        Map<String, String> map = new LinkedHashMap<>();
        if (body == null || boundary == null) return map;

        String delimiter = "--" + boundary;
        String[] parts = body.split(delimiter);

        for (String part : parts) {
            if (part.trim().isEmpty() || part.trim().equals("--")) continue;

            int headerEnd = part.indexOf("\r\n\r\n");
            int contentStart = 4;
            if (headerEnd < 0) {
                headerEnd = part.indexOf("\n\n");
                contentStart = 2;
            }
            if (headerEnd < 0) continue;

            String header = part.substring(0, headerEnd);
            String content = part.substring(headerEnd + contentStart);

            if (content.endsWith("\r\n")) {
                content = content.substring(0, content.length() - 2);
            } else if (content.endsWith("\n")) {
                content = content.substring(0, content.length() - 1);
            }
            if (content.endsWith("--")) {
                content = content.substring(0, content.length() - 2);
            }
            if (content.endsWith("\r\n")) {
                content = content.substring(0, content.length() - 2);
            }

            int nameIdx = header.indexOf("name=\"");
            if (nameIdx >= 0) {
                int nameStart = nameIdx + 6;
                int nameEnd = header.indexOf("\"", nameStart);
                if (nameEnd > nameStart) {
                    String name = header.substring(nameStart, nameEnd);
                    map.put(name, content);
                    System.out.println("[Multipart] Field: '" + name + "' = "
                            + (content.length() > 80
                            ? content.substring(0, 80) + "...(" + content.length() + " chars)"
                            : content));
                }
            }
        }
        return map;
    }
}