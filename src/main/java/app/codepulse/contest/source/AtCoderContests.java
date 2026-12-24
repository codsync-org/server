package app.codepulse.contest.source;

import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;

/** Scraped: the "Upcoming Contests" table on atcoder.jp/contests. */
@Component
public class AtCoderContests implements ContestSource {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ssZ");
    private final Http http;

    public AtCoderContests(Http http) { this.http = http; }

    @Override public Platform platform() { return Platform.ATCODER; }

    @Override
    public List<ContestInfo> upcoming() {
        Document doc = Jsoup.parse(http.get("https://atcoder.jp/contests/?lang=en"));
        List<ContestInfo> out = new ArrayList<>();
        for (String id : List.of("#contest-table-action", "#contest-table-upcoming")) {
            for (Element row : doc.select(id + " tbody tr")) {
                var cells = row.select("td");
                if (cells.size() < 3) continue;
                Element link = cells.get(1).selectFirst("a[href^=/contests/]");
                Element time = cells.get(0).selectFirst("time");
                if (link == null || time == null) continue;
                try {
                    Instant start = OffsetDateTime.parse(time.text().trim(), TIME).toInstant();
                    String[] hm = cells.get(2).text().trim().split(":");
                    Duration dur = Duration.ofHours(Long.parseLong(hm[0])).plusMinutes(hm.length > 1 ? Long.parseLong(hm[1]) : 0);
                    String slug = link.attr("href").replace("/contests/", "");
                    out.add(new ContestInfo(Platform.ATCODER, slug, link.text(), "https://atcoder.jp/contests/" + slug,
                            start, start.plus(dur)));
                } catch (Exception ignored) {
                    // Skip rows with non-standard duration or date formats (e.g., permanent contests).
                }
            }
        }
        return out;
    }
}
