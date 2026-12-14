import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.sql.SQLException;
import java.util.UUID;
import java.util.StringJoiner;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

// Java API using the built-in HttpServer and PostgreSQL via JDBC.
// JSON endpoints used by the separately deployed frontend.
//   GET  /api/state   -> slots + logs
//   POST /api/park    -> form params: type, number [, slotId for an exact slot]
//   POST /api/exit    -> form param: number
// Run the backend with Docker and Supabase database settings.
public class ParkingServer {
    private static final int PORT = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
    private static final DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    // 15 slots in 3 groups: {prefix, vehicleType, hourlyRate}; slots are prefix+1 .. prefix+5
    private static final String[][] SLOT_GROUPS = {
            {"B", "Bike", "10"},
            {"C", "Car", "20"},
            {"T", "Truck", "40"}
    };

    public static void main(String[] args) throws IOException {
        for (String setting : new String[]{"JDBC_DATABASE_URL", "DATABASE_USER", "DATABASE_PASSWORD"}) {
            if (System.getenv(setting) == null || System.getenv(setting).isBlank()) {
                throw new IllegalStateException("Missing environment variable: " + setting);
            }
        }
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.createContext("/", new Handler());
        server.start();
        System.out.println("Smart Parking Lot API started on port " + PORT);
        System.out.println("Press Ctrl+C to stop.");
    }

    static class Handler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            try {
                String path = ex.getRequestURI().getPath();
                String method = ex.getRequestMethod();

                if ("/health".equals(path) && "GET".equals(method)) {
                    send(ex, 200, "text/plain; charset=utf-8", "OK");
                } else if ("/api/state".equals(path) && "GET".equals(method)) {
                    send(ex, 200, "application/json; charset=utf-8", stateJson(owner(ex)));
                } else if ("/api/park".equals(path) && "POST".equals(method)) {
                    handlePark(ex, owner(ex));
                } else if ("/api/exit".equals(path) && "POST".equals(method)) {
                    handleExit(ex, owner(ex));
                } else if ("/api/dashboard".equals(path) && "GET".equals(method)) {
                    send(ex, 200, "application/json; charset=utf-8", dashboardJson());
                } else if ("/api/forecast".equals(path) && "GET".equals(method)) {
                    send(ex, 200, "application/json; charset=utf-8", RevenueForecast.forecast());
                } else {
                    send(ex, 404, "text/plain; charset=utf-8", "Not found: " + path);
                }
            } catch (IllegalArgumentException e) {
                send(ex, 400, "application/json; charset=utf-8", errorJson(e.getMessage()));
            } catch (Exception e) {
                System.err.println(e.getClass().getSimpleName() + ": " + e.getMessage());
                try { send(ex, 500, "application/json; charset=utf-8", errorJson("The server could not complete your request.")); }
                catch (Exception ignored) { }
            }
        }
    }

    private static UUID owner(HttpExchange exchange) {
        String token = exchange.getRequestHeaders().getFirst("X-Booking-Token");
        if (token == null || token.length() != 36) {
            throw new IllegalArgumentException("A valid booking token is required.");
        }
        return UUID.fromString(token);
    }

    private static void handlePark(HttpExchange ex, UUID owner) throws IOException, SQLException {
        Map<String, String> p = parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        try {
            String type = p.getOrDefault("type", "");
            String number = p.getOrDefault("number", "");
            String slotId = p.getOrDefault("slotId", "").trim();

            // Duration chosen on the website; must be a positive whole number of hours (default 1)
            String durationRaw = p.getOrDefault("durationHours", p.getOrDefault("bookedHours", "1")).trim();
            int bookedHours;
            try {
                bookedHours = Integer.parseInt(durationRaw);
            } catch (NumberFormatException e) {
                send(ex, 400, "application/json; charset=utf-8",
                        errorJson("Duration must be a positive whole number of hours."));
                return;
            }
            if (bookedHours <= 0 || bookedHours > Integer.MAX_VALUE / 40) {
                send(ex, 400, "application/json; charset=utf-8",
                        errorJson("Duration must be a positive whole number of hours."));
                return;
            }

            // Website bookings choose an exact slot; without slotId the first available slot is used.
            // The estimated total is calculated again on the server from the vehicle type's rate.
            Vehicle v = ParkingDatabase.park(owner, type, number, slotId, bookedHours);
            String json = "{\"success\":true,\"message\":\"Vehicle parked successfully!\""
                    + ",\"vehicleNumber\":" + jsonStr(v.getVehicleNumber())
                    + ",\"vehicleType\":" + jsonStr(v.getVehicleType())
                    + ",\"slotId\":" + jsonStr(v.getSlotId())
                    + ",\"entryTime\":" + jsonStr(v.getEntryTime().format(fmt))
                    + ",\"bookedHours\":" + v.getBookedHours()
                    + ",\"hourlyRate\":" + v.getHourlyRate()
                    + ",\"estimatedTotal\":" + v.getEstimatedTotal() + "}";
            send(ex, 200, "application/json; charset=utf-8", json);
        } catch (ParkingFullException e) {
            // Shown on the webpage by script.js, e.g. "Truck parking is full."
            send(ex, 400, "application/json; charset=utf-8", errorJson(e.getMessage()));
        } catch (IllegalArgumentException e) {
            send(ex, 400, "application/json; charset=utf-8", errorJson(e.getMessage()));
        }
    }

    private static void handleExit(HttpExchange ex, UUID owner) throws IOException, SQLException {
        Map<String, String> p = parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String number = p.getOrDefault("number", p.getOrDefault("vehicleNumber", ""));
        Vehicle v = ParkingDatabase.exit(owner, number);
        if (v == null) {
            send(ex, 404, "application/json; charset=utf-8", errorJson("Vehicle not found! It is not parked here."));
            return;
        }
        long seconds = Duration.between(v.getEntryTime(), v.getExitTime()).getSeconds();
        String json = "{\"success\":true,\"message\":\"Checked out successfully!\""
                + ",\"vehicleNumber\":" + jsonStr(v.getVehicleNumber())
                + ",\"vehicleType\":" + jsonStr(v.getVehicleType())
                + ",\"slotId\":" + jsonStr(v.getSlotId())
                + ",\"entryTime\":" + jsonStr(v.getEntryTime().format(fmt))
                + ",\"exitTime\":" + jsonStr(v.getExitTime().format(fmt))
                + ",\"durationSeconds\":" + seconds
                + ",\"durationText\":" + jsonStr(durationText(seconds))
                + ",\"parkedHours\":" + v.getParkedHours()
                + ",\"bookedHours\":" + v.getBookedHours()
                + ",\"estimatedTotal\":" + v.getEstimatedTotal()
                + ",\"hourlyRate\":" + v.getHourlyRate()
                + ",\"fee\":" + v.calculateFee() + "}";
        send(ex, 200, "application/json; charset=utf-8", json);
    }

    private static String durationText(long seconds) {
        if (seconds < 60) return seconds + " second(s)";
        long minutes = seconds / 60;
        if (minutes < 60) return minutes + " minute(s)";
        return (minutes / 60) + " hour(s) " + (minutes % 60) + " minute(s)";
    }

    private static String dashboardJson() throws SQLException {
        ParkingDatabase.Dashboard dashboard = ParkingDatabase.dashboard();
        StringJoiner categories = new StringJoiner(",", "[", "]");
        Map<String, String> types = new HashMap<>();
        for (String[] group : SLOT_GROUPS) {
            String type = group[1];
            types.put(group[0], type);
            categories.add("{\"type\":" + jsonStr(type)
                    + ",\"occupied\":" + dashboard.occupied().get(type) + ",\"total\":5}");
        }
        StringJoiner activity = new StringJoiner(",", "[", "]");
        for (ParkingDatabase.Activity event : dashboard.activity()) {
            activity.add("{\"type\":" + jsonStr(types.get(event.slot().substring(0, 1)))
                    + ",\"slot\":" + jsonStr(event.slot()) + ",\"event\":" + jsonStr(event.event())
                    + ",\"time\":" + jsonStr(event.time().format(fmt)) + ",\"fee\":" + event.fee() + "}");
        }
        return "{\"categories\":" + categories + ",\"revenue\":" + dashboard.revenue()
                + ",\"activity\":" + activity + "}";
    }

    private static String stateJson(UUID owner) throws SQLException {
        ParkingDatabase.State state = ParkingDatabase.state(owner);
        StringBuilder sb = new StringBuilder();
        sb.append("{\"slots\":[");
        boolean firstSlot = true;
        for (String[] group : SLOT_GROUPS) {
            String prefix = group[0], type = group[1], rate = group[2];
            for (int i = 1; i <= 5; i++) {
                String slotId = prefix + i;
                boolean occupied = state.occupied().contains(slotId);
                if (!firstSlot) sb.append(",");
                firstSlot = false;
                sb.append("{\"slotId\":").append(jsonStr(slotId))
                  .append(",\"vehicleType\":").append(jsonStr(type))
                  .append(",\"hourlyRate\":").append(rate)
                  .append(",\"occupied\":").append(occupied)
                  .append("}");
            }
        }
        sb.append("],\"logs\":[");
        boolean first = true;
        for (Vehicle v : state.bookings()) {
            if (!first) sb.append(",");
            first = false;
            sb.append("{\"vehicleNumber\":").append(jsonStr(v.getVehicleNumber()))
              .append(",\"vehicleType\":").append(jsonStr(v.getVehicleType()))
              .append(",\"slotId\":").append(jsonStr(v.getSlotId()))
              .append(",\"entryTime\":").append(jsonStr(v.getEntryTime().format(fmt)))
              .append(",\"exitTime\":").append(v.getExitTime() == null ? "null" : jsonStr(v.getExitTime().format(fmt)))
              .append(",\"fee\":").append(v.getExitTime() == null ? "null" : String.valueOf(v.calculateFee()))
              .append(",\"durationSeconds\":").append(v.getExitTime() == null ? "null" : String.valueOf(Duration.between(v.getEntryTime(), v.getExitTime()).getSeconds()))
              .append(",\"durationText\":").append(v.getExitTime() == null ? "null" : jsonStr(durationText(Duration.between(v.getEntryTime(), v.getExitTime()).getSeconds())))
              .append(",\"parkedHours\":").append(v.getExitTime() == null ? "null" : String.valueOf(v.getParkedHours()))
              .append(",\"bookedHours\":").append(v.getBookedHours())
              .append(",\"estimatedTotal\":").append(v.getEstimatedTotal())
              .append(",\"hourlyRate\":").append(v.getHourlyRate())
              .append("}");
        }
        sb.append("]}");
        return sb.toString();
    }

    private static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Cache-Control", "no-store");
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static Map<String, String> parseForm(String body) {
        Map<String, String> map = new HashMap<>();
        if (body == null || body.isEmpty()) return map;
        for (String pair : body.split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0) {
                String k = URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8);
                String v = URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8);
                map.put(k, v);
            }
        }
        return map;
    }

    private static String errorJson(String message) {
        return "{\"success\":false,\"error\":" + jsonStr(message) + "}";
    }

    private static String jsonStr(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder("\"");
        for (char c : s.toCharArray()) {
            if (c == '"') sb.append("\\\"");
            else if (c == '\\') sb.append("\\\\");
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else sb.append(c);
        }
        return sb.append("\"").toString();
    }
}
