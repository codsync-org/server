package app.codepulse.platform.fetch;

import app.codepulse.common.FetchException;
import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.util.*;

/**
 * Rating history comes from AtCoder's own JSON. Solved counts and submissions come from the
 * community AtCoder Problems API (kenkoooo.com), which asks for at least one second between calls.
 */
@Component
public class AtCoderFetcher implements PlatformFetcher {
    private static final String PROBLEMS_API = "https://kenkoooo.com/atcoder/atcoder-api/v3/";
    private static final int MAX_SUBMISSION_PAGES = 10;
    private final Http http;

    public AtCoderFetcher(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.ATCODER; }

    @Override
    public PlatformStats fetch(String handle) {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode history = http.getJson("https://atcoder.jp/users/" + h + "/history/json");

        List<PlatformStats.RatingPoint> points = new ArrayList<>();
        Integer rating = null, max = null;
        for (JsonNode c : history) {
            if (!c.path("IsRated").asBoolean()) continue;
            int r = c.path("NewRating").asInt();
            rating = r;
            max = max == null ? r : Math.max(max, r);
            points.add(new PlatformStats.RatingPoint(c.path("ContestName").asText(),
                    OffsetDateTime.parse(c.path("EndTime").asText()).toInstant(), r, c.path("Place").asInt()));
        }

        int solved;
        try {
            solved = http.getJson(PROBLEMS_API + "user/ac_rank?user=" + h).path("count").asInt(0);
        } catch (FetchException.NotFound e) {
            if (history.isEmpty()) throw e;
            solved = 0;
        }

        Map<LocalDate, Integer> daily = new TreeMap<>();
        Set<String> acProblems = new HashSet<>();
        long from = Instant.now().minus(Duration.ofDays(366)).getEpochSecond();
        for (int page = 0; page < MAX_SUBMISSION_PAGES; page++) {
            pause();
            JsonNode subs = http.getJson(PROBLEMS_API + "user/submissions?user=" + h + "&from_second=" + from);
            if (!subs.isArray() || subs.isEmpty()) break;
            long last = from;
            for (JsonNode s : subs) {
                long t = s.path("epoch_second").asLong();
                last = Math.max(last, t);
                daily.merge(Instant.ofEpochSecond(t).atZone(ZoneOffset.UTC).toLocalDate(), 1, Integer::sum);
                if ("AC".equals(s.path("result").asText())) acProblems.add(s.path("problem_id").asText());
            }
            if (subs.size() < 500) break;
            from = last + 1;
        }
        if (history.isEmpty() && solved == 0 && daily.isEmpty()) throw new FetchException.NotFound("atcoder:" + handle);

        // AtCoder has no difficulty labels; count everything as medium for the split.
        return new PlatformStats(solved, 0, solved, 0, rating, max, rankTitle(rating), points.size(),
                daily, points, Map.of());
    }

    private static String rankTitle(Integer r) {
        if (r == null) return null;
        if (r >= 2800) return "Red";
        if (r >= 2400) return "Orange";
        if (r >= 2000) return "Yellow";
        if (r >= 1600) return "Blue";
        if (r >= 1200) return "Cyan";
        if (r >= 800) return "Green";
        if (r >= 400) return "Brown";
        return "Gray";
    }

    private static void pause() {
        try { Thread.sleep(1100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    @Override
    public String profileText(String handle) {
        String html = http.get("https://atcoder.jp/users/" + URLEncoder.encode(handle, StandardCharsets.UTF_8));
        org.jsoup.nodes.Document doc = org.jsoup.Jsoup.parse(html);
        org.jsoup.nodes.Element table = doc.selectFirst("table.dl-table");
        return table != null ? table.text() : doc.body().text();
    }

    @Override
    public String verifyWhere() { return "the Affiliation field in AtCoder's General settings"; }
}
