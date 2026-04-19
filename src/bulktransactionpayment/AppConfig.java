package bulktransactionpayment;

public class AppConfig {
    // === Existing (unchanged) ===
    public static final int PORT = 8082;
    public static final String DB_URL = "jdbc:oracle:thin:@localhost:1521/orcl";
    public static final String DB_USER = "FCUB147";
    public static final String DB_PASS = "FCUB147";
    public static final String SUSPENSE_GL = "SUSP-GL-99001";
    public static final String DEFAULT_BRANCH = "000";
    public static final String DEFAULT_CCY = "EGP";
    public static final int CHUNK_SIZE = 500;
    public static final int MAX_RETRY = 3;
    public static final String PASSWORD_HASH_SECRET_TOKEN =
            "BANQUE_MISR_BULK_PAYROLL_V1_7E9F2A4C8B1D0E5F6A3C9D2E8F1B4A7C0D5E9F2A8B3C6D1E4F7A0B2C5D8E1F4";

    // === NEW: Four-Way Sorting Constants ===
    public static final int IBAN_LENGTH = 29;
    public static final String IBAN_COUNTRY_PREFIX = "EG";
    public static final int NATIONAL_ID_LENGTH = 14;

    // Payment Types
    public static final String PAY_TYPE_INTERNAL = "INTERNAL";
    public static final String PAY_TYPE_ACH = "ACH";
    public static final String PAY_TYPE_WALKIN = "WALKIN";
    public static final String PAY_TYPE_MIXED = "MIXED";

    // ACH Config
    public static final String ACH_PRODUCT_CODE = "ACHP";
    public static final String ACH_MODULE = "AC";

    // Walk-in Config
    public static final String WALKIN_PRODUCT_CODE = "RMTP";
    public static final String WALKIN_MODULE = "RM";

    // Sheet Names
    public static final String SHEET_INTERNAL = "Internal";
    public static final String SHEET_ACH = "ACH";
    public static final String SHEET_WALKIN = "Walkin";
}