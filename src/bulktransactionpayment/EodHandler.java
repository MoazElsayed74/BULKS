package bulktransactionpayment;

import com.sun.net.httpserver.*;
import java.io.IOException;
import java.sql.*;
import java.util.ArrayList;
import java.util.List;

public class EodHandler implements HttpHandler {
    @Override
    public void handle(HttpExchange t) throws IOException {
        String query = t.getRequestURI().getQuery();
        String action = "";
        if (query != null) {
            for (String param : query.split("&")) {
                if (param.startsWith("action=")) action = param.substring(7);
            }
        }

        try (Connection conn = DBHelper.getConnection()) {
            switch (action) {
                case "STATUS": {
                    String status = "OPEN";
                    try (Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery(
                                 "SELECT EOD_STATUS FROM EOD_CONTROL "
                                         + "ORDER BY CONTROL_ID DESC FETCH FIRST 1 ROW ONLY")) {
                        if (rs.next()) status = rs.getString("EOD_STATUS");
                    }
                    JsonUtil.sendJson(t, "{\"status\":\"" + status + "\"}");
                    break;
                }
                case "START": {
                    if (DBHelper.isEodRunning()) {
                        JsonUtil.sendJson(t, "{\"message\":\"EOD is already running\","
                                + "\"status\":\"EOD_RUNNING\"}");
                        return;
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE EOD_CONTROL SET EOD_STATUS='EOD_RUNNING', "
                                    + "STARTED_AT=CURRENT_TIMESTAMP, UPDATED_BY='OPERATOR' "
                                    + "WHERE CONTROL_ID = (SELECT MAX(CONTROL_ID) FROM EOD_CONTROL)")) {
                        ps.executeUpdate();
                    }
                    DBHelper.audit(conn, "EOD_START", "SYSTEM", "EOD",
                            "End of Day started - all processing blocked", "OPERATOR");
                    JsonUtil.sendJson(t, "{\"message\":\"EOD Started. All uploads will be queued.\","
                            + "\"status\":\"EOD_RUNNING\"}");
                    break;
                }
                case "END": {
                    if (!DBHelper.isEodRunning()) {
                        JsonUtil.sendJson(t, "{\"message\":\"EOD is not running\","
                                + "\"status\":\"OPEN\"}");
                        return;
                    }
                    try (PreparedStatement ps = conn.prepareStatement(
                            "UPDATE EOD_CONTROL SET EOD_STATUS='OPEN', "
                                    + "ENDED_AT=CURRENT_TIMESTAMP, UPDATED_BY='OPERATOR' "
                                    + "WHERE CONTROL_ID = (SELECT MAX(CONTROL_ID) FROM EOD_CONTROL)")) {
                        ps.executeUpdate();
                    }

                    // Count and process queued batches
                    int queuedCount = 0;
                    List<String> queuedIds = new ArrayList<>();
                    try (Statement st = conn.createStatement();
                         ResultSet rs = st.executeQuery(
                                 "SELECT BATCH_ID FROM PAYROLL_BATCHES "
                                         + "WHERE STATUS='EOD_QUEUED' ORDER BY CREATED_AT ASC")) {
                        while (rs.next()) {
                            queuedIds.add(rs.getString("BATCH_ID"));
                            queuedCount++;
                        }
                    }

                    // Move queued batches to PENDING_REPROCESS
                    for (String bid : queuedIds) {
                        try (PreparedStatement psUpd = conn.prepareStatement(
                                "UPDATE PAYROLL_BATCHES SET STATUS='PENDING_REPROCESS' "
                                        + "WHERE BATCH_ID=?")) {
                            psUpd.setString(1, bid);
                            psUpd.executeUpdate();
                        }
                        DBHelper.audit(conn, "BATCH_DEQUEUED", "BATCH", bid,
                                "Batch dequeued after EOD completion", "SYSTEM");
                    }

                    DBHelper.audit(conn, "EOD_END", "SYSTEM", "EOD",
                            "EOD completed. " + queuedCount + " batches dequeued.", "OPERATOR");

                    JsonUtil.sendJson(t, "{\"message\":\"EOD Ended. System OPEN. "
                            + queuedCount + " queued batch(es) marked for reprocessing.\","
                            + "\"status\":\"OPEN\",\"queuedCount\":" + queuedCount + "}");
                    break;
                }
                default:
                    JsonUtil.sendJson(t, "{\"error\":\"Unknown action. Use STATUS, START, or END\"}");
            }
        } catch (Exception e) {
            e.printStackTrace();
            JsonUtil.sendJson(t, "{\"error\":\"EOD control error: "
                    + JsonUtil.escapeJson(e.getMessage()) + "\"}");
        }
    }
}