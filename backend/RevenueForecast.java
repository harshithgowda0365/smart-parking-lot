import java.sql.SQLException;
import java.time.*;
import java.util.*;

final class RevenueForecast {
    private static final int MIN_DAYS = 28;

    // Fit one mean daily revenue per weekday using completed calendar days.
    static double[] fit(LocalDate start, LocalDate end, Map<LocalDate, Long> totals) {
        double[] sums = new double[7];
        int[] counts = new int[7];
        for (LocalDate day = start; day.isBefore(end); day = day.plusDays(1)) {
            int index = day.getDayOfWeek().ordinal();
            sums[index] += totals.getOrDefault(day, 0L);
            counts[index]++;
        }
        for (int i = 0; i < sums.length; i++) sums[i] /= counts[i];
        return sums;
    }

    static String forecast() throws SQLException {
        LocalDate today = LocalDate.now(ParkingDatabase.PARKING_ZONE);
        NavigableMap<LocalDate, Long> totals = ParkingDatabase.revenue(today);
        long days = totals.isEmpty() ? 0 : java.time.temporal.ChronoUnit.DAYS.between(totals.firstKey(), today);
        if (days < MIN_DAYS) {
            return "{\"status\":\"insufficient_data\",\"historyDays\":" + days
                    + ",\"requiredDays\":" + MIN_DAYS + "}";
        }
        LocalDate holdoutStart = today.minusDays(7);
        double[] validationModel = fit(totals.firstKey(), holdoutStart, totals);
        double error = 0;
        for (LocalDate day = holdoutStart; day.isBefore(today); day = day.plusDays(1)) {
            error += Math.abs(validationModel[day.getDayOfWeek().ordinal()] - totals.getOrDefault(day, 0L));
        }

        double[] model = fit(totals.firstKey(), today, totals);
        StringJoiner forecast = new StringJoiner(",", "[", "]");
        for (int i = 1; i <= 7; i++) {
            LocalDate day = today.plusDays(i);
            forecast.add(String.format(Locale.ROOT, "{\"date\":\"%s\",\"revenue\":%.2f}",
                    day, model[day.getDayOfWeek().ordinal()]));
        }
        return String.format(Locale.ROOT,
                "{\"status\":\"ready\",\"historyDays\":%d,\"holdoutMAE\":%.2f,\"days\":%s}",
                days, error / 7, forecast);
    }
}
