package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.sql.*;
import java.util.Map;

public class LoginHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
            JsonUtil.sendJson(t, "{\"success\":false,\"message\":\"POST only\"}");
            return;
        }

        String body = JsonUtil.readBody(t.getRequestBody());
        Map<String, String> form = DBHelper.parseForm(body);

        String username = form.getOrDefault("username", "").trim();
        String password = form.getOrDefault("password", "").trim();

        if (username.isEmpty() || password.isEmpty()) {
            JsonUtil.sendJson(t, "{\"success\":false,\"message\":\"Username and password required\"}");
            return;
        }

        String hash = DBHelper.hashPassword(username, password);

        try (Connection conn = DBHelper.getConnection();
             PreparedStatement ps = conn.prepareStatement(
                     "SELECT FULL_NAME, ROLE FROM BANK_USERS "
                             + "WHERE USERNAME=? AND PASSWORD=? AND IS_ACTIVE='Y'")) {

            ps.setString(1, username);
            ps.setString(2, hash);

            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String fullName = rs.getString("FULL_NAME");
                    String role = rs.getString("ROLE");
                    DBHelper.audit(conn, "LOGIN", "USER", username,
                            "User logged in: " + fullName, username);
                    JsonUtil.sendJson(t, "{\"success\":true,"
                            + "\"fullName\":\"" + JsonUtil.escapeJson(fullName) + "\","
                            + "\"role\":\"" + JsonUtil.escapeJson(role) + "\","
                            + "\"message\":\"Welcome " + JsonUtil.escapeJson(fullName) + "\"}");
                } else {
                    DBHelper.audit(conn, "LOGIN_FAILED", "USER", username,
                            "Failed login attempt", username);
                    JsonUtil.sendJson(t,
                            "{\"success\":false,\"message\":\"Invalid username or password\"}");
                }
            }
        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, "{\"success\":false,\"message\":\"Database error: "
                    + JsonUtil.escapeJson(e.getMessage()) + "\"}");
        }
    }
}