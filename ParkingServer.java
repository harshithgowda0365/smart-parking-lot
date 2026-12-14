import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.format.DateTimeFormatter;
import java.util.HashMap;
import java.util.Map;

// Java web server (built-in HttpServer, no library / no database needed).
// Serves web/index.html etc. and provides JSON APIs used by script.js:
//   GET  /api/state   -> slots + logs
//   POST /api/park    -> form params: type, number [, slotId for an exact slot]
//   POST /api/exit    -> form param: number
// Run: javac SmartParkingLot.java ParkingServer.java && java ParkingServer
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
        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.createContext("/", new Handler());
        server.start();
        System.out.println("Smart Parking Lot website started at http://localhost:" + PORT + "/");
        System.out.println("Press Ctrl+C to stop.");
    }

    static class Handler implements HttpHandler {
        @Override
        public void handle(HttpExchange ex) throws IOException {
            try {
                String path = ex.getRequestURI().getPath();
                String method = ex.getRequestMethod();

                if ("/api/state".equals(path) && "GET".equals(method)) {
                    send(ex, 200, "application/json; charset=utf-8", stateJson());
                } else if ("/api/park".equals(path) && "POST".equals(method)) {
                    handlePark(ex);
                } else if ("/api/exit".equals(path) && "POST".equals(method)) {
                    handleExit(ex);
                } else if ("/".equals(path) || "/index.html".equals(path)) {
                    serveFile(ex, "index.html", "text/html; charset=utf-8");
                } else if ("/availability.html".equals(path)) {
                    serveFile(ex, "availability.html", "text/html; charset=utf-8");
                } else if ("/bookings.html".equals(path)) {
                    serveFile(ex, "bookings.html", "text/html; charset=utf-8");
                } else if ("/vehicles/bike.png".equals(path) || "/vehicles/car.png".equals(path) || "/vehicles/truck.png".equals(path)) {
                    serveFile(ex, path.substring(1), "image/png");
                } else if ("/home-vehicles.png".equals(path)) {
                    serveFile(ex, "home-vehicles.png", "image/png");
                } else if ("/style.css".equals(path)) {
                    serveFile(ex, "style.css", "text/css; charset=utf-8");
                } else if ("/script.js".equals(path)) {
                    serveFile(ex, "script.js", "application/javascript; charset=utf-8");
                } else {
                    send(ex, 404, "text/plain; charset=utf-8", "Not found: " + path);
                }
            } catch (Exception e) {
                e.printStackTrace();
                try { send(ex, 500, "application/json; charset=utf-8", errorJson("Server error: " + e.getMessage())); }
                catch (Exception ignored) { }
            }
        }
    }

    private static void handlePark(HttpExchange ex) throws IOException {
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
            if (bookedHours <= 0) {
                send(ex, 400, "application/json; charset=utf-8",
                        errorJson("Duration must be a positive whole number of hours."));
                return;
            }

            // Website bookings choose an exact slot; without slotId the first available slot is used.
            // The estimated total is calculated again on the server from the vehicle type's rate.
            Vehicle v = slotId.isEmpty()
                    ? SmartParkingLot.parkVehicle(type, number)
                    : SmartParkingLot.parkVehicle(type, number, slotId, bookedHours);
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

    private static void handleExit(HttpExchange ex) throws IOException {
        Map<String, String> p = parseForm(new String(ex.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
        String number = p.getOrDefault("number", p.getOrDefault("vehicleNumber", ""));
        Vehicle v = SmartParkingLot.exitVehicleByNumber(number);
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

    private static String stateJson() {
        Map<String, Vehicle> occupied = SmartParkingLot.getOccupiedSlots();
        StringBuilder sb = new StringBuilder();
        sb.append("{\"slots\":[");
        boolean firstSlot = true;
        for (String[] group : SLOT_GROUPS) {
            String prefix = group[0], type = group[1], rate = group[2];
            for (int i = 1; i <= 5; i++) {
                String slotId = prefix + i;
                Vehicle v = occupied.get(slotId);
                if (!firstSlot) sb.append(",");
                firstSlot = false;
                sb.append("{\"slotId\":").append(jsonStr(slotId))
                  .append(",\"vehicleType\":").append(jsonStr(type))
                  .append(",\"hourlyRate\":").append(rate)
                  .append(",\"occupied\":").append(v != null)
                  .append(",\"vehicleNumber\":").append(v == null ? "null" : jsonStr(v.getVehicleNumber()))
                  .append(",\"entryTime\":").append(v == null ? "null" : jsonStr(v.getEntryTime().format(fmt)))
                  .append("}");
            }
        }
        sb.append("],\"logs\":[");
        boolean first = true;
        for (LogEntry log : SmartParkingLot.getLogs()) {
            Vehicle v = log.vehicle;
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

    private static void serveFile(HttpExchange ex, String fileName, String contentType) throws IOException {
        Path path = Path.of("web", fileName);
        if (!Files.exists(path)) {
            send(ex, 404, "text/plain; charset=utf-8", "File not found: web/" + fileName);
            return;
        }
        byte[] bytes = Files.readAllBytes(path);
        ex.getResponseHeaders().set("Content-Type", contentType);
        ex.sendResponseHeaders(200, bytes.length);
        try (OutputStream os = ex.getResponseBody()) { os.write(bytes); }
    }

    private static void send(HttpExchange ex, int status, String contentType, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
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
