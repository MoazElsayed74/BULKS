package bulktransactionpayment;

import java.sql.*;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.UUID;

public class FlexCubeService {

    // ================================================================
    // ================== EXISTING (NO CHANGE) ========================
    // ================================================================

    public static String generateTrnRefNo() {
        String datePart = new SimpleDateFormat("yyMMdd").format(new java.util.Date());
        String randomPart = UUID.randomUUID().toString().replaceAll("-", "")
                .substring(0, 8).toUpperCase();
        return "BP" + datePart + randomPart;
    }

    // Internal INSERT (existing — unchanged)
    public static void insertIntoFlexcubeTeller(Connection conn,
                                                List<PayrollRecord> records, String batchId,
                                                String companyAccount, String branchCode) throws SQLException {

        String sql = "INSERT INTO FCUB147.DETB_UPLOAD_RTL_TELLER ("
                + "TRN_REF_NO, PRODUCT_CODE, BRANCH_CODE, "
                + "TXN_ACC, TXN_CCY, TXN_AMOUNT, TXN_BRANCH, TXN_TRN_CODE, "
                + "OFS_ACC, OFS_CCY, OFS_AMOUNT, OFS_BRANCH, OFS_TRN_CODE, "
                + "TRN_DT, VALUE_DT, "
                + "RECORD_STAT, AUTH_STAT, MAKER_ID, MAKER_DT_STAMP, "
                + "MODULE, NARRATIVE, XREF, "
                + "EXCH_RATE, LCY_AMOUNT, "
                + "ESN, EVENT_CODE, MOD_NO, BENEF_NAME"
                + ") VALUES ("
                + "?, ?, ?, "
                + "?, ?, ?, ?, ?, "
                + "?, ?, ?, ?, ?, "
                + "SYSDATE, SYSDATE, "
                + "?, ?, ?, SYSDATE, "
                + "?, ?, ?, "
                + "?, ?, "
                + "?, ?, ?, ?"
                + ")";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            for (PayrollRecord rec : records) {
                String trnRef = generateTrnRefNo();
                ps.setString(1,  trnRef);
                ps.setString(2,  "BULK");
                ps.setString(3,  branchCode);
                ps.setString(4,  rec.account);
                ps.setString(5,  rec.currency);
                ps.setDouble(6,  rec.amount);
                ps.setString(7,  branchCode);
                ps.setString(8,  "010");
                ps.setString(9,  companyAccount);
                ps.setString(10, rec.currency);
                ps.setDouble(11, rec.amount);
                ps.setString(12, branchCode);
                ps.setString(13, "510");
                ps.setString(14, "O");
                ps.setString(15, "U");
                ps.setString(16, "SYSTEM");
                ps.setString(17, "RT");
                ps.setString(18, "Bulk Payroll - " + batchId);
                ps.setString(19, batchId);
                ps.setDouble(20, 1.0);
                ps.setDouble(21, rec.amount);
                ps.setInt(22, 0);
                ps.setString(23, "INIT");
                ps.setInt(24, 0);
                ps.setString(25, rec.employeeName);
                ps.addBatch();
            }
            ps.executeBatch();
        }
    }

    // Suspense GL Entry (existing — unchanged)
    public static void insertSuspenseIntoFlexcube(Connection conn, String batchId,
                                                  double amount, String branchCode) throws SQLException {
        String sql = "INSERT INTO FCUB147.DETB_UPLOAD_RTL_TELLER ("
                + "TRN_REF_NO, PRODUCT_CODE, BRANCH_CODE, "
                + "TXN_ACC, TXN_CCY, TXN_AMOUNT, TXN_BRANCH, TXN_TRN_CODE, "
                + "TRN_DT, VALUE_DT, RECORD_STAT, AUTH_STAT, MAKER_ID, MAKER_DT_STAMP, "
                + "MODULE, NARRATIVE, XREF, ESN, EVENT_CODE, MOD_NO"
                + ") VALUES ("
                + "?, 'BULK', ?, "
                + "?, 'EGP', ?, ?, '010', "
                + "SYSDATE, SYSDATE, 'O', 'U', 'SYSTEM', SYSDATE, "
                + "'RT', ?, ?, 0, 'INIT', 0)";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, generateTrnRefNo());
            ps.setString(2, branchCode);
            ps.setString(3, AppConfig.SUSPENSE_GL);
            ps.setDouble(4, amount);
            ps.setString(5, branchCode);
            ps.setString(6, "Suspense - " + batchId);
            ps.setString(7, batchId);
            ps.executeUpdate();
        }
    }

    // Suspense DB Entry (existing — unchanged)
    public static void createSuspenseEntry(Connection conn, String txnId,
                                           String batchId, String account, double amount,
                                           String reason) throws SQLException {
        String sql = "INSERT INTO SUSPENSE_ENTRIES (SUSPENSE_ID, TRANSACTION_ID, "
                + "BATCH_ID, EMPLOYEE_ACCOUNT, AMOUNT, SUSPENSE_GL, REASON, STATUS) "
                + "VALUES (?, ?, ?, ?, ?, ?, ?, 'OPEN')";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, "SUSP-" + UUID.randomUUID().toString()
                    .substring(0, 8).toUpperCase());
            ps.setString(2, txnId);
            ps.setString(3, batchId);
            ps.setString(4, account);
            ps.setDouble(5, amount);
            ps.setString(6, AppConfig.SUSPENSE_GL);
            ps.setString(7, reason);
            ps.executeUpdate();
        }
    }

    // ================================================================
    // ================== NEW: ACH CLEARING INSERT ====================
    // ================================================================

    /**
     * Insert ACH records into ACH_TRANSACTIONS table
     * + Create FlexCube teller entry for each (Company → ACH Clearing)
     */
    public static void insertIntoACHClearing(Connection conn,
                                             List<ACHRecord> records, String batchId,
                                             String companyAccount, String branchCode) throws SQLException {

        // 1. Insert into ACH_TRANSACTIONS table
        String achSql = "INSERT INTO ACH_TRANSACTIONS ("
                + "ACH_ID, BATCH_ID, EMPLOYEE_NAME, IBAN, BANK_CODE, "
                + "AMOUNT, CURRENCY, STATUS"
                + ") VALUES (?, ?, ?, ?, ?, ?, ?, 'PENDING')";

        // 2. Insert into FlexCube teller (Company debit → ACH clearing credit)
        String flexSql = "INSERT INTO FCUB147.DETB_UPLOAD_RTL_TELLER ("
                + "TRN_REF_NO, PRODUCT_CODE, BRANCH_CODE, "
                + "TXN_ACC, TXN_CCY, TXN_AMOUNT, TXN_BRANCH, TXN_TRN_CODE, "
                + "OFS_ACC, OFS_CCY, OFS_AMOUNT, OFS_BRANCH, OFS_TRN_CODE, "
                + "TRN_DT, VALUE_DT, "
                + "RECORD_STAT, AUTH_STAT, MAKER_ID, MAKER_DT_STAMP, "
                + "MODULE, NARRATIVE, XREF, "
                + "EXCH_RATE, LCY_AMOUNT, "
                + "ESN, EVENT_CODE, MOD_NO, BENEF_NAME"
                + ") VALUES ("
                + "?, ?, ?, "
                + "?, ?, ?, ?, ?, "
                + "?, ?, ?, ?, ?, "
                + "SYSDATE, SYSDATE, "
                + "?, ?, ?, SYSDATE, "
                + "?, ?, ?, "
                + "?, ?, "
                + "?, ?, ?, ?"
                + ")";

        try (PreparedStatement psAch  = conn.prepareStatement(achSql);
             PreparedStatement psFlex = conn.prepareStatement(flexSql)) {

            for (ACHRecord rec : records) {
                String achId  = "ACH-" + UUID.randomUUID().toString()
                        .substring(0, 8).toUpperCase();
                String trnRef = generateTrnRefNo();

                // --- ACH_TRANSACTIONS ---
                psAch.setString(1, achId);
                psAch.setString(2, batchId);
                psAch.setString(3, rec.employeeName);
                psAch.setString(4, rec.iban);
                psAch.setString(5, rec.bankCode);
                psAch.setDouble(6, rec.amount);
                psAch.setString(7, rec.currency);
                psAch.addBatch();

                // --- FlexCube Teller Entry ---
                // TXN side = ACH Clearing account (credit — money going out to other bank)
                // OFS side = Company account (debit — money leaving company)
                psFlex.setString(1,  trnRef);
                psFlex.setString(2,  AppConfig.ACH_PRODUCT_CODE);    // "ACHP"
                psFlex.setString(3,  branchCode);

                psFlex.setString(4,  rec.iban);                      // TXN_ACC = IBAN
                psFlex.setString(5,  rec.currency);                  // TXN_CCY
                psFlex.setDouble(6,  rec.amount);                    // TXN_AMOUNT
                psFlex.setString(7,  branchCode);                    // TXN_BRANCH
                psFlex.setString(8,  "010");                         // Credit

                psFlex.setString(9,  companyAccount);                // OFS_ACC = Company
                psFlex.setString(10, rec.currency);                  // OFS_CCY
                psFlex.setDouble(11, rec.amount);                    // OFS_AMOUNT
                psFlex.setString(12, branchCode);                    // OFS_BRANCH
                psFlex.setString(13, "510");                         // Debit

                psFlex.setString(14, "O");                           // RECORD_STAT
                psFlex.setString(15, "U");                           // AUTH_STAT
                psFlex.setString(16, "SYSTEM");                      // MAKER_ID

                psFlex.setString(17, AppConfig.ACH_MODULE);          // "AC"
                psFlex.setString(18, "ACH Transfer - " + rec.iban);  // NARRATIVE
                psFlex.setString(19, batchId);                       // XREF

                psFlex.setDouble(20, 1.0);                           // EXCH_RATE
                psFlex.setDouble(21, rec.amount);                    // LCY_AMOUNT

                psFlex.setInt(22, 0);                                // ESN
                psFlex.setString(23, "INIT");                        // EVENT_CODE
                psFlex.setInt(24, 0);                                // MOD_NO
                psFlex.setString(25, rec.employeeName);              // BENEF_NAME
                psFlex.addBatch();
            }

            psAch.executeBatch();
            psFlex.executeBatch();
        }
    }

    // ================================================================
    // ================== NEW: WALK-IN REMITTANCE INSERT ===============
    // ================================================================

    /**
     * Insert Walk-in records into WALKIN_REMITTANCES table
     * + Create FlexCube teller entry (Company → Remittance GL)
     */
    public static void createNationalIDRemittance(Connection conn,
                                                  List<WalkinRecord> records, String batchId,
                                                  String companyAccount, String branchCode) throws SQLException {

        // 1. Insert into WALKIN_REMITTANCES table
        String walkinSql = "INSERT INTO WALKIN_REMITTANCES ("
                + "REMITTANCE_ID, BATCH_ID, BENEFICIARY_NAME, NATIONAL_ID, "
                + "AMOUNT, CURRENCY, STATUS, PICKUP_BRANCH"
                + ") VALUES (?, ?, ?, ?, ?, ?, 'PENDING', ?)";

        // 2. Insert into FlexCube teller (Company debit → Remittance credit)
        String flexSql = "INSERT INTO FCUB147.DETB_UPLOAD_RTL_TELLER ("
                + "TRN_REF_NO, PRODUCT_CODE, BRANCH_CODE, "
                + "TXN_ACC, TXN_CCY, TXN_AMOUNT, TXN_BRANCH, TXN_TRN_CODE, "
                + "OFS_ACC, OFS_CCY, OFS_AMOUNT, OFS_BRANCH, OFS_TRN_CODE, "
                + "TRN_DT, VALUE_DT, "
                + "RECORD_STAT, AUTH_STAT, MAKER_ID, MAKER_DT_STAMP, "
                + "MODULE, NARRATIVE, XREF, "
                + "EXCH_RATE, LCY_AMOUNT, "
                + "ESN, EVENT_CODE, MOD_NO, BENEF_NAME"
                + ") VALUES ("
                + "?, ?, ?, "
                + "?, ?, ?, ?, ?, "
                + "?, ?, ?, ?, ?, "
                + "SYSDATE, SYSDATE, "
                + "?, ?, ?, SYSDATE, "
                + "?, ?, ?, "
                + "?, ?, "
                + "?, ?, ?, ?"
                + ")";

        try (PreparedStatement psWalk = conn.prepareStatement(walkinSql);
             PreparedStatement psFlex = conn.prepareStatement(flexSql)) {

            for (WalkinRecord rec : records) {
                String remitId = "RMT-" + UUID.randomUUID().toString()
                        .substring(0, 8).toUpperCase();
                String trnRef  = generateTrnRefNo();

                // --- WALKIN_REMITTANCES ---
                psWalk.setString(1, remitId);
                psWalk.setString(2, batchId);
                psWalk.setString(3, rec.beneficiaryName);
                psWalk.setString(4, rec.nationalId);
                psWalk.setDouble(5, rec.amount);
                psWalk.setString(6, rec.currency);
                psWalk.setString(7, rec.pickupBranch != null
                        ? rec.pickupBranch : branchCode);
                psWalk.addBatch();

                // --- FlexCube Teller Entry ---
                // TXN side = National ID as reference (credit — remittance created)
                // OFS side = Company account (debit — money leaving company)
                psFlex.setString(1,  trnRef);
                psFlex.setString(2,  AppConfig.WALKIN_PRODUCT_CODE); // "RMTP"
                psFlex.setString(3,  branchCode);

                psFlex.setString(4,  "NID-" + rec.nationalId);      // TXN_ACC
                psFlex.setString(5,  rec.currency);                  // TXN_CCY
                psFlex.setDouble(6,  rec.amount);                    // TXN_AMOUNT
                psFlex.setString(7,  branchCode);                    // TXN_BRANCH
                psFlex.setString(8,  "010");                         // Credit

                psFlex.setString(9,  companyAccount);                // OFS_ACC
                psFlex.setString(10, rec.currency);                  // OFS_CCY
                psFlex.setDouble(11, rec.amount);                    // OFS_AMOUNT
                psFlex.setString(12, branchCode);                    // OFS_BRANCH
                psFlex.setString(13, "510");                         // Debit

                psFlex.setString(14, "O");                           // RECORD_STAT
                psFlex.setString(15, "U");                           // AUTH_STAT
                psFlex.setString(16, "SYSTEM");                      // MAKER_ID

                psFlex.setString(17, AppConfig.WALKIN_MODULE);       // "RM"
                psFlex.setString(18, "Remittance NID:" + rec.nationalId);
                psFlex.setString(19, batchId);                       // XREF

                psFlex.setDouble(20, 1.0);                           // EXCH_RATE
                psFlex.setDouble(21, rec.amount);                    // LCY_AMOUNT

                psFlex.setInt(22, 0);                                // ESN
                psFlex.setString(23, "INIT");                        // EVENT_CODE
                psFlex.setInt(24, 0);                                // MOD_NO
                psFlex.setString(25, rec.beneficiaryName);           // BENEF_NAME
                psFlex.addBatch();
            }

            psWalk.executeBatch();
            psFlex.executeBatch();
        }
    }

    // ================================================================
    // ================== NEW: SUSPENSE FOR ACH/WALKIN ================
    // ================================================================

    /**
     * Create suspense entry for failed ACH record
     */
    public static void createACHSuspense(Connection conn, String batchId,
                                         ACHRecord rec, String reason) throws SQLException {

        String txnId = "TXN-" + UUID.randomUUID().toString()
                .substring(0, 8).toUpperCase();

        // Log in PAYROLL_TRANSACTIONS
        String txnSql = "INSERT INTO PAYROLL_TRANSACTIONS ("
                + "TRANSACTION_ID, BATCH_ID, EMPLOYEE_ACCOUNT, EMPLOYEE_NAME, "
                + "AMOUNT, CURRENCY, FLEXCUBE_STATUS, ERROR_MESSAGE"
                + ") VALUES (?, ?, ?, ?, ?, ?, 'SUSPENSE', ?)";

        try (PreparedStatement ps = conn.prepareStatement(txnSql)) {
            ps.setString(1, txnId);
            ps.setString(2, batchId);
            ps.setString(3, rec.iban);
            ps.setString(4, rec.employeeName);
            ps.setDouble(5, rec.amount);
            ps.setString(6, rec.currency);
            ps.setString(7, reason);
            ps.executeUpdate();
        }

        // Create suspense entry
        createSuspenseEntry(conn, txnId, batchId, rec.iban, rec.amount, reason);

        // FlexCube suspense GL entry
        insertSuspenseIntoFlexcube(conn, batchId, rec.amount,
                AppConfig.DEFAULT_BRANCH);
    }

    /**
     * Create suspense entry for failed Walk-in record
     */
    public static void createWalkinSuspense(Connection conn, String batchId,
                                            WalkinRecord rec, String reason) throws SQLException {

        String txnId = "TXN-" + UUID.randomUUID().toString()
                .substring(0, 8).toUpperCase();

        // Log in PAYROLL_TRANSACTIONS
        String txnSql = "INSERT INTO PAYROLL_TRANSACTIONS ("
                + "TRANSACTION_ID, BATCH_ID, EMPLOYEE_ACCOUNT, EMPLOYEE_NAME, "
                + "AMOUNT, CURRENCY, FLEXCUBE_STATUS, ERROR_MESSAGE"
                + ") VALUES (?, ?, ?, ?, ?, ?, 'SUSPENSE', ?)";

        try (PreparedStatement ps = conn.prepareStatement(txnSql)) {
            ps.setString(1, txnId);
            ps.setString(2, batchId);
            ps.setString(3, "NID:" + rec.nationalId);
            ps.setString(4, rec.beneficiaryName);
            ps.setDouble(5, rec.amount);
            ps.setString(6, rec.currency);
            ps.setString(7, reason);
            ps.executeUpdate();
        }

        // Create suspense entry
        createSuspenseEntry(conn, txnId, batchId,
                "NID:" + rec.nationalId, rec.amount, reason);

        // FlexCube suspense GL entry
        insertSuspenseIntoFlexcube(conn, batchId, rec.amount,
                AppConfig.DEFAULT_BRANCH);
    }
}