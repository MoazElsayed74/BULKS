package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.*;
import java.sql.*;
import java.util.*;

public class ProcessHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        String contentType = t.getRequestHeaders().getFirst("Content-Type");
        String body = JsonUtil.readBody(t.getRequestBody());

        String companyAccount = "";
        String branchCode = "";
        String csvContent = "";

        System.out.println("=== PROCESS REQUEST ===");
        System.out.println("Content-Type: " + contentType);

        if (contentType != null && contentType.contains("multipart/form-data")) {
            String boundary = "";
            for (String part : contentType.split(";")) {
                part = part.trim();
                if (part.startsWith("boundary=")) {
                    boundary = part.substring("boundary=".length()).trim();
                    if (boundary.startsWith("\"") && boundary.endsWith("\"")) {
                        boundary = boundary.substring(1, boundary.length() - 1);
                    }
                }
            }
            Map<String, String> parts = DBHelper.parseMultipart(body, boundary);
            System.out.println("Parsed fields: " + parts.keySet());

            companyAccount = parts.getOrDefault("companyAccount", "").trim();
            if (companyAccount.isEmpty()) companyAccount = parts.getOrDefault("company", "").trim();

            branchCode = parts.getOrDefault("branchCode", "").trim();
            if (branchCode.isEmpty()) branchCode = parts.getOrDefault("branch", "").trim();

            for (String key : new String[]{"csv", "csvFile", "file", "batchFile",
                    "csvContent", "csvData", "payrollFile"}) {
                String val = parts.getOrDefault(key, "").trim();
                if (!val.isEmpty() && val.contains(",")) {
                    csvContent = val;
                    break;
                }
            }
            if (csvContent.isEmpty()) {
                for (Map.Entry<String, String> entry : parts.entrySet()) {
                    String key = entry.getKey();
                    String val = entry.getValue();
                    if ("companyAccount".equals(key) || "company".equals(key)
                            || "branchCode".equals(key) || "branch".equals(key)) continue;
                    if (val.contains(",") && val.contains("\n") && val.length() > csvContent.length()) {
                        csvContent = val.trim();
                    }
                }
            }
        } else if (contentType != null && contentType.contains("application/json")) {
            companyAccount = JsonUtil.extractJsonValue(body, "companyAccount");
            branchCode     = JsonUtil.extractJsonValue(body, "branchCode");
            csvContent     = JsonUtil.extractJsonValue(body, "csv");
            if (csvContent.isEmpty()) csvContent = JsonUtil.extractJsonValue(body, "csvContent");
        } else {
            Map<String, String> form = DBHelper.parseForm(body);
            companyAccount = form.getOrDefault("companyAccount", "").trim();
            branchCode     = form.getOrDefault("branchCode", "").trim();
            csvContent     = form.getOrDefault("csv", "").trim();
            if (csvContent.isEmpty()) csvContent = form.getOrDefault("csvContent", "").trim();
        }

        if (branchCode == null || branchCode.isEmpty()) branchCode = AppConfig.DEFAULT_BRANCH;

        if (companyAccount.isEmpty()) {
            JsonUtil.sendJson(t, "{\"error\":\"Company account is required\"}");
            return;
        }
        if (csvContent.isEmpty()) {
            JsonUtil.sendJson(t, "{\"error\":\"No CSV content received. Check file upload.\"}");
            return;
        }

        // ---- EOD CHECK ----
        if (DBHelper.isEodRunning()) {
            JsonUtil.sendJson(t, "{\"error\":\"System is currently in EOD processing. Please try again later.\"}");
            return;
        }

        // ---- PARSE CSV ----
        BufferedReader br = new BufferedReader(new StringReader(csvContent));
        String headerLine;
        try { headerLine = br.readLine(); }
        catch (Exception e) { JsonUtil.sendJson(t, "{\"error\":\"Invalid CSV\"}"); return; }

        if (headerLine == null || headerLine.trim().isEmpty()) {
            JsonUtil.sendJson(t, "{\"error\":\"CSV header is empty\"}");
            return;
        }

        int[] colIdx = CsvUtil.resolveCsvColumns(headerLine);
        int nameIdx  = CsvUtil.resolveNameColumn(headerLine);

        if (colIdx[0] < 0 || colIdx[1] < 0) {
            JsonUtil.sendJson(t, "{\"error\":\"CSV must have account_number and amount columns.\"}");
            return;
        }

        List<PayrollRecord> allRecords = new ArrayList<>();
        String line;
        int lineNum = 1;
        try {
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                lineNum++;
                String[] cols = line.split(",", -1);
                if (cols.length <= colIdx[0] || cols.length <= colIdx[1]) continue;
                String acc  = CsvUtil.stripQuotes(cols[colIdx[0]].trim());
                String name = nameIdx >= 0 && nameIdx < cols.length
                        ? CsvUtil.stripQuotes(cols[nameIdx].trim()) : "N/A";
                String amtStr = cols[colIdx[1]].replaceAll("[^\\d.\\-]", "");
                if (amtStr.isEmpty()) continue;
                double amt = Double.parseDouble(amtStr);
                allRecords.add(new PayrollRecord(acc, name, amt, AppConfig.DEFAULT_CCY, lineNum));
            }
        } catch (Exception e) {
            JsonUtil.sendJson(t, "{\"error\":\"CSV parse error at line " + lineNum
                    + ": " + JsonUtil.escapeJson(e.getMessage()) + "\"}");
            return;
        }

        if (allRecords.isEmpty()) {
            JsonUtil.sendJson(t, "{\"error\":\"No records in CSV\"}");
            return;
        }

        double totalAmount = 0;
        for (PayrollRecord r : allRecords) {
            if (r.amount > 0) totalAmount += r.amount;
        }

        String batchId = "BATCH-" + System.currentTimeMillis();
        int total = allRecords.size(), success = 0, failed = 0, skipped = 0, suspense = 0;
        double successAmount = 0, suspenseAmount = 0;
        String companyBalanceBefore = "N/A", companyBalanceAfter = "N/A";

        try (Connection conn = DBHelper.getConnection()) {
            conn.setAutoCommit(false);

            // ---- Get balance before ----
            try (PreparedStatement psB = conn.prepareStatement(
                    "SELECT ACY_CURR_BALANCE FROM FCUB147.STTM_CUST_ACCOUNT WHERE CUST_AC_NO=?")) {
                psB.setString(1, companyAccount);
                try (ResultSet rs = psB.executeQuery()) {
                    if (rs.next()) companyBalanceBefore = String.format("%.2f", rs.getDouble(1));
                }
            }

            // ---- Validate Company ----
            ValidationResult compVal = ValidationEngine.validateCompanyAccount(
                    conn, companyAccount, totalAmount);
            if (!compVal.valid) {
                conn.rollback(); conn.setAutoCommit(true);
                DBHelper.auditAutoCommit("VALIDATION_FAIL", "BATCH", batchId,
                        compVal.errorMessage, "SYSTEM");
                JsonUtil.sendJson(t, "{\"error\":\"" + JsonUtil.escapeJson(compVal.errorMessage) + "\"}");
                return;
            }

            // ---- Insert Batch ----
            try (PreparedStatement ps = conn.prepareStatement(
                    "INSERT INTO PAYROLL_BATCHES (BATCH_ID, COMPANY_ACCOUNT, "
                            + "TOTAL_EMPLOYEES, TOTAL_AMOUNT, STATUS, CREATED_BY) "
                            + "VALUES (?, ?, ?, ?, 'PROCESSING', 'OPERATOR')")) {
                ps.setString(1, batchId);
                ps.setString(2, companyAccount);
                ps.setInt(3, total);
                ps.setDouble(4, totalAmount);
                ps.executeUpdate();
            }
            conn.commit();

            DBHelper.audit(conn, "BATCH_UPLOAD", "BATCH", batchId,
                    "Records: " + total + ", Amount: " + totalAmount, "OPERATOR");

            // ---- Duplicate Cache ----
            Set<String> paidCache = new HashSet<>();
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery(
                         "SELECT EMPLOYEE_ACCOUNT FROM PAYROLL_TRANSACTIONS WHERE FLEXCUBE_STATUS='SUCCESS'")) {
                while (rs.next()) paidCache.add(rs.getString(1));
            }
            Set<String> batchAccountSet = new HashSet<>();

            String logSql = "INSERT INTO PAYROLL_TRANSACTIONS (TRANSACTION_ID, BATCH_ID, "
                    + "EMPLOYEE_ACCOUNT, EMPLOYEE_NAME, AMOUNT, CURRENCY, FLEXCUBE_STATUS, "
                    + "ERROR_MESSAGE) VALUES (?,?,?,?,?,?,?,?)";
            PreparedStatement psLog = conn.prepareStatement(logSql);

            List<PayrollRecord> chunk = new ArrayList<>();
            int chunkNum = 0;

            for (int i = 0; i < allRecords.size(); i++) {
                PayrollRecord rec = allRecords.get(i);
                String txnId = "TXN-" + UUID.randomUUID().toString()
                        .substring(0, 8).toUpperCase();

                // Layer 1: Duplicate
                if (paidCache.contains(rec.account) || batchAccountSet.contains(rec.account)) {
                    skipped++;
                    logTxn(psLog, txnId, batchId, rec, "SKIPPED", "Duplicate account: " + rec.account);
                    continue;
                }

                // Layer 2: Amount
                ValidationResult amtVal = ValidationEngine.validateAmount(rec.amount);
                if (!amtVal.valid) {
                    failed++;
                    logTxn(psLog, txnId, batchId, rec, "FAILED", amtVal.errorMessage);
                    continue;
                }

                // Layer 3: Account Exists
                ValidationResult existsVal = ValidationEngine.validateAccountExists(conn, rec.account);
                if (!existsVal.valid) {
                    suspense++;
                    suspenseAmount += rec.amount;
                    logTxn(psLog, txnId, batchId, rec, "SUSPENSE", existsVal.errorMessage);
                    psLog.executeBatch(); conn.commit();
                    FlexCubeService.createSuspenseEntry(conn, txnId, batchId,
                            rec.account, rec.amount, existsVal.errorMessage);
                    conn.commit();
                    continue;
                }

                // Layer 4: Account Active
                ValidationResult activeVal = ValidationEngine.validateAccountActive(conn, rec.account);
                if (!activeVal.valid) {
                    suspense++;
                    suspenseAmount += rec.amount;
                    logTxn(psLog, txnId, batchId, rec, "SUSPENSE", activeVal.errorMessage);
                    psLog.executeBatch(); conn.commit();
                    FlexCubeService.createSuspenseEntry(conn, txnId, batchId,
                            rec.account, rec.amount, activeVal.errorMessage);
                    conn.commit();
                    continue;
                }

                // ALL PASSED
                chunk.add(rec);
                successAmount += rec.amount;
                logTxn(psLog, txnId, batchId, rec, "SUCCESS", "Inserted into DETB_UPLOAD_RTL_TELLER");
                batchAccountSet.add(rec.account);
                paidCache.add(rec.account);
                success++;

                // Simulate actual balance movement
                try {
                    FlexCubeService.simulateBalanceUpdate(conn,
                            companyAccount, rec.account, rec.amount);
                } catch (Exception balEx) {
                    System.err.println("Balance sim failed for " + rec.account + ": " + balEx.getMessage());
                }

                if (chunk.size() >= AppConfig.CHUNK_SIZE) {
                    chunkNum++;
                    FlexCubeService.insertIntoFlexcubeTeller(conn, chunk, batchId,
                            companyAccount, branchCode);
                    psLog.executeBatch(); conn.commit();
                    chunk.clear();
                }
            }

            if (!chunk.isEmpty()) {
                FlexCubeService.insertIntoFlexcubeTeller(conn, chunk, batchId,
                        companyAccount, branchCode);
            }
            psLog.executeBatch(); conn.commit();

            if (suspenseAmount > 0) {
                FlexCubeService.insertSuspenseIntoFlexcube(conn, batchId,
                        suspenseAmount, branchCode);
                conn.commit();
            }

            // Company balance after
            try (PreparedStatement psB = conn.prepareStatement(
                    "SELECT ACY_CURR_BALANCE FROM FCUB147.STTM_CUST_ACCOUNT WHERE CUST_AC_NO=?")) {
                psB.setString(1, companyAccount);
                try (ResultSet rs = psB.executeQuery()) {
                    if (rs.next()) companyBalanceAfter = String.format("%.2f", rs.getDouble(1));
                }
            }

            // Update batch
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE PAYROLL_BATCHES SET SUCCESS_COUNT=?, FAILED_COUNT=?, "
                            + "SKIPPED_COUNT=?, SUSPENSE_COUNT=?, STATUS='COMPLETED', "
                            + "PROCESSED_AT=CURRENT_TIMESTAMP WHERE BATCH_ID=?")) {
                ps.setInt(1, success); ps.setInt(2, failed);
                ps.setInt(3, skipped); ps.setInt(4, suspense);
                ps.setString(5, batchId);
                ps.executeUpdate(); conn.commit();
            }

            DBHelper.audit(conn, "BATCH_COMPLETED", "BATCH", batchId,
                    String.format("S=%d F=%d SK=%d SU=%d Amount=%.2f",
                            success, failed, skipped, suspense, successAmount), "OPERATOR");

            psLog.close();
            conn.setAutoCommit(true);

        } catch (Exception e) {
            e.printStackTrace();
            try (Connection c2 = DBHelper.getConnection()) {
                try (PreparedStatement ps = c2.prepareStatement(
                        "UPDATE PAYROLL_BATCHES SET STATUS='FAILED' WHERE BATCH_ID=?")) {
                    ps.setString(1, batchId); ps.executeUpdate();
                }
            } catch (Exception ex) { ex.printStackTrace(); }
            failed = total; success = 0; skipped = 0; suspense = 0;
        }

        String json = String.format(
                "{\"batchId\":\"%s\",\"total\":%d,\"totalAmount\":\"%.2f\","
                        + "\"successAmount\":\"%.2f\",\"suspenseAmount\":\"%.2f\","
                        + "\"success\":%d,\"skipped\":%d,\"failed\":%d,\"suspense\":%d,"
                        + "\"successCount\":%d,\"failedCount\":%d,\"skippedCount\":%d,\"suspenseCount\":%d,"
                        + "\"totalRecords\":%d,\"message\":\"Batch processed successfully\","
                        + "\"companyBalanceBefore\":\"%s\",\"companyBalanceAfter\":\"%s\"}",
                batchId, total, totalAmount, successAmount, suspenseAmount,
                success, skipped, failed, suspense,
                success, failed, skipped, suspense, total,
                companyBalanceBefore, companyBalanceAfter);
        JsonUtil.sendJson(t, json);
    }

    private void logTxn(PreparedStatement ps, String txnId,
                        String batchId, PayrollRecord rec, String status,
                        String msg) throws SQLException {
        ps.setString(1, txnId); ps.setString(2, batchId);
        ps.setString(3, rec.account); ps.setString(4, rec.employeeName);
        ps.setDouble(5, rec.amount); ps.setString(6, rec.currency);
        ps.setString(7, status);
        ps.setString(8, msg != null && msg.length() > 490 ? msg.substring(0, 490) : msg);
        ps.addBatch();
    }
}