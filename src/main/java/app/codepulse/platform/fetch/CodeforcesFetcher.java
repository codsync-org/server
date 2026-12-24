package app.codepulse.platform.fetch;

import app.codepulse.common.FetchException;
import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/**
 * Official Codeforces API. Codeforces asks clients to keep to about one call every two seconds,
 * so the three calls here are spaced out.
 */
@Component
public class CodeforcesFetcher implements PlatformFetcher {
    private static final String API = "https://codeforces.com/api/";
    private final Http http;

    public CodeforcesFetcher(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.CODEFORCES; }

    @Override
    public PlatformStats fetch(String handle) {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode info = call("user.info?handles=" + h);
        JsonNode user = info.path(0);
        pause();
        JsonNode ratings = call("user.rating?handle=" + h);
        pause();
        JsonNode subs = call("user.status?handle=" + h + "&from=1&count=10000");

        Map<LocalDate, Integer> daily = new TreeMap<>();
        Map<String, Integer> problemRating = new HashMap<>();
        Map<String, Integer> topics = new HashMap<>();
        for (JsonNode s : subs) {
            LocalDate day = Instant.ofEpochSecond(s.path("creationTimeSeconds").asLong()).atZone(ZoneOffset.UTC).toLocalDate();
            daily.merge(day, 1, Integer::sum);
            if (!"OK".equals(s.path("verdict").asText())) continue;
            JsonNode p = s.path("problem");
            String key = p.path("contestId").asText() + "-" + p.path("index").asText() + "-" + p.path("name").asText();
            if (problemRating.putIfAbsent(key, p.path("rating").asInt(0)) == null) {
                for (JsonNode t : p.path("tags")) topics.merge(t.asText(), 1, Integer::sum);
            }
        }
        int easy = 0, medium = 0, hard = 0;
        for (int r : problemRating.values()) {
            if (r == 0 || r <= 1200) easy++;
            else if (r <= 1900) medium++;
            else hard++;
        }

        List<PlatformStats.RatingPoint> history = new ArrayList<>();
        for (JsonNode r : ratings) {
            history.add(new PlatformStats.RatingPoint(r.path("contestName").asText(),
                    Instant.ofEpochSecond(r.path("ratingUpdateTimeSeconds").asLong()),
                    r.path("newRating").asInt(), r.path("rank").asInt()));
        }
        Integer rating = user.has("rating") ? user.path("rating").asInt() : null;
        Integer maxRating = user.has("maxRating") ? user.path("maxRating").asInt() : null;
        return new PlatformStats(problemRating.size(), easy, medium, hard, rating, maxRating,
                user.path("rank").asText(null), history.size(), daily, history, topics);
    }

    private JsonNode call(String path) {
        JsonNode res;
        try {
            res = http.getJson(API + path);
        } catch (FetchException e) {
            // Codeforces answers 400 with a FAILED status for unknown handles
            if (e.getMessage() != null && e.getMessage().startsWith("HTTP 400")) throw new FetchException.NotFound("codeforces");
            throw e;
        }
        if (!"OK".equals(res.path("status").asText())) {
            String comment = res.path("comment").asText("");
            if (comment.contains("not found")) throw new FetchException.NotFound("codeforces");
            throw new FetchException("Codeforces: " + comment);
        }
        return res.path("result");
    }

    private static void pause() {
        try { Thread.sleep(2100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Override
    public String profileText(String handle) {
        JsonNode user = call("user.info?handles=" + URLEncoder.encode(handle, StandardCharsets.UTF_8)).path(0);
        return Texts.join(user, "firstName", "lastName", "organization", "city");
    }

    @Override
    public String verifyWhere() { return "the First name or Organization field in Codeforces Settings, Social tab"; }
}
