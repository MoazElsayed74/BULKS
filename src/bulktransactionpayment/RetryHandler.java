package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.sql.*;
import java.util.*;

public class RetryHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        String body = JsonUtil.readBody(t.getRequestBody());
        Map<String, String> form = DBHelper.parseForm(body);
        String txnId = form.getOrDefault("txnId", "").trim();

        if (txnId.isEmpty()) {
            JsonUtil.sendJson(t, "{\"message\":\"Transaction ID is required\"}");
            return;
        }
        if (DBHelper.isEodRunning()) {
            JsonUtil.sendJson(t, "{\"message\":\"Cannot retry during EOD blackout\"}");
            return;
        }

        try (Connection conn = DBHelper.getConnection()) {
            conn.setAutoCommit(false);

            String sql = "SELECT pt.EMPLOYEE_ACCOUNT, pt.EMPLOYEE_NAME, pt.AMOUNT, "
                    + "pt.BATCH_ID, pt.FLEXCUBE_STATUS, pt.RETRY_COUNT, pt.CURRENCY, "
                    + "pb.COMPANY_ACCOUNT "
                    + "FROM PAYROLL_TRANSACTIONS pt "
                    + "JOIN PAYROLL_BATCHES pb ON pt.BATCH_ID = pb.BATCH_ID "
                    + "WHERE pt.TRANSACTION_ID=?";

            String account, name, batchId, currentStatus, companyAccount, currency;
            double amount;
            int retryCount;

            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, txnId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        conn.rollback(); conn.setAutoCommit(true);
                        JsonUtil.sendJson(t, "{\"message\":\"Transaction not found\"}");
                        return;
                    }
                    account        = rs.getString("EMPLOYEE_ACCOUNT");
                    name           = rs.getString("EMPLOYEE_NAME");
                    amount         = rs.getDouble("AMOUNT");
                    batchId        = rs.getString("BATCH_ID");
                    currentStatus  = rs.getString("FLEXCUBE_STATUS");
                    retryCount     = rs.getInt("RETRY_COUNT");
                    companyAccount = rs.getString("COMPANY_ACCOUNT");
                    currency       = rs.getString("CURRENCY");
                    if (currency == null || currency.isEmpty()) currency = AppConfig.DEFAULT_CCY;
                }
            }

            if (!"SUSPENSE".equals(currentStatus) && !"FAILED".equals(currentStatus)) {
                conn.rollback(); conn.setAutoCommit(true);
                JsonUtil.sendJson(t, "{\"message\":\"Can only retry SUSPENSE or FAILED. Current: "
                        + currentStatus + "\"}");
                return;
            }

            if (retryCount >= AppConfig.MAX_RETRY) {
                conn.rollback(); conn.setAutoCommit(true);
                JsonUtil.sendJson(t, "{\"message\":\"Max retry count ("
                        + AppConfig.MAX_RETRY + ") reached\"}");
                return;
            }

            // Re-validate account
            ValidationResult existsCheck = ValidationEngine.validateAccountExists(conn, account);
            if (!existsCheck.valid) {
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE PAYROLL_TRANSACTIONS SET RETRY_COUNT=RETRY_COUNT+1, "
                                + "ERROR_MESSAGE=?, UPDATED_AT=CURRENT_TIMESTAMP "
                                + "WHERE TRANSACTION_ID=?")) {
                    upd.setString(1, "Retry failed: " + existsCheck.errorMessage);
                    upd.setString(2, txnId);
                    upd.executeUpdate();
                }
                conn.commit(); conn.setAutoCommit(true);
                JsonUtil.sendJson(t, "{\"message\":\"Retry failed: "
                        + JsonUtil.escapeJson(existsCheck.errorMessage) + "\"}");
                return;
            }

            ValidationResult activeCheck = ValidationEngine.validateAccountActive(conn, account);
            if (!activeCheck.valid) {
                try (PreparedStatement upd = conn.prepareStatement(
                        "UPDATE PAYROLL_TRANSACTIONS SET RETRY_COUNT=RETRY_COUNT+1, "
                                + "ERROR_MESSAGE=?, UPDATED_AT=CURRENT_TIMESTAMP "
                                + "WHERE TRANSACTION_ID=?")) {
                    upd.setString(1, "Retry failed: " + activeCheck.errorMessage);
                    upd.setString(2, txnId);
                    upd.executeUpdate();
                }
                conn.commit(); conn.setAutoCommit(true);
                JsonUtil.sendJson(t, "{\"message\":\"Retry failed: "
                        + JsonUtil.escapeJson(activeCheck.errorMessage) + "\"}");
                return;
            }

            // Account valid → INSERT into FlexCube
            PayrollRecord rec = new PayrollRecord(account, name, amount, currency, 0);
            List<PayrollRecord> single = new ArrayList<>();
            single.add(rec);

            FlexCubeService.insertIntoFlexcubeTeller(conn, single, batchId,
                    companyAccount, AppConfig.DEFAULT_BRANCH);

            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE PAYROLL_TRANSACTIONS SET FLEXCUBE_STATUS='SUCCESS', "
                            + "ERROR_MESSAGE=NULL, RETRY_COUNT=RETRY_COUNT+1, "
                            + "UPDATED_AT=CURRENT_TIMESTAMP WHERE TRANSACTION_ID=?")) {
                upd.setString(1, txnId);
                upd.executeUpdate();
            }

            try (PreparedStatement updS = conn.prepareStatement(
                    "UPDATE SUSPENSE_ENTRIES SET STATUS='RESOLVED', "
                            + "RESOLVED_AT=CURRENT_TIMESTAMP, RESOLVED_BY='OPERATOR' "
                            + "WHERE TRANSACTION_ID=? AND STATUS='OPEN'")) {
                updS.setString(1, txnId);
                updS.executeUpdate();
            }

            try (PreparedStatement updB = conn.prepareStatement(
                    "UPDATE PAYROLL_BATCHES SET SUCCESS_COUNT = SUCCESS_COUNT + 1, "
                            + "SUSPENSE_COUNT = GREATEST(SUSPENSE_COUNT - 1, 0), "
                            + "FAILED_COUNT = GREATEST(FAILED_COUNT - 1, 0) "
                            + "WHERE BATCH_ID=?")) {
                updB.setString(1, batchId);
                updB.executeUpdate();
            }

            conn.commit();
            conn.setAutoCommit(true);

            DBHelper.audit(conn, "RETRY_SUCCESS", "TRANSACTION", txnId,
                    String.format("Retry success: %s amount %.2f %s",
                            account, amount, currency), "OPERATOR");

            JsonUtil.sendJson(t, "{\"message\":\"Retry successful! "
                    + account + " credited with " + String.format("%.2f", amount)
                    + " " + currency + "\"}");

        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, "{\"message\":\"System error during retry: "
                    + JsonUtil.escapeJson(e.getMessage()) + "\"}");
        }
    }
}