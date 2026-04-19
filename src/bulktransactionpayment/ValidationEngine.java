package bulktransactionpayment;

import java.sql.*;
import java.util.*;

public class ValidationEngine {

    // ================================================================
    // ================== EXISTING METHODS (NO CHANGE) ================
    // ================================================================

    // Layer 1: Duplicate Check
    public static ValidationResult checkDuplicate(String account,
                                                  Set<String> paidCache, Set<String> batchAccountSet) {
        if (paidCache.contains(account)) {
            return ValidationResult.fail("DUPLICATE",
                    "Account " + account + " already paid in a previous batch");
        }
        if (batchAccountSet.contains(account)) {
            return ValidationResult.fail("DUPLICATE",
                    "Account " + account + " duplicated within this batch");
        }
        return ValidationResult.success();
    }

    // Layer 2: Amount Validation
    public static ValidationResult validateAmount(double amount) {
        if (amount <= 0) {
            return ValidationResult.fail("INVALID_AMOUNT",
                    "Amount must be greater than 0. Got: " + amount);
        }
        if (amount > 999999999.99) {
            return ValidationResult.fail("AMOUNT_EXCEEDED",
                    "Amount exceeds maximum limit: " + amount);
        }
        return ValidationResult.success();
    }

    // Layer 3: Account Exists
    public static ValidationResult checkAccountExists(Connection conn,
                                                      String account) throws SQLException {
        String sql = "SELECT COUNT(*) FROM FCUB147.STTM_CUST_ACCOUNT WHERE CUST_AC_NO = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, account);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next() && rs.getInt(1) > 0) {
                    return ValidationResult.success();
                }
            }
        }
        return ValidationResult.fail("ACCOUNT_NOT_FOUND",
                "Account " + account + " not found in STTM_CUST_ACCOUNT");
    }

    // Layer 4: Account Active
    public static ValidationResult checkAccountActive(Connection conn,
                                                      String account) throws SQLException {
        String sql = "SELECT RECORD_STAT, AC_STAT_NO_CR FROM FCUB147.STTM_CUST_ACCOUNT "
                + "WHERE CUST_AC_NO = ?";
        try (PreparedStatement ps = conn.prepareStatement(sql)) {
            ps.setString(1, account);
            try (ResultSet rs = ps.executeQuery()) {
                if (rs.next()) {
                    String stat = rs.getString("RECORD_STAT");
                    String noCr = rs.getString("AC_STAT_NO_CR");
                    if (!"O".equals(stat)) {
                        return ValidationResult.fail("ACCOUNT_CLOSED",
                                "Account " + account + " is closed (RECORD_STAT=" + stat + ")");
                    }
                    if ("Y".equals(noCr)) {
                        return ValidationResult.fail("ACCOUNT_BLOCKED",
                                "Account " + account + " is blocked for credits");
                    }
                    return ValidationResult.success();
                }
            }
        }
        return ValidationResult.fail("ACCOUNT_NOT_FOUND",
                "Account " + account + " not found during active check");
    }

    // ================================================================
    // ======= ALIASES (used by RetryHandler with different names) ====
    // ================================================================

    public static ValidationResult validateAccountExists(Connection conn,
                                                         String account) throws SQLException {
        return checkAccountExists(conn, account);
    }

    public static ValidationResult validateAccountActive(Connection conn,
                                                         String account) throws SQLException {
        return checkAccountActive(conn, account);
    }

    // ================================================================
    // ================== FULL INTERNAL VALIDATION ====================
    // ================================================================

    // Full Internal Validation (all 4 layers)
    public static ValidationResult validateInternal(Connection conn,
                                                    PayrollRecord rec, Set<String> paidCache,
                                                    Set<String> batchAccountSet) throws SQLException {

        // Layer 1
        ValidationResult r = checkDuplicate(rec.account, paidCache, batchAccountSet);
        if (!r.valid) return r;

        // Layer 2
        r = validateAmount(rec.amount);
        if (!r.valid) return r;

        // Layer 3
        r = checkAccountExists(conn, rec.account);
        if (!r.valid) return r;

        // Layer 4
        r = checkAccountActive(conn, rec.account);
        if (!r.valid) return r;

        return ValidationResult.success();
    }

    // Load paid cache from DB
    public static Set<String> loadPaidCache(Connection conn) throws SQLException {
        Set<String> cache = new HashSet<>();
        String sql = "SELECT DISTINCT EMPLOYEE_ACCOUNT FROM PAYROLL_TRANSACTIONS "
                + "WHERE FLEXCUBE_STATUS = 'SUCCESS'";
        try (PreparedStatement ps = conn.prepareStatement(sql);
             ResultSet rs = ps.executeQuery()) {
            while (rs.next()) {
                cache.add(rs.getString(1));
            }
        }
        return cache;
    }

    // ================================================================
    // ================== NEW: IBAN VALIDATION ========================
    // ================================================================

    /**
     * Validates Egyptian IBAN format:
     * - Must be exactly 29 characters
     * - Must start with "EG"
     * - Characters 3-4 must be digits (check digits)
     * - Remaining 25 characters must be digits (bank code + account)
     *
     * Format: EG + 2 check digits + 25 digits
     * Example: EG380019000500000000012345678
     *          EG 38 0019 0005 00000000012345678
     *          ^^ ^^ ^^^^ ^^^^ ^^^^^^^^^^^^^^^^^
     *          |  |  |    |    Account Number
     *          |  |  |    Branch Code
     *          |  |  Bank Code (NBE=0019, CIB=0046, etc.)
     *          |  Check Digits
     *          Country Code
     */
    public static ValidationResult validateIBAN(String iban) {
        // Null/empty check
        if (iban == null || iban.trim().isEmpty()) {
            return ValidationResult.fail("IBAN_EMPTY",
                    "IBAN is empty or null");
        }

        // Clean: remove spaces, uppercase
        String cleanIban = iban.replaceAll("\\s+", "").toUpperCase();

        // Length check: Egyptian IBAN = 29 characters
        if (cleanIban.length() != AppConfig.IBAN_LENGTH) {
            return ValidationResult.fail("IBAN_LENGTH",
                    "IBAN must be " + AppConfig.IBAN_LENGTH
                            + " characters. Got: " + cleanIban.length()
                            + " ('" + cleanIban + "')");
        }

        // Country prefix: must start with "EG"
        if (!cleanIban.startsWith(AppConfig.IBAN_COUNTRY_PREFIX)) {
            return ValidationResult.fail("IBAN_COUNTRY",
                    "Egyptian IBAN must start with 'EG'. Got: '"
                            + cleanIban.substring(0, 2) + "'");
        }

        // Check digits (positions 3-4): must be numeric
        String checkDigits = cleanIban.substring(2, 4);
        if (!checkDigits.matches("\\d{2}")) {
            return ValidationResult.fail("IBAN_CHECK_DIGITS",
                    "IBAN check digits must be numeric. Got: '" + checkDigits + "'");
        }

        // Remaining 25 characters: must be digits (bank + branch + account)
        String bban = cleanIban.substring(4);
        if (!bban.matches("\\d{25}")) {
            return ValidationResult.fail("IBAN_BBAN",
                    "IBAN BBAN (positions 5-29) must be all digits. Got invalid characters.");
        }

        // Extract bank code for reference (first 4 digits of BBAN)
        String bankCode = bban.substring(0, 4);
        System.out.println("[IBAN] Valid: " + cleanIban
                + " | Bank: " + bankCode);

        return ValidationResult.success();
    }

    // ================================================================
    // ================== NEW: NATIONAL ID VALIDATION =================
    // ================================================================

    /**
     * Validates Egyptian National ID:
     * - Must be exactly 14 digits
     * - First digit: century (2=1900s, 3=2000s)
     * - Digits 2-7: birth date (YYMMDD)
     * - Digits 8-9: governorate code (01-35)
     * - Digits 10-13: sequential number
     * - Digit 14: check digit
     *
     * Example: 29901011234567
     *          2 990101 12 3456 7
     *          ^ ^^^^^^ ^^ ^^^^ ^
     *          |   |    |   |   Check digit
     *          |   |    |   Sequential
     *          |   |    Governorate (12 = Cairo)
     *          |   Birth date (1999-01-01)
     *          Century (2 = 1900s)
     */
    public static ValidationResult validateNationalID(String nid) {
        // Null/empty check
        if (nid == null || nid.trim().isEmpty()) {
            return ValidationResult.fail("NID_EMPTY",
                    "National ID is empty or null");
        }

        // Clean: remove any non-digit characters
        String cleanNid = nid.replaceAll("[^0-9]", "");

        // Length check: exactly 14 digits
        if (cleanNid.length() != AppConfig.NATIONAL_ID_LENGTH) {
            return ValidationResult.fail("NID_LENGTH",
                    "National ID must be " + AppConfig.NATIONAL_ID_LENGTH
                            + " digits. Got: " + cleanNid.length()
                            + " ('" + cleanNid + "')");
        }

        // Must be all digits
        if (!cleanNid.matches("\\d{14}")) {
            return ValidationResult.fail("NID_FORMAT",
                    "National ID must contain only digits");
        }

        // Century digit: must be 2 or 3
        char century = cleanNid.charAt(0);
        if (century != '2' && century != '3') {
            return ValidationResult.fail("NID_CENTURY",
                    "National ID century digit must be 2 or 3. Got: '" + century + "'");
        }

        // Birth date validation (basic)
        int year  = Integer.parseInt(cleanNid.substring(1, 3));
        int month = Integer.parseInt(cleanNid.substring(3, 5));
        int day   = Integer.parseInt(cleanNid.substring(5, 7));

        if (month < 1 || month > 12) {
            return ValidationResult.fail("NID_MONTH",
                    "National ID birth month invalid: " + month);
        }
        if (day < 1 || day > 31) {
            return ValidationResult.fail("NID_DAY",
                    "National ID birth day invalid: " + day);
        }

        // Governorate code (positions 8-9): 01-35
        int gov = Integer.parseInt(cleanNid.substring(7, 9));
        if (gov < 1 || gov > 35) {
            return ValidationResult.fail("NID_GOVERNORATE",
                    "National ID governorate code invalid: " + gov
                            + " (must be 01-35)");
        }

        System.out.println("[NID] Valid: " + cleanNid
                + " | Born: " + (century == '2' ? "19" : "20")
                + cleanNid.substring(1, 3) + "-"
                + cleanNid.substring(3, 5) + "-"
                + cleanNid.substring(5, 7)
                + " | Gov: " + gov);

        return ValidationResult.success();
    }

    // ================================================================
    // ================== NEW: FULL ACH VALIDATION ====================
    // ================================================================

    /**
     * Full validation for ACH record:
     * 1. Amount validation
     * 2. IBAN validation (29 chars, starts with EG)
     * 3. Employee name not empty
     */
    public static ValidationResult validateACH(ACHRecord rec) {
        // Check amount
        ValidationResult r = validateAmount(rec.amount);
        if (!r.valid) return r;

        // Check IBAN
        r = validateIBAN(rec.iban);
        if (!r.valid) return r;

        // Check name
        if (rec.employeeName == null || rec.employeeName.trim().isEmpty()) {
            return ValidationResult.fail("ACH_NO_NAME",
                    "ACH record must have an employee name");
        }

        return ValidationResult.success();
    }

    // ================================================================
    // ================== NEW: FULL WALKIN VALIDATION ==================
    // ================================================================

    /**
     * Full validation for Walk-in record:
     * 1. Amount validation
     * 2. National ID validation (14 digits)
     * 3. Beneficiary name not empty
     */
    public static ValidationResult validateWalkin(WalkinRecord rec) {
        // Check amount
        ValidationResult r = validateAmount(rec.amount);
        if (!r.valid) return r;

        // Check National ID
        r = validateNationalID(rec.nationalId);
        if (!r.valid) return r;

        // Check name
        if (rec.beneficiaryName == null || rec.beneficiaryName.trim().isEmpty()) {
            return ValidationResult.fail("WALKIN_NO_NAME",
                    "Walk-in record must have a beneficiary name");
        }

        return ValidationResult.success();
    }
}