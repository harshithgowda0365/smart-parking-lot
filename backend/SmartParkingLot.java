import java.time.Duration;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Scanner;

// Custom exception thrown when the slot for a vehicle type is occupied
class ParkingFullException extends Exception {
    public ParkingFullException(String message) {
        super(message);
    }
}

// Abstract Vehicle class - common details for all vehicles
abstract class Vehicle {
    private String vehicleNumber;
    private String slotId;
    private LocalDateTime entryTime;
    private LocalDateTime exitTime;
    private int bookedHours = 1;       // duration chosen at booking time
    private int estimatedTotal = 0;    // bookedHours x hourly rate (estimate only)

    public Vehicle(String vehicleNumber, String slotId) {
        this.vehicleNumber = vehicleNumber;
        this.slotId = slotId;
        this.entryTime = LocalDateTime.now();
    }

    public String getVehicleNumber() { return vehicleNumber; }
    public String getSlotId() { return slotId; }
    public LocalDateTime getEntryTime() { return entryTime; }
    public LocalDateTime getExitTime() { return exitTime; }
    public void setExitTime(LocalDateTime exitTime) { this.exitTime = exitTime; }
    void restoreTimes(LocalDateTime entry, LocalDateTime exit) {
        this.entryTime = entry;
        this.exitTime = exit;
    }

    public int getBookedHours() { return bookedHours; }
    public int getEstimatedTotal() { return estimatedTotal; }

    // Called by the server after validating the duration: the estimate is
    // calculated here from this vehicle's own hourly rate (Bike 10, Car 20, Truck 40)
    public void setBookedHours(int bookedHours) {
        this.bookedHours = bookedHours;
        this.estimatedTotal = bookedHours * getHourlyRate();
    }

    public abstract String getVehicleType();
    public abstract int getHourlyRate(); // in Rs.

    // Fee: duration rounded UP to next whole hour, minimum 1 hour
    public int calculateFee() {
        if (exitTime == null) return 0;
        long seconds = Duration.between(entryTime, exitTime).getSeconds();
        long hours = (seconds + 3599) / 3600; // ceil division
        if (hours < 1) hours = 1;
        return (int) hours * getHourlyRate();
    }

    public long getParkedHours() {
        if (exitTime == null) return 0;
        long seconds = Duration.between(entryTime, exitTime).getSeconds();
        long hours = (seconds + 3599) / 3600;
        return hours < 1 ? 1 : hours;
    }
}

class Car extends Vehicle {
    public Car(String vehicleNumber, String slotId) { super(vehicleNumber, slotId); }
    public String getVehicleType() { return "Car"; }
    public int getHourlyRate() { return 20; }
}

class Bike extends Vehicle {
    public Bike(String vehicleNumber, String slotId) { super(vehicleNumber, slotId); }
    public String getVehicleType() { return "Bike"; }
    public int getHourlyRate() { return 10; }
}

class Truck extends Vehicle {
    public Truck(String vehicleNumber, String slotId) { super(vehicleNumber, slotId); }
    public String getVehicleType() { return "Truck"; }
    public int getHourlyRate() { return 40; }
}

// One record in the entry/exit log
class LogEntry {
    Vehicle vehicle;
    LogEntry(Vehicle vehicle) { this.vehicle = vehicle; }
}

public class SmartParkingLot {
    // 15 slots: Bike B1-B5, Car C1-C5, Truck T1-T5 (slotId -> parked vehicle)
    private static Map<String, Vehicle> slots = new HashMap<>();
    // Vehicle number -> parked vehicle (for duplicate check & exit)
    private static Map<String, Vehicle> parkedVehicles = new HashMap<>();
    private static List<LogEntry> logs = new ArrayList<>();
    private static DateTimeFormatter fmt = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");

    public static void main(String[] args) {
        Scanner sc = new Scanner(System.in);
        int choice = 0;

        do {
            System.out.println("\n--- Smart Parking Lot ---");
            System.out.println("1. Park a vehicle");
            System.out.println("2. Exit a vehicle");
            System.out.println("3. View entry and exit logs");
            System.out.println("4. Quit");
            System.out.print("Enter your choice: ");

            String input = sc.nextLine().trim();
            try {
                choice = Integer.parseInt(input);
            } catch (NumberFormatException e) {
                System.out.println("Invalid choice! Please enter a number from 1 to 4.");
                continue;
            }

            switch (choice) {
                case 1:
                    parkVehicle(sc);
                    break;
                case 2:
                    exitVehicle(sc);
                    break;
                case 3:
                    viewLogs();
                    break;
                case 4:
                    System.out.println("Thank you! Program ended.");
                    break;
                default:
                    System.out.println("Invalid choice! Please enter a number from 1 to 4.");
            }
        } while (choice != 4);

        sc.close();
    }

    private static void parkVehicle(Scanner sc) {
        System.out.println("\nSelect vehicle type:");
        System.out.println("1. Bike");
        System.out.println("2. Car");
        System.out.println("3. Truck");
        System.out.print("Enter choice: ");

        int type;
        try {
            type = Integer.parseInt(sc.nextLine().trim());
        } catch (NumberFormatException e) {
            System.out.println("Invalid choice! Please enter 1, 2 or 3.");
            return;
        }
        if (type < 1 || type > 3) {
            System.out.println("Invalid choice! Please enter 1, 2 or 3.");
            return;
        }

        System.out.print("Enter vehicle number: ");
        String number = sc.nextLine().trim().toUpperCase();

        String typeName = (type == 1) ? "Bike" : (type == 2) ? "Car" : "Truck";
        try {
            Vehicle vehicle = parkVehicle(typeName, number);
            System.out.println("Vehicle parked successfully!");
            System.out.println("Vehicle Number : " + vehicle.getVehicleNumber());
            System.out.println("Vehicle Type   : " + vehicle.getVehicleType());
            System.out.println("Slot ID        : " + vehicle.getSlotId());
            System.out.println("Entry Time     : " + vehicle.getEntryTime().format(fmt));
        } catch (ParkingFullException e) {
            System.out.println(e.getMessage()); // e.g. "Truck parking is full."
        } catch (IllegalArgumentException e) {
            System.out.println(e.getMessage());
        }
    }

    // Reusable core logic used by both the console menu and ParkingServer (website)
    public static synchronized Vehicle parkVehicle(String type, String number) throws ParkingFullException {
        if (number == null || number.trim().isEmpty()) {
            throw new IllegalArgumentException("Vehicle number cannot be empty.");
        }
        String num = number.trim().toUpperCase();
        if (parkedVehicles.containsKey(num)) {
            throw new IllegalArgumentException("This vehicle is already parked!");
        }

        // Decide the slot prefix for this type: Bike=B, Car=C, Truck=T
        String prefix;
        String typeName;
        if ("Bike".equalsIgnoreCase(type))            { prefix = "B"; typeName = "Bike"; }
        else if ("Car".equalsIgnoreCase(type))        { prefix = "C"; typeName = "Car"; }
        else if ("Truck".equalsIgnoreCase(type))      { prefix = "T"; typeName = "Truck"; }
        else throw new IllegalArgumentException("Invalid vehicle type!");

        // Allocate the first available slot for this type (e.g. T1, then T2, ...)
        String chosenSlot = null;
        for (int i = 1; i <= 5; i++) {
            String candidate = prefix + i;
            if (!slots.containsKey(candidate)) { chosenSlot = candidate; break; }
        }
        if (chosenSlot == null) {
            throw new ParkingFullException(typeName + " parking is full.");
        }

        Vehicle vehicle;
        if ("Bike".equalsIgnoreCase(typeName))       vehicle = new Bike(num, chosenSlot);
        else if ("Car".equalsIgnoreCase(typeName))   vehicle = new Car(num, chosenSlot);
        else                                         vehicle = new Truck(num, chosenSlot);
        vehicle.setBookedHours(1); // default 1-hour booking

        park(vehicle);
        return vehicle;
    }

    // Book one exact slot chosen on the website (default duration: 1 hour).
    public static synchronized Vehicle parkVehicle(String type, String number, String slotId) throws ParkingFullException {
        return parkVehicle(type, number, slotId, 1);
    }

    // Book one exact slot with a chosen duration. The backend re-checks that
    // the slot is still free at confirmation time (it may have been taken
    // by another user after the page was loaded), validates the duration as
    // a positive whole number of hours, and calculates the estimated total
    // again from the vehicle type's hourly rate.
    public static synchronized Vehicle parkVehicle(String type, String number, String slotId, int bookedHours) throws ParkingFullException {
        if (bookedHours <= 0) {
            throw new IllegalArgumentException("Duration must be a positive whole number of hours.");
        }
        if (number == null || number.trim().isEmpty()) {
            throw new IllegalArgumentException("Vehicle number cannot be empty.");
        }
        String num = number.trim().toUpperCase();
        if (parkedVehicles.containsKey(num)) {
            throw new IllegalArgumentException("This vehicle is already parked!");
        }

        String prefix;
        String typeName;
        if ("Bike".equalsIgnoreCase(type))            { prefix = "B"; typeName = "Bike"; }
        else if ("Car".equalsIgnoreCase(type))        { prefix = "C"; typeName = "Car"; }
        else if ("Truck".equalsIgnoreCase(type))      { prefix = "T"; typeName = "Truck"; }
        else throw new IllegalArgumentException("Invalid vehicle type!");

        String slot = (slotId == null) ? "" : slotId.trim().toUpperCase();
        boolean validSlot = false;
        for (int i = 1; i <= 5; i++) {
            if (slot.equals(prefix + i)) { validSlot = true; break; }
        }
        if (!validSlot) {
            throw new IllegalArgumentException("Invalid slot " + slot + " for " + typeName + ". Please choose a " + typeName + " slot.");
        }

        // Check the exact slot is still available before confirming
        if (slots.containsKey(slot)) {
            throw new ParkingFullException("Slot " + slot + " is no longer available. Please select another slot.");
        }

        Vehicle vehicle;
        if ("Bike".equalsIgnoreCase(typeName))       vehicle = new Bike(num, slot);
        else if ("Car".equalsIgnoreCase(typeName))   vehicle = new Car(num, slot);
        else                                         vehicle = new Truck(num, slot);
        vehicle.setBookedHours(bookedHours); // server calculates estimatedTotal = hours x rate

        park(vehicle);
        return vehicle;
    }

    public static synchronized Vehicle exitVehicleByNumber(String number) {
        if (number == null) return null;
        String num = number.trim().toUpperCase();
        Vehicle vehicle = parkedVehicles.get(num);
        if (vehicle == null) return null;

        vehicle.setExitTime(LocalDateTime.now());
        slots.remove(vehicle.getSlotId()); // free the slot
        parkedVehicles.remove(num);
        return vehicle;
    }

    public static synchronized Map<String, Vehicle> getOccupiedSlots() {
        return new HashMap<>(slots);
    }

    public static synchronized List<LogEntry> getLogs() {
        return new ArrayList<>(logs);
    }

    private static void park(Vehicle vehicle) throws ParkingFullException {
        String slotId = vehicle.getSlotId();
        // Safety check: allocate only a slot that matches the vehicle type
        if (slots.containsKey(slotId)) {
            throw new ParkingFullException(vehicle.getVehicleType() + " parking is full.");
        }
        slots.put(slotId, vehicle);
        parkedVehicles.put(vehicle.getVehicleNumber(), vehicle);
        logs.add(new LogEntry(vehicle));
    }

    private static void exitVehicle(Scanner sc) {
        System.out.print("Enter vehicle number to exit: ");
        String number = sc.nextLine().trim().toUpperCase();

        Vehicle vehicle = exitVehicleByNumber(number);
        if (vehicle == null) {
            System.out.println("Vehicle not found! It is not parked here.");
            return;
        }
        int fee = vehicle.calculateFee();

        System.out.println("\n--- Exit Receipt ---");
        System.out.println("Vehicle Number : " + vehicle.getVehicleNumber());
        System.out.println("Vehicle Type   : " + vehicle.getVehicleType());
        System.out.println("Slot ID        : " + vehicle.getSlotId());
        System.out.println("Entry Time     : " + vehicle.getEntryTime().format(fmt));
        System.out.println("Exit Time      : " + vehicle.getExitTime().format(fmt));
        System.out.println("Parked Hours   : " + vehicle.getParkedHours() + " hour(s)");
        System.out.println("Hourly Rate    : Rs. " + vehicle.getHourlyRate());
        System.out.println("Total Fee      : Rs. " + fee);
    }

    private static void viewLogs() {
        System.out.println("\n--- Entry and Exit Logs ---");
        if (logs.isEmpty()) {
            System.out.println("No logs available.");
            return;
        }
        System.out.println("Vehicle No. | Type  | Slot | Entry Time          | Exit Time           | Fee");
        System.out.println("----------------------------------------------------------------------------");
        for (LogEntry log : logs) {
            Vehicle v = log.vehicle;
            String exit = (v.getExitTime() == null) ? "-" : v.getExitTime().format(fmt);
            String fee = (v.getExitTime() == null) ? "-" : "Rs. " + v.calculateFee();
            System.out.println(v.getVehicleNumber() + " | " + v.getVehicleType() + " | " + v.getSlotId()
                    + " | " + v.getEntryTime().format(fmt) + " | " + exit + " | " + fee);
        }
    }
}
