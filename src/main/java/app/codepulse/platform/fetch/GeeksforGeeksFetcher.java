package app.codepulse.platform.fetch;

import app.codepulse.common.FetchException;
import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * GeeksforGeeks has no documented public API. These are the JSON endpoints its own profile page calls.
 * The profile-info endpoint was checked on Dec 22, 2026; the per-difficulty endpoint is best effort.
 */
@Component
public class GeeksforGeeksFetcher implements PlatformFetcher {
    private final Http http;

    public GeeksforGeeksFetcher(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.GEEKSFORGEEKS; }

    @Override
    public PlatformStats fetch(String handle) {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode res = http.getJson("https://authapi.geeksforgeeks.org/api-get/user-profile-info/?handle=" + h
                + "&article_count=false&redirect=true");
        JsonNode d = res.path("data");
        if (d.isMissingNode() || d.isNull() || !d.has("total_problems_solved")) throw new FetchException.NotFound("gfg:" + handle);
        int total = d.path("total_problems_solved").asInt(0);

        int easy = 0, medium = 0, hard = 0;
        try {
            JsonNode sub = http.postJson("https://practiceapi.geeksforgeeks.org/api/v1/user/problems/submissions/",
                    Map.of("handle", handle, "requestType", "", "year", "", "month", ""));
            JsonNode r = sub.path("result");
            easy = r.path("School").size() + r.path("Basic").size() + r.path("Easy").size();
            medium = r.path("Medium").size();
            hard = r.path("Hard").size();
        } catch (Exception ignored) {
            // Difficulty split is optional; the total still counts.
        }

        String title = d.path("institute_rank").isNumber() ? "Institute rank " + d.path("institute_rank").asInt() : null;
        return new PlatformStats(total, easy, medium, hard, d.path("score").asInt(0), null, title, 0,
                new TreeMap<>(), java.util.List.of(), Map.of());
    }

    @Override
    public String profileText(String handle) {
        String h = URLEncoder.encode(handle, StandardCharsets.UTF_8);
        JsonNode d = http.getJson("https://authapi.geeksforgeeks.org/api-get/user-profile-info/?handle=" + h
                + "&article_count=false&redirect=true").path("data");
        if (d.isMissingNode() || d.isNull() || !d.has("name")) throw new FetchException.NotFound("gfg:" + handle);
        return Texts.join(d, "name", "designation", "institute_name", "organization_name", "school");
    }

    @Override
    public String verifyWhere() { return "the Name or Designation field in GeeksforGeeks' Edit profile"; }
}
