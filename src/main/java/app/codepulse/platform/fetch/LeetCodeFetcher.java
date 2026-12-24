package app.codepulse.platform.fetch;

import app.codepulse.common.FetchException;
import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.*;

/** Uses LeetCode's public GraphQL endpoint (the same one its website uses). It is unofficial and can change. */
@Component
public class LeetCodeFetcher implements PlatformFetcher {
    private static final String URL = "https://leetcode.com/graphql";
    private static final String QUERY = """
            query profile($username: String!) {
              matchedUser(username: $username) {
                username
                submitStatsGlobal { acSubmissionNum { difficulty count } }
                userCalendar { submissionCalendar }
                tagProblemCounts {
                  advanced { tagName problemsSolved }
                  intermediate { tagName problemsSolved }
                  fundamental { tagName problemsSolved }
                }
              }
              userContestRanking(username: $username) { attendedContestsCount rating badge { name } }
              userContestRankingHistory(username: $username) { attended rating ranking contest { title startTime } }
            }""";

    private final Http http;
    private final ObjectMapper mapper;

    public LeetCodeFetcher(Http http, ObjectMapper mapper) {
        this.http = http;
        this.mapper = mapper;
    }

    @Override public Platform platform() { return Platform.LEETCODE; }

    @Override
    public PlatformStats fetch(String handle) {
        JsonNode root = http.postJson(URL,
                Map.of("query", QUERY, "variables", Map.of("username", handle)),
                "Referer", "https://leetcode.com/u/" + handle + "/");
        JsonNode data = root.path("data");
        JsonNode user = data.path("matchedUser");
        if (user.isMissingNode() || user.isNull()) throw new FetchException.NotFound("leetcode:" + handle);

        int total = 0, easy = 0, medium = 0, hard = 0;
        for (JsonNode n : user.path("submitStatsGlobal").path("acSubmissionNum")) {
            int c = n.path("count").asInt();
            switch (n.path("difficulty").asText()) {
                case "All" -> total = c;
                case "Easy" -> easy = c;
                case "Medium" -> medium = c;
                case "Hard" -> hard = c;
                default -> { }
            }
        }

        Map<LocalDate, Integer> daily = new TreeMap<>();
        String cal = user.path("userCalendar").path("submissionCalendar").asText("{}");
        try {
            JsonNode calNode = mapper.readTree(cal);
            calNode.fields().forEachRemaining(e -> {
                LocalDate day = Instant.ofEpochSecond(Long.parseLong(e.getKey())).atZone(ZoneOffset.UTC).toLocalDate();
                daily.merge(day, e.getValue().asInt(), Integer::sum);
            });
        } catch (Exception ignored) {
            // calendar is optional
        }

        Map<String, Integer> topics = new HashMap<>();
        for (String level : List.of("fundamental", "intermediate", "advanced")) {
            for (JsonNode t : user.path("tagProblemCounts").path(level)) {
                topics.merge(t.path("tagName").asText(), t.path("problemsSolved").asInt(), Integer::sum);
            }
        }

        JsonNode ranking = data.path("userContestRanking");
        Integer rating = ranking.isNull() || ranking.isMissingNode() ? null : (int) Math.round(ranking.path("rating").asDouble());
        int attended = ranking.path("attendedContestsCount").asInt(0);
        String badge = ranking.path("badge").path("name").asText(null);

        List<PlatformStats.RatingPoint> history = new ArrayList<>();
        Integer max = rating;
        for (JsonNode h : data.path("userContestRankingHistory")) {
            if (!h.path("attended").asBoolean()) continue;
            int r = (int) Math.round(h.path("rating").asDouble());
            max = max == null ? r : Math.max(max, r);
            history.add(new PlatformStats.RatingPoint(
                    h.path("contest").path("title").asText(),
                    Instant.ofEpochSecond(h.path("contest").path("startTime").asLong()),
                    r, h.path("ranking").asInt()));
        }
        return new PlatformStats(total, easy, medium, hard, rating, max, badge, attended, daily, history, topics);
    }

    private static final String PROFILE_QUERY = """
            query bio($username: String!) {
              matchedUser(username: $username) { profile { realName aboutMe company school jobTitle } }
            }""";

    @Override
    public String profileText(String handle) {
        JsonNode root = http.postJson(URL, Map.of("query", PROFILE_QUERY, "variables", Map.of("username", handle)),
                "Referer", "https://leetcode.com/u/" + handle + "/");
        JsonNode user = root.path("data").path("matchedUser");
        if (user.isMissingNode() || user.isNull()) throw new FetchException.NotFound("leetcode:" + handle);
        return Texts.join(user.path("profile"));
    }

    @Override
    public String verifyWhere() { return "the Summary (About me) or Name field in LeetCode's Edit profile"; }
}
