package bulktransactionpayment;

public class PayrollRecord {
    public String account;
    public String employeeName;
    public double amount;
    public String currency;
    public int    lineNumber;

    public PayrollRecord(String account, String employeeName,
                         double amount, String currency, int lineNumber) {
        this.account      = account;
        this.employeeName = employeeName;
        this.amount       = amount;
        this.currency     = currency;
        this.lineNumber   = lineNumber;
    }
}