package bulktransactionpayment;

public class ACHRecord {
    public String employeeName;
    public String iban;
    public String bankCode;
    public double amount;
    public String currency;
    public int lineNumber;

    public ACHRecord(String employeeName, String iban, String bankCode,
                     double amount, String currency, int lineNumber) {
        this.employeeName = employeeName;
        this.iban = iban;
        this.bankCode = bankCode;
        this.amount = amount;
        this.currency = (currency != null && !currency.trim().isEmpty()) ? currency : "EGP";
        this.lineNumber = lineNumber;
    }

    @Override
    public String toString() {
        return "ACH[" + employeeName + " | " + iban + " | " + amount + "]";
    }
}