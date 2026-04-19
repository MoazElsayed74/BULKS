package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.*;

public class StaticHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        String path = t.getRequestURI().getPath();

        // Map URL to file
        String filePath = "static" + path.replace("/static", "");
        File file = new File(filePath);

        if (!file.exists() || !file.isFile()) {
            String msg = "404 Not Found";
            t.sendResponseHeaders(404, msg.length());
            try (OutputStream os = t.getResponseBody()) {
                os.write(msg.getBytes());
            }
            return;
        }

        // Determine content type
        String contentType = "application/octet-stream";
        if (path.endsWith(".png")) contentType = "image/png";
        else if (path.endsWith(".jpg") || path.endsWith(".jpeg")) contentType = "image/jpeg";
        else if (path.endsWith(".svg")) contentType = "image/svg+xml";
        else if (path.endsWith(".ico")) contentType = "image/x-icon";
        else if (path.endsWith(".css")) contentType = "text/css";
        else if (path.endsWith(".js")) contentType = "application/javascript";

        byte[] bytes = readFile(file);
        t.getResponseHeaders().set("Content-Type", contentType);
        t.getResponseHeaders().set("Cache-Control", "max-age=86400");
        t.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = t.getResponseBody()) {
            os.write(bytes);
        }
    }

    private byte[] readFile(File file) throws IOException {
        try (FileInputStream fis = new FileInputStream(file);
             ByteArrayOutputStream bos = new ByteArrayOutputStream()) {
            byte[] buf = new byte[4096];
            int n;
            while ((n = fis.read(buf)) != -1) {
                bos.write(buf, 0, n);
            }
            return bos.toByteArray();
        }
    }
}