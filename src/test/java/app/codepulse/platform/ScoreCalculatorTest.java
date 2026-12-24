package app.codepulse.platform;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class ScoreCalculatorTest {
    @Test
    void zeroForEmptyProfile() {
        assertThat(ScoreCalculator.score(0, 0, 0, 0, null, null, null, null, 0, 0)).isZero();
    }

    @Test
    void staysWithinThousandAndRewardsHarderWork() {
        double low = ScoreCalculator.score(50, 10, 0, 0, null, null, null, null, 30, 5);
        double high = ScoreCalculator.score(300, 500, 150, 200, 2200, 1900, 1800, null, 400, 90);
        double max = ScoreCalculator.score(5000, 5000, 5000, 0, 4000, 4000, 4000, 4000, 1000, 1000);
        assertThat(low).isLessThan(high);
        assertThat(max).isLessThanOrEqualTo(1000.0);
        assertThat(high).isBetween(500.0, 1000.0);
    }
}
