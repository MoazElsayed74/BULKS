package bulktransactionpayment;

import java.sql.*;

public class ValidationEngine {

    // ======================== COMPANY VALIDATION ========================
    public static ValidationResult validateCompanyAccount(Connection conn,
                                                          String companyAccount, double totalAmount) throws SQLException {

        String sql = "SELECT RECORD_STAT, AC_STAT_NO_DR, ACY_CURR_BALANCE "
                + "FROM FCUB147.STTM_CUST_ACCOUNT WHERE CUST_AC_NO = ?";

        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, companyAccount);
            try (ResultSet rs = ps.executeQuery()) {
                if (!rs.next()) {
                    return ValidationResult.fail("COMPANY_NOT_FOUND",
                            "Company account " + companyAccount + " not found");
                }

                String recordStat = rs.getString("RECORD_STAT");
                String noDr = rs.getString("AC_STAT_NO_DR");
                double balance = rs.getDouble("ACY_CURR_BALANCE");

                if (!"O".equals(recordStat)) {
                    return ValidationResult.fail("COMPANY_CLOSED",
                            "Company account is not open (status: " + recordStat + ")");
                }
                if ("Y".equals(noDr)) {
                    return ValidationResult.fail("COMPANY_NO_DEBIT",
                            "Company account is blocked for debits");
                }
                if (balance < totalAmount) {
                    return ValidationResult.fail("INSUFFICIENT_BALANCE",
                            String.format("Company balance %.2f < required %.2f",
                                    balance, totalAmount));
                }
                return ValidationResult.ok();
            }
        }
    }

    // ======================== AMOUNT VALIDATION ========================
    public static ValidationResult validateAmount(double amount) {
        if (amount <= 0) {
            return ValidationResult.fail("INVALID_AMOUNT",
                    "Amount must be positive. Got: " + amount);
        }
        if (amount > 999999999.99) {
            return ValidationResult.fail("AMOUNT_TOO_LARGE",
                    "Amount exceeds maximum: " + amount);
        }
        return ValidationResult.ok();
    }

    // ======================== ACCOUNT EXISTS ========================
    public static ValidationResult validateAccountExists(Connection conn,
                                                         String account) throws SQLException {
        String sql = "SELECT COUNT(*) AS CNT FROM FCUB147.STTM_CUST_ACCOUNT "
                + "WHERE CUST_AC_NO = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, account);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getInt("CNT") > 0) {
                    return ValidationResult.ok();
                }
            }
        }
        return ValidationResult.fail("ACCOUNT_NOT_FOUND",
                "Account " + account + " not found in core banking system");
    }

    // ======================== ACCOUNT ACTIVE ========================
    public static ValidationResult validateAccountActive(Connection conn,
                                                         String account) throws SQLException {
        String sql = "SELECT RECORD_STAT, AC_STAT_NO_CR FROM FCUB147.STTM_CUST_ACCOUNT "
                + "WHERE CUST_AC_NO = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, account);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String recordStat = rs.getString("RECORD_STAT");
                    String noCr = rs.getString("AC_STAT_NO_CR");

                    if (!"O".equals(recordStat)) {
                        return ValidationResult.fail("ACCOUNT_CLOSED",
                                "Account " + account + " is not open (status: " + recordStat + ")");
                    }
                    if ("Y".equals(noCr)) {
                        return ValidationResult.fail("ACCOUNT_NO_CREDIT",
                                "Account " + account + " is blocked for credits");
                    }
                    return ValidationResult.ok();
                }
            }
        }
        return ValidationResult.fail("ACCOUNT_NOT_FOUND",
                "Account " + account + " not found during active check");
    }
}