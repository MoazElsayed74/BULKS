package bulktransactionpayment;

public class ValidationResult {
    public boolean valid;
    public String  errorCode;
    public String  errorMessage;

    public ValidationResult(boolean valid, String errorCode, String errorMessage) {
        this.valid        = valid;
        this.errorCode    = errorCode;
        this.errorMessage = errorMessage;
    }

    // Factory method - used by ValidationEngine
    public static ValidationResult success() {
        return new ValidationResult(true, null, null);
    }

    // Alias for success - backward compatibility
    public static ValidationResult ok() {
        return new ValidationResult(true, null, null);
    }

    public static ValidationResult fail(String code, String message) {
        return new ValidationResult(false, code, message);
    }
}