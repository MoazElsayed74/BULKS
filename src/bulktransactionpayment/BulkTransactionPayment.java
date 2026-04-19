package bulktransactionpayment;

import com.sun.net.httpserver.HttpServer;
import java.net.InetSocketAddress;

public class BulkTransactionPayment {
    public static void main(String[] args) throws Exception {
        HttpServer server = HttpServer.create(new InetSocketAddress(AppConfig.PORT), 0);

        server.createContext("/",          new UIHandler());
        server.createContext("/login",     new LoginHandler());
        server.createContext("/process",   new ProcessHandler());
        server.createContext("/suspense",  new SuspenseHandler());
        server.createContext("/stats",     new StatsHandler());
        server.createContext("/static",    new StaticHandler());  // ← NEW

        server.setExecutor(null);
        server.start();
        System.out.println("========================================");
        System.out.println(" BANQUE MISR - Bulk Payment System");
        System.out.println(" URL: http://localhost:" + AppConfig.PORT);
        System.out.println("========================================");
    }
}