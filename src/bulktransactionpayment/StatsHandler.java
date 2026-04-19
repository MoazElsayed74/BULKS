package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.sql.*;

public class StatsHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        try (Connection conn = DBHelper.getConnection()) {
            int totalBatches = 0, totalTxns = 0, openSuspense = 0;
            int successTxns = 0, failedTxns = 0;
            double totalAmount = 0;

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) C FROM PAYROLL_BATCHES")) {
                if (rs.next()) totalBatches = rs.getInt("C");
            }

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) C, NVL(SUM(AMOUNT),0) S FROM PAYROLL_TRANSACTIONS")) {
                if (rs.next()) {
                    totalTxns = rs.getInt("C");
                    totalAmount = rs.getDouble("S");
                }
            }

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) C FROM PAYROLL_TRANSACTIONS WHERE FLEXCUBE_STATUS='SUCCESS'")) {
                if (rs.next()) successTxns = rs.getInt("C");
            }

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) C FROM PAYROLL_TRANSACTIONS WHERE FLEXCUBE_STATUS='FAILED'")) {
                if (rs.next()) failedTxns = rs.getInt("C");
            }

            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT COUNT(*) C FROM SUSPENSE_ENTRIES WHERE STATUS='OPEN'")) {
                if (rs.next()) openSuspense = rs.getInt("C");
            }

            String json = String.format(
                    "{\"totalBatches\":%d,\"totalTransactions\":%d,"
                            + "\"successTransactions\":%d,\"failedTransactions\":%d,"
                            + "\"totalAmount\":%.2f,\"openSuspense\":%d}",
                    totalBatches, totalTxns, successTxns, failedTxns,
                    totalAmount, openSuspense);
            JsonUtil.sendJson(t, json);

        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, "{\"error\":\"Stats error\"}");
        }
    }
}