package app.codepulse.platform;

import org.junit.jupiter.api.Test;

import java.time.LocalDate;
import java.util.TreeSet;

import static org.assertj.core.api.Assertions.assertThat;

class StreaksTest {
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 22);

    @Test
    void currentStreakCountsFromYesterdayWhenTodayIsEmpty() {
        var days = new TreeSet<>(java.util.List.of(TODAY.minusDays(3), TODAY.minusDays(2), TODAY.minusDays(1)));
        var r = Streaks.compute(days, TODAY);
        assertThat(r.current()).isEqualTo(3);
        assertThat(r.max()).isEqualTo(3);
    }

    @Test
    void brokenStreakResetsCurrentButKeepsMax() {
        var days = new TreeSet<>(java.util.List.of(TODAY.minusDays(10), TODAY.minusDays(9), TODAY.minusDays(8),
                TODAY.minusDays(8).plusDays(0), TODAY));
        var r = Streaks.compute(days, TODAY);
        assertThat(r.current()).isEqualTo(1);
        assertThat(r.max()).isEqualTo(3);
    }

    @Test
    void emptyHistory() {
        var r = Streaks.compute(new TreeSet<>(), TODAY);
        assertThat(r.current()).isZero();
        assertThat(r.max()).isZero();
    }
}
