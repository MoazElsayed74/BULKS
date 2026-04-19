package bulktransactionpayment;

import java.sql.*;
import java.text.SimpleDateFormat;
import java.util.List;
import java.util.UUID;

public class FlexCubeService {

    public static String generateTrnRefNo() {
        String datePart = new SimpleDateFormat("yyMMdd").format(new java.util.Date());
        String randomPart = UUID.randomUUID().toString().replaceAll("-", "")
                .substring(0, 8).toUpperCase();
        return "BP" + datePart + randomPart;
    }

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

    // ======================== SIMULATE BALANCE UPDATE ========================
    public static void simulateBalanceUpdate(Connection conn,
                                             String companyAccount, String employeeAccount,
                                             double amount) throws SQLException {

        try (Statement st = conn.createStatement()) {
            st.execute("ALTER TRIGGER TRG_EXT_COREACCOUNT DISABLE");
        }

        try {
            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE FCUB147.STTM_CUST_ACCOUNT "
                            + "SET ACY_CURR_BALANCE = ACY_CURR_BALANCE - ? "
                            + "WHERE CUST_AC_NO = ?")) {
                ps.setDouble(1, amount);
                ps.setString(2, companyAccount);
                ps.executeUpdate();
            }

            try (PreparedStatement ps = conn.prepareStatement(
                    "UPDATE FCUB147.STTM_CUST_ACCOUNT "
                            + "SET ACY_CURR_BALANCE = ACY_CURR_BALANCE + ? "
                            + "WHERE CUST_AC_NO = ?")) {
                ps.setDouble(1, amount);
                ps.setString(2, employeeAccount);
                ps.executeUpdate();
            }
        } finally {
            try (Statement st = conn.createStatement()) {
                st.execute("ALTER TRIGGER TRG_EXT_COREACCOUNT ENABLE");
            }
        }
    }
}