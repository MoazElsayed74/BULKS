package bulktransactionpayment;

public class CsvUtil {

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
     * Takes the full header LINE, returns int[2] = {accountColIndex, amountColIndex}
     * Returns {-1, -1} if not found.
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

        for (String key : accountKeys) {
            for (int i = 0; i < headers.length; i++) {
                if (normHeader(headers[i]).equals(key)) { accIdx = i; break; }
            }
            if (accIdx >= 0) break;
        }

        for (String key : amountKeys) {
            for (int i = 0; i < headers.length; i++) {
                if (normHeader(headers[i]).equals(key)) { amtIdx = i; break; }
            }
            if (amtIdx >= 0) break;
        }

        return new int[]{accIdx, amtIdx};
    }

    /**
     * Takes the full header LINE, returns the name column index.
     * Returns -1 if not found.
     */
    public static int resolveNameColumn(String headerLine) {
        if (headerLine == null) return -1;
        String[] headers = headerLine.split(",");
        String[] nameKeys = {
                "employee_name", "emp_name", "name", "full_name",
                "beneficiary_name", "benef_name"
        };
        for (String key : nameKeys) {
            for (int i = 0; i < headers.length; i++) {
                if (normHeader(headers[i]).equals(key)) return i;
            }
        }
        return -1;
    }
}