package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.sql.*;
import java.util.Map;

public class ReverseHandler implements HttpHandler {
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
            JsonUtil.sendJson(t, "{\"message\":\"Cannot reverse during EOD blackout\"}");
            return;
        }

        try (Connection conn = DBHelper.getConnection()) {
            conn.setAutoCommit(false);

            String sql = "SELECT pt.EMPLOYEE_ACCOUNT, pt.AMOUNT, pt.BATCH_ID, "
                    + "pt.FLEXCUBE_STATUS, pt.CURRENCY, pb.COMPANY_ACCOUNT "
                    + "FROM PAYROLL_TRANSACTIONS pt "
                    + "JOIN PAYROLL_BATCHES pb ON pt.BATCH_ID = pb.BATCH_ID "
                    + "WHERE pt.TRANSACTION_ID=?";

            String account, batchId, currentStatus, companyAccount, currency;
            double amount;

            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setString(1, txnId);
                try (ResultSet rs = ps.executeQuery()) {
                    if (!rs.next()) {
                        conn.rollback(); conn.setAutoCommit(true);
                        JsonUtil.sendJson(t, "{\"message\":\"Transaction not found\"}");
                        return;
                    }
                    account        = rs.getString("EMPLOYEE_ACCOUNT");
                    amount         = rs.getDouble("AMOUNT");
                    batchId        = rs.getString("BATCH_ID");
                    currentStatus  = rs.getString("FLEXCUBE_STATUS");
                    companyAccount = rs.getString("COMPANY_ACCOUNT");
                    currency       = rs.getString("CURRENCY");
                    if (currency == null || currency.isEmpty()) currency = AppConfig.DEFAULT_CCY;
                }
            }

            if (!"SUSPENSE".equals(currentStatus) && !"FAILED".equals(currentStatus)) {
                conn.rollback(); conn.setAutoCommit(true);
                JsonUtil.sendJson(t, "{\"message\":\"Can only reverse SUSPENSE or FAILED. Current: "
                        + currentStatus + "\"}");
                return;
            }

            // 1) Mark REVERSED
            try (PreparedStatement upd = conn.prepareStatement(
                    "UPDATE PAYROLL_TRANSACTIONS SET FLEXCUBE_STATUS='REVERSED', "
                            + "ERROR_MESSAGE='Reversed by operator - funds returned to employer', "
                            + "UPDATED_AT=CURRENT_TIMESTAMP WHERE TRANSACTION_ID=?")) {
                upd.setString(1, txnId);
                upd.executeUpdate();
            }

            // 2) Suspense → REVERSED
            try (PreparedStatement updS = conn.prepareStatement(
                    "UPDATE SUSPENSE_ENTRIES SET STATUS='REVERSED', "
                            + "RESOLVED_AT=CURRENT_TIMESTAMP, RESOLVED_BY='OPERATOR' "
                            + "WHERE TRANSACTION_ID=? AND STATUS='OPEN'")) {
                updS.setString(1, txnId);
                updS.executeUpdate();
            }

            // 3) Credit company via FlexCube (NO UPLOAD_STAT!)
            if (companyAccount != null && !companyAccount.isEmpty()) {
                String refSql = "INSERT INTO FCUB147.DETB_UPLOAD_RTL_TELLER ("
                        + "TRN_REF_NO, PRODUCT_CODE, BRANCH_CODE, "
                        + "TXN_ACC, TXN_CCY, TXN_AMOUNT, TXN_BRANCH, TXN_TRN_CODE, "
                        + "TRN_DT, VALUE_DT, RECORD_STAT, AUTH_STAT, "
                        + "MAKER_ID, MAKER_DT_STAMP, MODULE, "
                        + "NARRATIVE, XREF, ESN, EVENT_CODE, MOD_NO"
                        + ") VALUES ("
                        + "?, 'BULK', ?, "
                        + "?, ?, ?, ?, '010', "
                        + "SYSDATE, SYSDATE, 'O', 'U', "
                        + "'SYSTEM', SYSDATE, 'RT', "
                        + "?, ?, 0, 'INIT', 0)";

                try (PreparedStatement psRef = conn.prepareStatement(refSql)) {
                    psRef.setString(1, FlexCubeService.generateTrnRefNo());
                    psRef.setString(2, AppConfig.DEFAULT_BRANCH);
                    psRef.setString(3, companyAccount);
                    psRef.setString(4, currency);
                    psRef.setDouble(5, amount);
                    psRef.setString(6, AppConfig.DEFAULT_BRANCH);
                    psRef.setString(7, "REVERSAL - " + txnId);
                    psRef.setString(8, batchId);
                    psRef.executeUpdate();
                }
            }

            // 4) Update batch counts
            try (PreparedStatement updB = conn.prepareStatement(
                    "UPDATE PAYROLL_BATCHES SET "
                            + "SUSPENSE_COUNT = GREATEST(SUSPENSE_COUNT - 1, 0), "
                            + "FAILED_COUNT = GREATEST(FAILED_COUNT - 1, 0) "
                            + "WHERE BATCH_ID=?")) {
                updB.setString(1, batchId);
                updB.executeUpdate();
            }

            conn.commit();
            conn.setAutoCommit(true);

            DBHelper.audit(conn, "REVERSE", "TRANSACTION", txnId,
                    String.format("Reversed: %s amount %.2f %s returned to %s",
                            account, amount, currency, companyAccount), "OPERATOR");

            JsonUtil.sendJson(t, "{\"message\":\"Transaction reversed. "
                    + String.format("%.2f", amount) + " " + currency
                    + " returned to company account " + companyAccount + "\"}");

        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, "{\"message\":\"System error during reversal: "
                    + JsonUtil.escapeJson(e.getMessage()) + "\"}");
        }
    }
}