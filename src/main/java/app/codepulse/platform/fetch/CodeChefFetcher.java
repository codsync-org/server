package app.codepulse.platform.fetch;

import app.codepulse.common.FetchException;
import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.jsoup.Jsoup;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.springframework.stereotype.Component;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** CodeChef has no public profile API, so this reads the public profile page. Fragile by nature. */
@Component
public class CodeChefFetcher implements PlatformFetcher {
    private static final Pattern ALL_RATING = Pattern.compile("var\\s+all_rating\\s*=\\s*(\\[.*?\\]);", Pattern.DOTALL);
    private static final Pattern HEATMAP = Pattern.compile("userDailySubmissionsStats\\s*=\\s*(\\[.*?\\]);", Pattern.DOTALL);
    private static final Pattern NUMBER = Pattern.compile("(\\d+)");
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    /** The heatmap writes dates without leading zeros, e.g. 2026-7-5. */
    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-M-d");

    private final Http http;
    private final ObjectMapper mapper;

    public CodeChefFetcher(Http http, ObjectMapper mapper) {
        this.http = http;
        this.mapper = mapper;
    }

    @Override public Platform platform() { return Platform.CODECHEF; }

    @Override
    public PlatformStats fetch(String handle) {
        String html = http.get("https://www.codechef.com/users/" + URLEncoder.encode(handle, StandardCharsets.UTF_8));
        Document doc = Jsoup.parse(html);
        if (doc.selectFirst(".user-details-container, .rating-number") == null) {
            throw new FetchException.NotFound("codechef:" + handle);
        }

        Integer rating = firstInt(doc.selectFirst(".rating-number"));
        Integer max = null;
        Element header = doc.selectFirst(".rating-header small");
        if (header != null) max = firstInt(header);
        if (max == null) max = rating;
        String stars = Optional.ofNullable(doc.selectFirst(".rating-star")).map(e -> e.select("span").size() + "★").orElse(null);

        int solved = 0;
        for (Element h3 : doc.select("h3")) {
            String t = h3.text();
            if (t.startsWith("Total Problems Solved")) solved = Optional.ofNullable(firstInt(h3)).orElse(0);
        }

        List<PlatformStats.RatingPoint> history = new ArrayList<>();
        Matcher m = ALL_RATING.matcher(html);
        if (m.find()) {
            try {
                DateTimeFormatter f = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
                for (JsonNode c : mapper.readTree(m.group(1))) {
                    history.add(new PlatformStats.RatingPoint(c.path("name").asText(),
                            LocalDateTime.parse(c.path("end_date").asText(), f).atZone(IST).toInstant(),
                            c.path("rating").asInt(), c.path("rank").asInt()));
                }
            } catch (Exception ignored) { }
        }

        Map<LocalDate, Integer> daily = new TreeMap<>();
        Matcher hm = HEATMAP.matcher(html);
        if (hm.find()) {
            try {
                for (JsonNode d : mapper.readTree(hm.group(1))) {
                    daily.merge(LocalDate.parse(d.path("date").asText(), DAY), d.path("value").asInt(), Integer::sum);
                }
            } catch (Exception ignored) { }
        }

        // CodeChef shows no difficulty split publicly, and its total includes practice-path MCQs,
        // so the solves count once each, without a difficulty weight.
        return new PlatformStats(solved, 0, 0, 0, rating, max, stars, history.size(), daily, history, Map.of());
    }

    private static Integer firstInt(Element e) {
        if (e == null) return null;
        Matcher m = NUMBER.matcher(e.text());
        return m.find() ? Integer.parseInt(m.group(1)) : null;
    }

    @Override
    public String profileText(String handle) {
        String html = http.get("https://www.codechef.com/users/" + URLEncoder.encode(handle, StandardCharsets.UTF_8));
        Document doc = Jsoup.parse(html);
        if (doc.selectFirst(".user-details-container, .rating-number") == null) throw new FetchException.NotFound("codechef:" + handle);
        Element details = doc.selectFirst(".user-details-container");
        return details != null ? details.text() : doc.body().text();
    }

    @Override
    public String verifyWhere() { return "the Name field in CodeChef's Edit profile"; }
}
