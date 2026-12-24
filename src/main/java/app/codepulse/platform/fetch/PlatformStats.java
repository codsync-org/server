package app.codepulse.platform.fetch;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

/** Everything one fetch of one platform profile returns, already normalised. */
public record PlatformStats(
        int totalSolved,
        int easySolved,
        int mediumSolved,
        int hardSolved,
        Integer rating,
        Integer maxRating,
        String rankTitle,
        int contestsAttended,
        Map<LocalDate, Integer> dailySubmissions,
        List<RatingPoint> ratingHistory,
        Map<String, Integer> topics) {

    public record RatingPoint(String contestName, Instant at, int rating, Integer rank) {}
}
