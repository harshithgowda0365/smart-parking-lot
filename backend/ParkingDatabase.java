import java.sql.*;
import java.time.*;
import java.util.*;

final class ParkingDatabase {
    static final ZoneId PARKING_ZONE = ZoneId.of("Asia/Kolkata");

    private static Connection connect() throws SQLException {
        return DriverManager.getConnection(
                System.getenv("JDBC_DATABASE_URL"),
                System.getenv("DATABASE_USER"), System.getenv("DATABASE_PASSWORD"));
    }

    private static Vehicle vehicle(String registration, String slot, int hours,
                                   LocalDateTime entry, LocalDateTime exit) {
        Vehicle vehicle = switch (slot.charAt(0)) {
            case 'B' -> new Bike(registration, slot);
            case 'C' -> new Car(registration, slot);
            case 'T' -> new Truck(registration, slot);
            default -> throw new IllegalArgumentException("Invalid slot.");
        };
        vehicle.restoreTimes(entry, exit);
        vehicle.setBookedHours(hours);
        return vehicle;
    }

    private static Vehicle readVehicle(ResultSet row) throws SQLException {
        return vehicle(row.getString("registration"), row.getString("slot_id"),
                row.getInt("booked_hours"), row.getObject("entered_at", LocalDateTime.class),
                row.getObject("exited_at", LocalDateTime.class));
    }

    private static Connection lockLot() throws SQLException {
        Connection connection = connect();
        try {
            connection.setAutoCommit(false);
            try (Statement statement = connection.createStatement()) {
                statement.execute("select pg_advisory_xact_lock(91760432)");
            }
            return connection;
        } catch (SQLException error) {
            connection.close();
            throw error;
        }
    }

    static Vehicle park(UUID owner, String type, String number, String requested, int hours)
            throws SQLException, ParkingFullException {
        String registration = number.trim().toUpperCase(Locale.ROOT);
        if (!registration.matches("[A-Z0-9 -]{1,24}")) {
            throw new IllegalArgumentException("Enter a valid registration number.");
        }
        String prefix = switch (type.toLowerCase(Locale.ROOT)) {
            case "bike" -> "B";
            case "car" -> "C";
            case "truck" -> "T";
            default -> throw new IllegalArgumentException("Invalid vehicle type.");
        };
        String slot = requested.toUpperCase(Locale.ROOT);
        if (!slot.isEmpty() && !slot.matches(prefix + "[1-5]")) {
            throw new IllegalArgumentException("Choose a slot for this vehicle type.");
        }
        try (Connection connection = lockLot()) {
            Set<String> occupied = new HashSet<>();
            try (Statement query = connection.createStatement();
                 ResultSet rows = query.executeQuery(
                         "select slot_id, registration from public.parking_bookings where exited_at is null")) {
                while (rows.next()) {
                    if (registration.equals(rows.getString("registration"))) {
                        throw new IllegalArgumentException("This vehicle is already parked.");
                    }
                    occupied.add(rows.getString("slot_id"));
                }
            }
            if (slot.isEmpty()) {
                for (int i = 1; i <= 5; i++) {
                    String candidate = prefix + i;
                    if (!occupied.contains(candidate)) {
                        slot = candidate;
                        break;
                    }
                }
            }
            if (slot.isEmpty() || occupied.contains(slot)) {
                throw new ParkingFullException(slot.isEmpty()
                        ? "Parking is full for this vehicle type."
                        : "Slot " + slot + " is no longer available.");
            }
            LocalDateTime now = LocalDateTime.now(PARKING_ZONE);
            try (PreparedStatement insert = connection.prepareStatement(
                    "insert into public.parking_bookings(owner, registration, slot_id, booked_hours, entered_at) values (?, ?, ?, ?, ?)")) {
                insert.setObject(1, owner);
                insert.setString(2, registration);
                insert.setString(3, slot);
                insert.setInt(4, hours);
                insert.setObject(5, now);
                insert.executeUpdate();
            }
            connection.commit();
            return vehicle(registration, slot, hours, now, null);
        }
    }

    static Vehicle exit(UUID owner, String number) throws SQLException {
        try (Connection connection = lockLot();
             PreparedStatement query = connection.prepareStatement(
                     "select * from public.parking_bookings where owner = ? and registration = ? and exited_at is null")) {
            query.setObject(1, owner);
            query.setString(2, number.trim().toUpperCase(Locale.ROOT));
            try (ResultSet rows = query.executeQuery()) {
                if (!rows.next()) {
                    connection.commit();
                    return null;
                }
                Vehicle vehicle = readVehicle(rows);
                LocalDateTime now = LocalDateTime.now(PARKING_ZONE);
                if (now.isBefore(vehicle.getEntryTime())) now = vehicle.getEntryTime();
                vehicle.setExitTime(now);
                try (PreparedStatement update = connection.prepareStatement(
                        "update public.parking_bookings set exited_at = ?, fee = ? where id = ?")) {
                    update.setObject(1, now);
                    update.setInt(2, vehicle.calculateFee());
                    update.setLong(3, rows.getLong("id"));
                    update.executeUpdate();
                }
                connection.commit();
                return vehicle;
            }
        }
    }

    record State(Set<String> occupied, List<Vehicle> bookings) {}

    static State state(UUID owner) throws SQLException {
        Set<String> occupied = new HashSet<>();
        List<Vehicle> bookings = new ArrayList<>();
        try (Connection connection = connect();
             PreparedStatement query = connection.prepareStatement(
                     "select * from public.parking_bookings where exited_at is null or owner = ? order by id")) {
            query.setObject(1, owner);
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) {
                    if (rows.getObject("exited_at") == null) occupied.add(rows.getString("slot_id"));
                    if (owner.equals(rows.getObject("owner"))) bookings.add(readVehicle(rows));
                }
            }
        }
        return new State(occupied, bookings);
    }

    record Activity(String slot, String event, LocalDateTime time, Long fee) {}
    record Dashboard(Map<String, Integer> occupied, long revenue, List<Activity> activity) {}

    static Dashboard dashboard() throws SQLException {
        Map<String, Integer> occupied = new HashMap<>();
        List<Activity> activity = new ArrayList<>();
        try (Connection connection = connect(); Statement query = connection.createStatement()) {
            connection.setTransactionIsolation(Connection.TRANSACTION_REPEATABLE_READ);
            connection.setAutoCommit(false);
            long revenue;
            try (ResultSet rows = query.executeQuery("""
                    select count(*) filter (where exited_at is null and slot_id like 'B%') as bikes,
                           count(*) filter (where exited_at is null and slot_id like 'C%') as cars,
                           count(*) filter (where exited_at is null and slot_id like 'T%') as trucks,
                           coalesce(sum(fee), 0) as revenue
                    from public.parking_bookings
                    """)) {
                rows.next();
                occupied.put("Bike", rows.getInt("bikes"));
                occupied.put("Car", rows.getInt("cars"));
                occupied.put("Truck", rows.getInt("trucks"));
                revenue = rows.getLong("revenue");
            }
            try (ResultSet rows = query.executeQuery("""
                    select slot_id, event, event_time, fee from (
                        (select id, slot_id, 'Entry' as event, entered_at as event_time, null::integer as fee
                         from public.parking_bookings order by entered_at desc, id desc limit 8)
                        union all
                        (select id, slot_id, 'Exit' as event, exited_at as event_time, fee
                         from public.parking_bookings where exited_at is not null
                         order by exited_at desc, id desc limit 8)
                    ) as movements
                    order by event_time desc, id desc, event desc limit 8
                    """)) {
                while (rows.next()) {
                    Integer fee = rows.getObject("fee", Integer.class);
                    activity.add(new Activity(rows.getString("slot_id"), rows.getString("event"),
                            rows.getObject("event_time", LocalDateTime.class),
                            fee == null ? null : fee.longValue()));
                }
            }
            connection.commit();
            return new Dashboard(occupied, revenue, activity);
        }
    }

    static NavigableMap<LocalDate, Long> revenue(LocalDate today) throws SQLException {
        NavigableMap<LocalDate, Long> totals = new TreeMap<>();
        try (Connection connection = connect();
             PreparedStatement query = connection.prepareStatement("""
                     select cast(exited_at as date) as day, sum(fee) as revenue
                     from public.parking_bookings where exited_at >= ? and exited_at < ?
                     group by cast(exited_at as date)
                     """)) {
            query.setObject(1, today.minusDays(90).atStartOfDay());
            query.setObject(2, today.atStartOfDay());
            try (ResultSet rows = query.executeQuery()) {
                while (rows.next()) totals.put(rows.getObject("day", LocalDate.class), rows.getLong("revenue"));
            }
        }
        return totals;
    }
}
