package app.codepulse.platform;

import java.time.LocalDate;
import java.util.NavigableSet;

public final class Streaks {
    private Streaks() {}

    public record Result(int current, int max) {}

    /** activeDays: days with at least one submission. A streak still counts as current if the last active day is yesterday. */
    public static Result compute(NavigableSet<LocalDate> activeDays, LocalDate today) {
        int max = 0, run = 0;
        LocalDate prev = null;
        for (LocalDate d : activeDays) {
            run = (prev != null && prev.plusDays(1).equals(d)) ? run + 1 : 1;
            max = Math.max(max, run);
            prev = d;
        }
        int current = 0;
        LocalDate cursor = activeDays.contains(today) ? today : today.minusDays(1);
        while (activeDays.contains(cursor)) {
            current++;
            cursor = cursor.minusDays(1);
        }
        return new Result(current, max);
    }
}
