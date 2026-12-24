package app.codepulse.contest.source;

import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/** Official API: contest.list. */
@Component
public class CodeforcesContests implements ContestSource {
    private final Http http;

    public CodeforcesContests(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.CODEFORCES; }

    @Override
    public List<ContestInfo> upcoming() {
        JsonNode res = http.getJson("https://codeforces.com/api/contest.list?gym=false");
        List<ContestInfo> out = new ArrayList<>();
        for (JsonNode c : res.path("result")) {
            String phase = c.path("phase").asText();
            if (!"BEFORE".equals(phase) && !"CODING".equals(phase)) continue;
            Instant start = Instant.ofEpochSecond(c.path("startTimeSeconds").asLong());
            out.add(new ContestInfo(Platform.CODEFORCES, c.path("id").asText(), c.path("name").asText(),
                    "https://codeforces.com/contest/" + c.path("id").asText(),
                    start, start.plusSeconds(c.path("durationSeconds").asLong())));
        }
        return out;
    }
}
