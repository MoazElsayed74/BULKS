package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.sql.*;

public class SuspenseHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        try (Connection conn = DBHelper.getConnection()) {
            String sql = "SELECT se.SUSPENSE_ID, se.TRANSACTION_ID, se.BATCH_ID, "
                    + "se.EMPLOYEE_ACCOUNT, se.AMOUNT, se.REASON, se.STATUS, "
                    + "se.CREATED_AT, se.RESOLVED_AT, se.RESOLVED_BY, "
                    + "pt.EMPLOYEE_NAME, pt.CURRENCY "
                    + "FROM SUSPENSE_ENTRIES se "
                    + "LEFT JOIN PAYROLL_TRANSACTIONS pt ON se.TRANSACTION_ID = pt.TRANSACTION_ID "
                    + "ORDER BY se.CREATED_AT DESC";

            StringBuilder json = new StringBuilder("[");
            boolean first = true;

            try (PreparedStatement ps = conn.prepareStatement(sql);
                 ResultSet rs = ps.executeQuery()) {
                while (rs.next()) {
                    if (!first) json.append(",");
                    first = false;
                    json.append("{")
                            .append("\"suspenseId\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("SUSPENSE_ID")))).append("\",")
                            .append("\"transactionId\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("TRANSACTION_ID")))).append("\",")
                            .append("\"batchId\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("BATCH_ID")))).append("\",")
                            .append("\"account\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("EMPLOYEE_ACCOUNT")))).append("\",")
                            .append("\"employeeName\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("EMPLOYEE_NAME")))).append("\",")
                            .append("\"amount\":").append(rs.getDouble("AMOUNT")).append(",")
                            .append("\"currency\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("CURRENCY")))).append("\",")
                            .append("\"reason\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("REASON")))).append("\",")
                            .append("\"status\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("STATUS")))).append("\",")
                            .append("\"createdAt\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("CREATED_AT")))).append("\",")
                            .append("\"resolvedAt\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("RESOLVED_AT")))).append("\",")
                            .append("\"resolvedBy\":\"").append(JsonUtil.escapeJson(
                                    JsonUtil.nvl(rs.getString("RESOLVED_BY")))).append("\"")
                            .append("}");
                }
            }
            json.append("]");
            JsonUtil.sendJson(t, json.toString());

        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, "[]");
        }
    }
}