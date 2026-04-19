package bulktransactionpayment;

public class CsvUtil {

    // ================================================================
    // ================== EXISTING (NO CHANGE) ========================
    // ================================================================

    public static String stripQuotes(String s) {
        if (s == null) return "";
        s = s.trim();
        if (s.length() >= 2 && s.startsWith("\"") && s.endsWith("\"")) {
            s = s.substring(1, s.length() - 1);
        }
        return s.trim();
    }

    private static String normHeader(String h) {
        if (h == null) return "";
        return h.trim().toLowerCase()
                .replaceAll("[^a-z0-9]", "_")
                .replaceAll("_+", "_")
                .replaceAll("^_|_$", "");
    }

    /**
     * INTERNAL: returns {accountColIndex, amountColIndex}
     */
    public static int[] resolveCsvColumns(String headerLine) {
        if (headerLine == null) return new int[]{-1, -1};
        String[] headers = headerLine.split(",");
        int accIdx = -1, amtIdx = -1;

        String[] accountKeys = {
                "account_number", "account", "cust_ac_no", "acc_no",
                "account_no", "ac_no", "emp_account", "employee_account"
        };
        String[] amountKeys = {
                "amount", "salary", "net_salary", "net_amount",
                "payment_amount", "pay_amount"
        };

        accIdx = findColumn(headers, accountKeys);
        amtIdx = findColumn(headers, amountKeys);

        return new int[]{accIdx, amtIdx};
    }

    /**
     * NAME column: returns index or -1
     */
    public static int resolveNameColumn(String headerLine) {
        if (headerLine == null) return -1;
        String[] headers = headerLine.split(",");
        String[] nameKeys = {
                "employee_name", "emp_name", "name", "full_name",
                "beneficiary_name", "benef_name", "recipient_name"
        };
        return findColumn(headers, nameKeys);
    }

    // ================================================================
    // ================== NEW: ACH COLUMN RESOLVER ====================
    // ================================================================

    /**
     * ACH: returns {ibanColIndex, bankCodeColIndex, amountColIndex}
     * Returns {-1, -1, -1} if not found
     */
    public static int[] resolveACHColumns(String headerLine) {
        if (headerLine == null) return new int[]{-1, -1, -1};
        String[] headers = headerLine.split(",");

        String[] ibanKeys = {
                "iban", "iban_number", "account_iban", "iban_no"
        };
        String[] bankKeys = {
                "bank_code", "swift", "swift_code", "bic",
                "bank_swift", "receiving_bank"
        };
        String[] amountKeys = {
                "amount", "salary", "net_salary", "net_amount",
                "payment_amount", "pay_amount"
        };

        int ibanIdx = findColumn(headers, ibanKeys);
        int bankIdx = findColumn(headers, bankKeys);
        int amtIdx  = findColumn(headers, amountKeys);

        return new int[]{ibanIdx, bankIdx, amtIdx};
    }

    // ================================================================
    // ================== NEW: WALKIN COLUMN RESOLVER ==================
    // ================================================================

    /**
     * WALKIN: returns {nationalIdColIndex, branchColIndex, amountColIndex}
     * Returns {-1, -1, -1} if not found
     */
    public static int[] resolveWalkinColumns(String headerLine) {
        if (headerLine == null) return new int[]{-1, -1, -1};
        String[] headers = headerLine.split(",");

        String[] nidKeys = {
                "national_id", "nid", "id_number", "national_number",
                "national_no", "id_no", "citizen_id"
        };
        String[] branchKeys = {
                "pickup_branch", "branch", "branch_code",
                "collection_branch", "payout_branch"
        };
        String[] amountKeys = {
                "amount", "salary", "net_salary", "net_amount",
                "payment_amount", "pay_amount"
        };

        int nidIdx    = findColumn(headers, nidKeys);
        int branchIdx = findColumn(headers, branchKeys);
        int amtIdx    = findColumn(headers, amountKeys);

        return new int[]{nidIdx, branchIdx, amtIdx};
    }

    // ================================================================
    // ================== NEW: AUTO-DETECT PAYMENT TYPE ================
    // ================================================================

    /**
     * Reads the header line and guesses the file type:
     *   - Has "iban"         → "ACH"
     *   - Has "national_id"  → "WALKIN"
     *   - Has "account_number" → "INTERNAL"
     *   - Otherwise          → "UNKNOWN"
     */
    public static String detectPaymentType(String headerLine) {
        if (headerLine == null) return "UNKNOWN";
        String normalized = normHeader(headerLine);

        // Check ACH first (IBAN is unique to ACH)
        if (normalized.contains("iban")) {
            return "ACH";
        }

        // Check Walk-in (national_id is unique to Walk-in)
        if (normalized.contains("national_id")
                || normalized.contains("nid")
                || normalized.contains("id_number")) {
            return "WALKIN";
        }

        // Check Internal (account_number)
        if (normalized.contains("account_number")
                || normalized.contains("account_no")
                || normalized.contains("cust_ac_no")
                || normalized.contains("account")) {
            return "INTERNAL";
        }

        return "UNKNOWN";
    }

    // ================================================================
    // ================== SHARED HELPER ===============================
    // ================================================================

    /**
     * Find column index by trying multiple key names
     */
    private static int findColumn(String[] headers, String[] keys) {
        for (String key : keys) {
            for (int i = 0; i < headers.length; i++) {
                if (normHeader(headers[i]).equals(key)) {
                    return i;
                }
            }
        }
        return -1;
    }
}