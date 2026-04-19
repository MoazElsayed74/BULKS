package bulktransactionpayment;

public class AppConfig {
    public static final int    PORT        = 8082;
    public static final String DB_URL      = "jdbc:oracle:thin:@localhost:1521/orcl";
    public static final String DB_USER     = "FCUB147";
    public static final String DB_PASS     = "FCUB147";
    public static final String SUSPENSE_GL = "SUSP-GL-99001";
    public static final String DEFAULT_BRANCH = "000";
    public static final String DEFAULT_CCY    = "EGP";
    public static final int    CHUNK_SIZE     = 500;
    public static final int    MAX_RETRY      = 3;
    public static final String PASSWORD_HASH_SECRET_TOKEN =
            "BANQUE_MISR_BULK_PAYROLL_V1_7E9F2A4C8B1D0E5F6A3C9D2E8F1B4A7C0D5E9F2A8B3C6D1E4F7A0B2C5D8E1F4";
}