package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.*;
import java.sql.*;
import java.util.*;

public class ProcessHandler implements HttpHandler {

    @Override
    public void handle(HttpExchange t) throws IOException {
        if (!"POST".equalsIgnoreCase(t.getRequestMethod())) {
            JsonUtil.sendJson(t, 405, "{\"error\":\"Method not allowed\"}");
            return;
        }

        try {
            String body = JsonUtil.readBody(t);
            String companyAccount = JsonUtil.extractJsonValue(body, "companyAccount");
            String branchCode     = JsonUtil.extractJsonValue(body, "branchCode");
            String csvData        = JsonUtil.extractJsonValue(body, "csv");
            String paymentType    = JsonUtil.extractJsonValue(body, "paymentType");

            // Default values
            if (branchCode == null || branchCode.isEmpty()) branchCode = AppConfig.DEFAULT_BRANCH;
            if (paymentType == null || paymentType.isEmpty()) paymentType = "INTERNAL";
            paymentType = paymentType.toUpperCase().trim();

            // Validate inputs
            if (companyAccount == null || companyAccount.isEmpty()) {
                JsonUtil.sendJson(t, 400, "{\"error\":\"Company account is required\"}");
                return;
            }
            if (csvData == null || csvData.isEmpty()) {
                JsonUtil.sendJson(t, 400, "{\"error\":\"CSV data is required\"}");
                return;
            }

            System.out.println("[Process] Type=" + paymentType
                    + " Company=" + companyAccount + " Branch=" + branchCode);

            // Route to correct processor
            String result;
            switch (paymentType) {
                case "ACH":
                    result = processACH(csvData, companyAccount, branchCode);
                    break;
                case "WALKIN":
                    result = processWalkin(csvData, companyAccount, branchCode);
                    break;
                case "INTERNAL":
                default:
                    result = processInternal(csvData, companyAccount, branchCode);
                    break;
            }

            JsonUtil.sendJson(t, 200, result);

        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, 500,
                    "{\"error\":\"" + JsonUtil.escapeJson(e.getMessage()) + "\"}");
        }
    }

    // ================================================================
    // ================== INTERNAL PROCESSING (EXISTING LOGIC) ========
    // ================================================================

    private String processInternal(String csvData, String companyAccount,
                                   String branchCode) throws Exception {

        String[] lines = csvData.split("\n");
        if (lines.length < 2) return "{\"error\":\"CSV has no data rows\"}";

        String headerLine = lines[0].trim();
        int[] cols = CsvUtil.resolveCsvColumns(headerLine);
        int nameCol = CsvUtil.resolveNameColumn(headerLine);
        int accIdx = cols[0], amtIdx = cols[1];

        if (accIdx < 0 || amtIdx < 0) {
            return "{\"error\":\"CSV missing account_number or amount column\"}";
        }

        // Parse records
        List<PayrollRecord> records = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split(",");

            String account = accIdx < parts.length ? CsvUtil.stripQuotes(parts[accIdx]) : "";
            String name = nameCol >= 0 && nameCol < parts.length
                    ? CsvUtil.stripQuotes(parts[nameCol]) : "Unknown";
            double amount = 0;
            try {
                amount = Double.parseDouble(
                        CsvUtil.stripQuotes(amtIdx < parts.length ? parts[amtIdx] : "0")
                                .replaceAll("[^0-9.\\-]", ""));
            } catch (NumberFormatException e) { /* skip */ }

            if (!account.isEmpty()) {
                records.add(new PayrollRecord(account, name, amount, "EGP", i + 1));
            }
        }

        if (records.isEmpty()) return "{\"error\":\"No valid records found in CSV\"}";

        // Process with database
        try (Connection conn = DBHelper.getConnection()) {
            conn.setAutoCommit(false);

            // Validate company account
            String companyError = validateCompanyAccount(conn, companyAccount, records);
            if (companyError != null) return companyError;

            // Get balance before
            double balanceBefore = getBalance(conn, companyAccount);

            // Generate batch ID
            String batchId = "BATCH-" + System.currentTimeMillis();

            // Create batch record
            createBatch(conn, batchId, companyAccount, records.size(),
                    AppConfig.PAY_TYPE_INTERNAL);

            // Load paid cache
            Set<String> paidCache = ValidationEngine.loadPaidCache(conn);
            Set<String> batchAccountSet = new HashSet<>();

            // Process each record
            List<PayrollRecord> validRecords = new ArrayList<>();
            int successCount = 0, failedCount = 0, skippedCount = 0, suspenseCount = 0;
            double successAmount = 0, suspenseAmount = 0;

            for (PayrollRecord rec : records) {
                ValidationResult vr = ValidationEngine.validateInternal(
                        conn, rec, paidCache, batchAccountSet);

                if (vr.valid) {
                    validRecords.add(rec);
                    batchAccountSet.add(rec.account);
                    successCount++;
                    successAmount += rec.amount;

                    // Log success transaction
                    logTransaction(conn, batchId, rec.account, rec.employeeName,
                            rec.amount, "SUCCESS", null);

                } else if ("DUPLICATE".equals(vr.errorCode)) {
                    skippedCount++;
                    logTransaction(conn, batchId, rec.account, rec.employeeName,
                            rec.amount, "SKIPPED", vr.errorMessage);

                } else if ("INVALID_AMOUNT".equals(vr.errorCode)
                        || "AMOUNT_EXCEEDED".equals(vr.errorCode)) {
                    failedCount++;
                    logTransaction(conn, batchId, rec.account, rec.employeeName,
                            rec.amount, "FAILED", vr.errorMessage);

                } else {
                    // Account not found or blocked → SUSPENSE
                    suspenseCount++;
                    suspenseAmount += rec.amount;

                    String txnId = logTransaction(conn, batchId, rec.account,
                            rec.employeeName, rec.amount, "SUSPENSE", vr.errorMessage);

                    FlexCubeService.createSuspenseEntry(conn, txnId, batchId,
                            rec.account, rec.amount, vr.errorMessage);

                    FlexCubeService.insertSuspenseIntoFlexcube(conn, batchId,
                            rec.amount, branchCode);
                }
            }

            // Insert valid records into FlexCube (chunked)
            if (!validRecords.isEmpty()) {
                for (int i = 0; i < validRecords.size(); i += AppConfig.CHUNK_SIZE) {
                    int end = Math.min(i + AppConfig.CHUNK_SIZE, validRecords.size());
                    List<PayrollRecord> chunk = validRecords.subList(i, end);
                    FlexCubeService.insertIntoFlexcubeTeller(
                            conn, chunk, batchId, companyAccount, branchCode);
                }

                // Simulate balance update
                simulateBalanceUpdate(conn, companyAccount, validRecords);
            }

            // Update batch
            updateBatch(conn, batchId, successCount, failedCount,
                    skippedCount, suspenseCount, successAmount);

            // Audit
            DBHelper.insertAudit(conn, "BATCH_COMPLETED", "BATCH", batchId,
                    "Internal batch: S=" + successCount + " F=" + failedCount
                            + " SK=" + skippedCount + " SU=" + suspenseCount,
                    "SYSTEM", "127.0.0.1");

            conn.commit();

            double balanceAfter = getBalance(conn, companyAccount);

            return buildResponse(batchId, records.size(), successCount,
                    failedCount, skippedCount, suspenseCount,
                    successAmount, suspenseAmount,
                    balanceBefore, balanceAfter, "INTERNAL");
        }
    }

    // ================================================================
    // ================== ACH PROCESSING (NEW) ========================
    // ================================================================

    private String processACH(String csvData, String companyAccount,
                              String branchCode) throws Exception {

        String[] lines = csvData.split("\n");
        if (lines.length < 2) return "{\"error\":\"CSV has no data rows\"}";

        String headerLine = lines[0].trim();
        int[] cols = CsvUtil.resolveACHColumns(headerLine);
        int nameCol = CsvUtil.resolveNameColumn(headerLine);
        int ibanIdx = cols[0], bankIdx = cols[1], amtIdx = cols[2];

        if (ibanIdx < 0) return "{\"error\":\"CSV missing 'iban' column\"}";
        if (amtIdx < 0) return "{\"error\":\"CSV missing 'amount' column\"}";

        // Parse records
        List<ACHRecord> records = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split(",");

            String name = nameCol >= 0 && nameCol < parts.length
                    ? CsvUtil.stripQuotes(parts[nameCol]) : "Unknown";
            String iban = ibanIdx < parts.length
                    ? CsvUtil.stripQuotes(parts[ibanIdx]).replaceAll("\\s+", "").toUpperCase() : "";
            String bankCode = bankIdx >= 0 && bankIdx < parts.length
                    ? CsvUtil.stripQuotes(parts[bankIdx]) : "";
            double amount = 0;
            try {
                amount = Double.parseDouble(
                        CsvUtil.stripQuotes(amtIdx < parts.length ? parts[amtIdx] : "0")
                                .replaceAll("[^0-9.\\-]", ""));
            } catch (NumberFormatException e) { /* skip */ }

            if (!iban.isEmpty()) {
                records.add(new ACHRecord(name, iban, bankCode, amount, "EGP", i + 1));
            }
        }

        if (records.isEmpty()) return "{\"error\":\"No valid ACH records found\"}";

        // Process with database
        try (Connection conn = DBHelper.getConnection()) {
            conn.setAutoCommit(false);

            // Validate company account
            String companyError = validateCompanyAccount(conn, companyAccount, records);
            if (companyError != null) return companyError;

            double balanceBefore = getBalance(conn, companyAccount);

            String batchId = "BATCH-ACH-" + System.currentTimeMillis();
            double totalAmount = records.stream().mapToDouble(r -> r.amount).sum();

            createBatch(conn, batchId, companyAccount, records.size(),
                    AppConfig.PAY_TYPE_ACH);

            // Validate and sort
            List<ACHRecord> validRecords = new ArrayList<>();
            int successCount = 0, failedCount = 0, suspenseCount = 0;
            double successAmount = 0, suspenseAmount = 0;

            for (ACHRecord rec : records) {
                ValidationResult vr = ValidationEngine.validateACH(rec);

                if (vr.valid) {
                    validRecords.add(rec);
                    successCount++;
                    successAmount += rec.amount;

                    logTransaction(conn, batchId, rec.iban, rec.employeeName,
                            rec.amount, "SUCCESS", null);

                } else if ("INVALID_AMOUNT".equals(vr.errorCode)
                        || "AMOUNT_EXCEEDED".equals(vr.errorCode)) {
                    failedCount++;
                    logTransaction(conn, batchId, rec.iban, rec.employeeName,
                            rec.amount, "FAILED", vr.errorMessage);

                } else {
                    // IBAN validation failed → SUSPENSE
                    suspenseCount++;
                    suspenseAmount += rec.amount;
                    FlexCubeService.createACHSuspense(
                            conn, batchId, rec, vr.errorMessage);
                }
            }

            // Insert valid ACH records
            if (!validRecords.isEmpty()) {
                FlexCubeService.insertIntoACHClearing(
                        conn, validRecords, batchId, companyAccount, branchCode);

                // Debit company for ACH transfers
                debitCompanyBalance(conn, companyAccount, successAmount);
            }

            updateBatch(conn, batchId, successCount, failedCount,
                    0, suspenseCount, successAmount);

            DBHelper.insertAudit(conn, "BATCH_COMPLETED", "BATCH", batchId,
                    "ACH batch: S=" + successCount + " F=" + failedCount
                            + " SU=" + suspenseCount,
                    "SYSTEM", "127.0.0.1");

            conn.commit();

            double balanceAfter = getBalance(conn, companyAccount);

            return buildResponse(batchId, records.size(), successCount,
                    failedCount, 0, suspenseCount,
                    successAmount, suspenseAmount,
                    balanceBefore, balanceAfter, "ACH");
        }
    }

    // ================================================================
    // ================== WALKIN PROCESSING (NEW) =====================
    // ================================================================

    private String processWalkin(String csvData, String companyAccount,
                                 String branchCode) throws Exception {

        String[] lines = csvData.split("\n");
        if (lines.length < 2) return "{\"error\":\"CSV has no data rows\"}";

        String headerLine = lines[0].trim();
        int[] cols = CsvUtil.resolveWalkinColumns(headerLine);
        int nameCol = CsvUtil.resolveNameColumn(headerLine);
        int nidIdx = cols[0], branchIdx = cols[1], amtIdx = cols[2];

        if (nidIdx < 0) return "{\"error\":\"CSV missing 'national_id' column\"}";
        if (amtIdx < 0) return "{\"error\":\"CSV missing 'amount' column\"}";

        // Parse records
        List<WalkinRecord> records = new ArrayList<>();
        for (int i = 1; i < lines.length; i++) {
            String line = lines[i].trim();
            if (line.isEmpty()) continue;
            String[] parts = line.split(",");

            String name = nameCol >= 0 && nameCol < parts.length
                    ? CsvUtil.stripQuotes(parts[nameCol]) : "Unknown";
            String nid = nidIdx < parts.length
                    ? CsvUtil.stripQuotes(parts[nidIdx]).replaceAll("[^0-9]", "") : "";
            String pickupBranch = branchIdx >= 0 && branchIdx < parts.length
                    ? CsvUtil.stripQuotes(parts[branchIdx]) : branchCode;
            double amount = 0;
            try {
                amount = Double.parseDouble(
                        CsvUtil.stripQuotes(amtIdx < parts.length ? parts[amtIdx] : "0")
                                .replaceAll("[^0-9.\\-]", ""));
            } catch (NumberFormatException e) { /* skip */ }

            if (!nid.isEmpty()) {
                records.add(new WalkinRecord(name, nid, amount, "EGP", pickupBranch, i + 1));
            }
        }

        if (records.isEmpty()) return "{\"error\":\"No valid Walk-in records found\"}";

        // Process with database
        try (Connection conn = DBHelper.getConnection()) {
            conn.setAutoCommit(false);

            // Validate company account
            String companyError = validateCompanyAccount(conn, companyAccount, records);
            if (companyError != null) return companyError;

            double balanceBefore = getBalance(conn, companyAccount);

            String batchId = "BATCH-WLK-" + System.currentTimeMillis();

            createBatch(conn, batchId, companyAccount, records.size(),
                    AppConfig.PAY_TYPE_WALKIN);

            // Validate and sort
            List<WalkinRecord> validRecords = new ArrayList<>();
            int successCount = 0, failedCount = 0, suspenseCount = 0;
            double successAmount = 0, suspenseAmount = 0;

            for (WalkinRecord rec : records) {
                ValidationResult vr = ValidationEngine.validateWalkin(rec);

                if (vr.valid) {
                    validRecords.add(rec);
                    successCount++;
                    successAmount += rec.amount;

                    logTransaction(conn, batchId, "NID:" + rec.nationalId,
                            rec.beneficiaryName, rec.amount, "SUCCESS", null);

                } else if ("INVALID_AMOUNT".equals(vr.errorCode)
                        || "AMOUNT_EXCEEDED".equals(vr.errorCode)) {
                    failedCount++;
                    logTransaction(conn, batchId, "NID:" + rec.nationalId,
                            rec.beneficiaryName, rec.amount, "FAILED", vr.errorMessage);

                } else {
                    // NID validation failed → SUSPENSE
                    suspenseCount++;
                    suspenseAmount += rec.amount;
                    FlexCubeService.createWalkinSuspense(
                            conn, batchId, rec, vr.errorMessage);
                }
            }

            // Insert valid Walk-in records
            if (!validRecords.isEmpty()) {
                FlexCubeService.createNationalIDRemittance(
                        conn, validRecords, batchId, companyAccount, branchCode);

                // Debit company for remittances
                debitCompanyBalance(conn, companyAccount, successAmount);
            }

            updateBatch(conn, batchId, successCount, failedCount,
                    0, suspenseCount, successAmount);

            DBHelper.insertAudit(conn, "BATCH_COMPLETED", "BATCH", batchId,
                    "Walkin batch: S=" + successCount + " F=" + failedCount
                            + " SU=" + suspenseCount,
                    "SYSTEM", "127.0.0.1");

            conn.commit();

            double balanceAfter = getBalance(conn, companyAccount);

            return buildResponse(batchId, records.size(), successCount,
                    failedCount, 0, suspenseCount,
                    successAmount, suspenseAmount,
                    balanceBefore, balanceAfter, "WALKIN");
        }
    }

    // ================================================================
    // ================== SHARED HELPER METHODS ========================
    // ================================================================

    private String validateCompanyAccount(Connection conn, String companyAccount,
                                          List<?> records) throws SQLException {

        // Check exists
        ValidationResult vr = ValidationEngine.checkAccountExists(conn, companyAccount);
        if (!vr.valid) {
            return "{\"error\":\"Company account " + companyAccount + " not found\"}";
        }

        // Check active
        vr = ValidationEngine.checkAccountActive(conn, companyAccount);
        if (!vr.valid) {
            return "{\"error\":\"Company account " + companyAccount
                    + " is not active: " + vr.errorMessage + "\"}";
        }

        // Check balance
        double balance = getBalance(conn, companyAccount);
        double totalAmount = 0;
        for (Object rec : records) {
            if (rec instanceof PayrollRecord) totalAmount += ((PayrollRecord) rec).amount;
            else if (rec instanceof ACHRecord) totalAmount += ((ACHRecord) rec).amount;
            else if (rec instanceof WalkinRecord) totalAmount += ((WalkinRecord) rec).amount;
        }

        // Only check positive amounts
        double positiveTotal = 0;
        for (Object rec : records) {
            double amt = 0;
            if (rec instanceof PayrollRecord) amt = ((PayrollRecord) rec).amount;
            else if (rec instanceof ACHRecord) amt = ((ACHRecord) rec).amount;
            else if (rec instanceof WalkinRecord) amt = ((WalkinRecord) rec).amount;
            if (amt > 0) positiveTotal += amt;
        }

        if (balance < positiveTotal) {
            return "{\"error\":\"Company balance " + String.format("%.2f", balance)
                    + " < required " + String.format("%.2f", positiveTotal) + "\"}";
        }

        return null; // No error
    }

    private double getBalance(Connection conn, String account) throws SQLException {
        String sql = "SELECT ACY_CURR_BALANCE FROM FCUB147.STTM_CUST_ACCOUNT WHERE CUST_AC_NO = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, account);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) return rs.getDouble(1);
            }
        }
        return 0;
    }

    private void createBatch(Connection conn, String batchId, String companyAccount,
                             int totalEmployees, String paymentType) throws SQLException {
        String sql = "INSERT INTO PAYROLL_BATCHES "
                + "(BATCH_ID, COMPANY_ACCOUNT, TOTAL_EMPLOYEES, STATUS, CREATED_BY, PAYMENT_TYPE) "
                + "VALUES (?, ?, ?, 'PROCESSING', 'SYSTEM', ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, batchId);
            ps.setString(2, companyAccount);
            ps.setInt(3, totalEmployees);
            ps.setString(4, paymentType);
            ps.executeUpdate();
        }
    }

    private void updateBatch(Connection conn, String batchId,
                             int success, int failed, int skipped, int suspense,
                             double successAmount) throws SQLException {
        String sql = "UPDATE PAYROLL_BATCHES SET "
                + "SUCCESS_COUNT=?, FAILED_COUNT=?, SKIPPED_COUNT=?, SUSPENSE_COUNT=?, "
                + "TOTAL_AMOUNT=?, STATUS='COMPLETED', PROCESSED_AT=CURRENT_TIMESTAMP "
                + "WHERE BATCH_ID=?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setInt(1, success);
            ps.setInt(2, failed);
            ps.setInt(3, skipped);
            ps.setInt(4, suspense);
            ps.setDouble(5, successAmount);
            ps.setString(6, batchId);
            ps.executeUpdate();
        }
    }

    private String logTransaction(Connection conn, String batchId,
                                  String account, String name, double amount,
                                  String status, String errorMsg) throws SQLException {
        String txnId = "TXN-" + java.util.UUID.randomUUID().toString()
                .substring(0, 8).toUpperCase();
        String sql = "INSERT INTO PAYROLL_TRANSACTIONS "
                + "(TRANSACTION_ID, BATCH_ID, EMPLOYEE_ACCOUNT, EMPLOYEE_NAME, "
                + "AMOUNT, CURRENCY, FLEXCUBE_STATUS, ERROR_MESSAGE) "
                + "VALUES (?, ?, ?, ?, ?, 'EGP', ?, ?)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, txnId);
            ps.setString(2, batchId);
            ps.setString(3, account);
            ps.setString(4, name);
            ps.setDouble(5, amount);
            ps.setString(6, status);
            ps.setString(7, errorMsg);
            ps.executeUpdate();
        }
        return txnId;
    }

    private void simulateBalanceUpdate(Connection conn, String companyAccount,
                                       List<PayrollRecord> records) throws SQLException {

        String disableTrigger = "ALTER TRIGGER TRG_EXT_COREACCOUNT DISABLE";
        String enableTrigger  = "ALTER TRIGGER TRG_EXT_COREACCOUNT ENABLE";

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(disableTrigger);
        }

        try {
            // Debit company
            String debitSql = "UPDATE FCUB147.STTM_CUST_ACCOUNT "
                    + "SET ACY_CURR_BALANCE = ACY_CURR_BALANCE - ?, "
                    + "LCY_CURR_BALANCE = LCY_CURR_BALANCE - ? "
                    + "WHERE CUST_AC_NO = ?";

            // Credit employees
            String creditSql = "UPDATE FCUB147.STTM_CUST_ACCOUNT "
                    + "SET ACY_CURR_BALANCE = ACY_CURR_BALANCE + ?, "
                    + "LCY_CURR_BALANCE = LCY_CURR_BALANCE + ? "
                    + "WHERE CUST_AC_NO = ?";

            double totalAmount = 0;
            try (PreparedStatement psCredit = conn.prepareStatement(creditSql)) {
                for (PayrollRecord rec : records) {
                    totalAmount += rec.amount;
                    psCredit.setDouble(1, rec.amount);
                    psCredit.setDouble(2, rec.amount);
                    psCredit.setString(3, rec.account);
                    psCredit.addBatch();
                }
                psCredit.executeBatch();
            }

            try (PreparedStatement psDebit = conn.prepareStatement(debitSql)) {
                psDebit.setDouble(1, totalAmount);
                psDebit.setDouble(2, totalAmount);
                psDebit.setString(3, companyAccount);
                psDebit.executeUpdate();
            }

        } finally {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(enableTrigger);
            }
        }
    }

    private void debitCompanyBalance(Connection conn, String companyAccount,
                                     double amount) throws SQLException {

        String disableTrigger = "ALTER TRIGGER TRG_EXT_COREACCOUNT DISABLE";
        String enableTrigger  = "ALTER TRIGGER TRG_EXT_COREACCOUNT ENABLE";

        try (Statement stmt = conn.createStatement()) {
            stmt.execute(disableTrigger);
        }

        try {
            String sql = "UPDATE FCUB147.STTM_CUST_ACCOUNT "
                    + "SET ACY_CURR_BALANCE = ACY_CURR_BALANCE - ?, "
                    + "LCY_CURR_BALANCE = LCY_CURR_BALANCE - ? "
                    + "WHERE CUST_AC_NO = ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setDouble(1, amount);
                ps.setDouble(2, amount);
                ps.setString(3, companyAccount);
                ps.executeUpdate();
            }
        } finally {
            try (Statement stmt = conn.createStatement()) {
                stmt.execute(enableTrigger);
            }
        }
    }

    private String buildResponse(String batchId, int total,
                                 int success, int failed, int skipped, int suspense,
                                 double successAmount, double suspenseAmount,
                                 double balBefore, double balAfter, String paymentType) {

        return "{"
                + "\"batchId\":\"" + batchId + "\","
                + "\"paymentType\":\"" + paymentType + "\","
                + "\"total\":" + total + ","
                + "\"success\":" + success + ","
                + "\"failed\":" + failed + ","
                + "\"skipped\":" + skipped + ","
                + "\"suspense\":" + suspense + ","
                + "\"successCount\":" + success + ","
                + "\"failedCount\":" + failed + ","
                + "\"skippedCount\":" + skipped + ","
                + "\"suspenseCount\":" + suspense + ","
                + "\"totalRecords\":" + total + ","
                + "\"successAmount\":\"" + String.format("%.2f", successAmount) + "\","
                + "\"suspenseAmount\":\"" + String.format("%.2f", suspenseAmount) + "\","
                + "\"companyBalanceBefore\":\"" + String.format("%.2f", balBefore) + "\","
                + "\"companyBalanceAfter\":\"" + String.format("%.2f", balAfter) + "\","
                + "\"message\":\"" + paymentType + " batch processed successfully\""
                + "}";
    }
}