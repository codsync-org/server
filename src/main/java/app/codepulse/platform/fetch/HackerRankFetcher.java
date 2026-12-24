package app.codepulse.platform.fetch;

import app.codepulse.common.FetchException;
import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * HackerRank's public profile is served by undocumented REST endpoints (/rest/hackers/...).
 * Both endpoints used here were checked on Dec 22, 2026.
 */
@Component
public class HackerRankFetcher implements PlatformFetcher {
    private final Http http;

    public HackerRankFetcher(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.HACKERRANK; }

    @Override
    public PlatformStats fetch(String handle) {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode badges = http.getJson("https://www.hackerrank.com/rest/hackers/" + h + "/badges");
        if (!badges.path("status").asBoolean(false)) throw new FetchException.NotFound("hackerrank:" + handle);

        int solved = 0;
        int stars = 0;
        int bestStars = 0;
        String bestBadge = null;
        Map<String, Integer> domains = new HashMap<>();
        for (JsonNode b : badges.path("models")) {
            int n = b.path("solved").asInt(0);
            solved += n;
            domains.put(b.path("badge_name").asText(), n);
            if ("problem-solving".equals(b.path("badge_type").asText())) stars = b.path("stars").asInt(0);
            if (b.path("stars").asInt(0) > bestStars) {
                bestStars = b.path("stars").asInt(0);
                bestBadge = b.path("badge_name").asText();
            }
        }

        Map<LocalDate, Integer> daily = new TreeMap<>();
        try {
            JsonNode hist = http.getJson("https://www.hackerrank.com/rest/hackers/" + h + "/submission_histories");
            hist.fields().forEachRemaining(e -> daily.merge(LocalDate.parse(e.getKey()), e.getValue().asInt(), Integer::sum));
        } catch (Exception ignored) {
            // heatmap is optional
        }

        // HackerRank has no difficulty split or contest rating on the profile; the badge domains go in as topics.
        return new PlatformStats(solved, 0, 0, 0, null, null, stars > 0 ? stars + "★ Problem Solving" : bestStars > 0 ? bestStars + "★ " + bestBadge : null, 0,
                daily, List.of(), domains);
    }

    @Override
    public String profileText(String handle) {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode m = http.getJson("https://www.hackerrank.com/rest/contests/master/hackers/" + h + "/profile").path("model");
        if (m.isMissingNode() || m.isNull()) throw new FetchException.NotFound("hackerrank:" + handle);
        return Texts.join(m, "name", "short_bio", "jobs_headline", "personal_first_name", "personal_last_name", "company", "school");
    }

    @Override
    public String verifyWhere() { return "the Headline or About field in HackerRank's profile"; }
}
