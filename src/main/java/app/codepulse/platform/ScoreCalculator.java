package app.codepulse.platform;

/**
 * Pulse Score, 0 to 1000, used for the default leaderboard.
 *  - Problem solving, up to 450: weighted solves (easy 1, medium 2, hard 3) on a curve that flattens out.
 *  - Contest strength, up to 400: mean of the two best normalised contest ratings across platforms.
 *  - Consistency, up to 150: active days in the stored history plus the longest streak.
 */
public final class ScoreCalculator {
    private ScoreCalculator() {}

    public static double score(int easy, int medium, int hard, int otherSolved,
                               Integer leetcode, Integer codeforces, Integer codechef, Integer atcoder,
                               int activeDays, int maxStreak) {
        double weighted = easy + 2.0 * medium + 3.0 * hard + otherSolved;
        double solving = 450 * (1 - Math.exp(-weighted / 1200.0));

        double[] norms = {
                norm(leetcode, 1400, 3200), norm(codeforces, 800, 3000),
                norm(codechef, 1400, 2800), norm(atcoder, 200, 2800)};
        java.util.Arrays.sort(norms);
        double best = norms[3], second = norms[2];
        double contest = 400 * (second > 0 ? (best + second) / 2 : best * 0.85);

        double consistency = 100 * Math.min(1.0, activeDays / 365.0) + 50 * Math.min(1.0, maxStreak / 60.0);
        return Math.round((solving + contest + consistency) * 100.0) / 100.0;
    }

    private static double norm(Integer rating, int floor, int ceil) {
        if (rating == null || rating <= floor) return 0;
        return Math.min(1.0, (rating - floor) / (double) (ceil - floor));
    }
}
