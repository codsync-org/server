package app.codepulse.diag;

import app.codepulse.common.Http;
import app.codepulse.platform.Platform;
import app.codepulse.platform.SyncService;
import app.codepulse.platform.fetch.PlatformFetcher;
import app.codepulse.platform.fetch.PlatformStats;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Optional startup check of the profile fetchers against the live sites.
 * Set DIAG_PROFILES to e.g. "LEETCODE=alice;CODECHEF=bob" and the results are logged once after startup.
 * Leave it unset in normal use. Nothing is stored and no endpoint is exposed.
 */
@Component
public class FetcherDiagnostics {
    private static final Logger log = LoggerFactory.getLogger(FetcherDiagnostics.class);

    private final SyncService sync;
    private final Http http;
    private final String spec;

    public FetcherDiagnostics(SyncService sync, Http http, @Value("${DIAG_PROFILES:}") String spec) {
        this.sync = sync;
        this.http = http;
        this.spec = spec;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void run() {
        if (spec == null || spec.isBlank()) return;
        Thread.ofVirtual().start(() -> {
            for (String part : spec.split(";")) {
                String[] kv = part.trim().split("=", 2);
                if (kv.length != 2) continue;
                Platform p;
                try { p = Platform.valueOf(kv[0].trim().toUpperCase()); } catch (IllegalArgumentException e) { continue; }
                check(p, kv[1].trim());
                if (p == Platform.CODECHEF) probeCodeChef(kv[1].trim());
            }
            log.info("DIAG done");
        });
    }

    /** Logs where the CodeChef profile page keeps its heatmap data, to keep the parser current. */
    private void probeCodeChef(String handle) {
        try {
            String html = http.get("https://www.codechef.com/users/" + handle);
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("(?i)(heat|dailysub|submissionsstat|daily_sub|ajax|/api/)").matcher(html);
            int n = 0;
            int lastEnd = -1;
            while (m.find() && n < 25) {
                if (m.start() < lastEnd) continue;
                int a = Math.max(0, m.start() - 120), b = Math.min(html.length(), m.end() + 180);
                log.info("DIAG CC-PROBE {}: {}", n++, html.substring(a, b).replaceAll("\\s+", " "));
                lastEnd = b;
            }
            log.info("DIAG CC-PROBE html length {}", html.length());
        } catch (Exception e) {
            log.warn("DIAG CC-PROBE failed: {}", e.toString());
        }
    }

    private void check(Platform p, String handle) {
        PlatformFetcher f = sync.fetcher(p);
        if (f == null) { log.info("DIAG {} {}: no fetcher", p, handle); return; }
        long t0 = System.currentTimeMillis();
        try {
            PlatformStats s = f.fetch(handle);
            int activeDays = s.dailySubmissions() == null ? 0 : s.dailySubmissions().size();
            int subs = s.dailySubmissions() == null ? 0 : s.dailySubmissions().values().stream().mapToInt(Integer::intValue).sum();
            log.info("DIAG {} {} OK in {} ms: solved={} (e={} m={} h={}) rating={} max={} rank={} contests={} activeDays={} submissions={} ratingPoints={} topics={}",
                    p, handle, System.currentTimeMillis() - t0, s.totalSolved(), s.easySolved(), s.mediumSolved(), s.hardSolved(),
                    s.rating(), s.maxRating(), s.rankTitle(), s.contestsAttended(), activeDays, subs,
                    s.ratingHistory() == null ? 0 : s.ratingHistory().size(), s.topics() == null ? 0 : s.topics().size());
        } catch (Exception e) {
            Throwable root = e;
            while (root.getCause() != null && root.getCause() != root) root = root.getCause();
            log.warn("DIAG {} {} FAILED in {} ms: {} | root: {}", p, handle, System.currentTimeMillis() - t0, e, root);
        }
    }
}
