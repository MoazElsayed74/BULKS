package bulktransactionpayment;

public class GenerateHash {
    public static void main(String[] args) {
        if (args.length < 2) {
            System.out.println("Usage: java GenerateHash <username> <password>");
            System.out.println("Example: java GenerateHash admin bank123");
            return;
        }
        String username = args[0];
        String password = args[1];
        String hash = DBHelper.hashPassword(username, password);
        System.out.println("=========================================");
        System.out.println("Username: " + username);
        System.out.println("Password: " + password);
        System.out.println("Hash:     " + hash);
        System.out.println("=========================================");
        System.out.println("\nSQL to insert:");
        System.out.println("INSERT INTO BANK_USERS (USERNAME, PASSWORD, FULL_NAME, ROLE, IS_ACTIVE)");
        System.out.println("VALUES ('" + username + "', '" + hash + "', 'Admin User', 'ADMIN', 'Y');");
    }
}