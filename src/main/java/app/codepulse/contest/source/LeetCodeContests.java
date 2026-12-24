package app.codepulse.contest.source;

import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/** Unofficial: LeetCode's website GraphQL. */
@Component
public class LeetCodeContests implements ContestSource {
    private static final String QUERY = "query { upcomingContests { title titleSlug startTime duration } }";
    private final Http http;

    public LeetCodeContests(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.LEETCODE; }

    @Override
    public List<ContestInfo> upcoming() {
        JsonNode res = http.postJson("https://leetcode.com/graphql", Map.of("query", QUERY),
                "Referer", "https://leetcode.com/contest/");
        List<ContestInfo> out = new ArrayList<>();
        for (JsonNode c : res.path("data").path("upcomingContests")) {
            Instant start = Instant.ofEpochSecond(c.path("startTime").asLong());
            String slug = c.path("titleSlug").asText();
            out.add(new ContestInfo(Platform.LEETCODE, slug, c.path("title").asText(),
                    "https://leetcode.com/contest/" + slug + "/", start, start.plusSeconds(c.path("duration").asLong())));
        }
        return out;
    }
}
