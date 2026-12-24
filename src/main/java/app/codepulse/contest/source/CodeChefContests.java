package app.codepulse.contest.source;

import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;

/** Unofficial: the JSON list CodeChef's contests page loads (checked Dec 22, 2026). */
@Component
public class CodeChefContests implements ContestSource {
    private final Http http;

    public CodeChefContests(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.CODECHEF; }

    @Override
    public List<ContestInfo> upcoming() {
        JsonNode res = http.getJson("https://www.codechef.com/api/list/contests/all?sort_by=START&sorting_order=asc&offset=0&mode=all");
        List<ContestInfo> out = new ArrayList<>();
        for (String bucket : List.of("present_contests", "future_contests")) {
            for (JsonNode c : res.path(bucket)) {
                String startIso = c.path("contest_start_date_iso").asText("");
                String endIso = c.path("contest_end_date_iso").asText("");
                if (startIso.isBlank() || endIso.isBlank()) continue;
                try {
                    String code = c.path("contest_code").asText();
                    out.add(new ContestInfo(Platform.CODECHEF, code, c.path("contest_name").asText(),
                            "https://www.codechef.com/" + code,
                            OffsetDateTime.parse(startIso).toInstant(),
                            OffsetDateTime.parse(endIso).toInstant()));
                } catch (Exception ignored) {
                    // Skip unparseable contest rows without dropping the rest of the feed.
                }
            }
        }
        return out;
    }
}
