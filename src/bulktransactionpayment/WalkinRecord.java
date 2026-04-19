package bulktransactionpayment;

public class WalkinRecord {
    public String beneficiaryName;
    public String nationalId;
    public double amount;
    public String currency;
    public String pickupBranch;
    public int lineNumber;

    public WalkinRecord(String beneficiaryName, String nationalId,
                        double amount, String currency,
                        String pickupBranch, int lineNumber) {
        this.beneficiaryName = beneficiaryName;
        this.nationalId = nationalId;
        this.amount = amount;
        this.currency = (currency != null && !currency.trim().isEmpty()) ? currency : "EGP";
        this.pickupBranch = (pickupBranch != null && !pickupBranch.trim().isEmpty()) ? pickupBranch : "000";
        this.lineNumber = lineNumber;
    }

    @Override
    public String toString() {
        return "Walkin[" + beneficiaryName + " | " + nationalId + " | " + amount + "]";
    }
}