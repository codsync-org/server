package app.codepulse.contest;

import app.codepulse.config.AppProperties;
import app.codepulse.contest.source.ContestInfo;
import app.codepulse.contest.source.ContestSource;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executors;

@Service
public class ContestService {
    private static final Logger log = LoggerFactory.getLogger(ContestService.class);

    private final List<ContestSource> sources;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public ContestService(List<ContestSource> sources, JdbcTemplate jdbc, AppProperties props) {
        this.sources = sources;
        this.jdbc = jdbc;
        this.props = props;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void onStartup() {
        if (props.sync().runContestSyncOnStartup()) Executors.newVirtualThreadPerTaskExecutor().submit(this::syncAll);
    }

    /** Pulls every platform's upcoming contests. One failing platform does not stop the others. */
    @Scheduled(cron = "${app.sync.contest-cron}", zone = "UTC")
    public Map<String, Object> syncAll() {
        Map<String, Object> result = new LinkedHashMap<>();
        for (ContestSource s : sources) {
            try {
                List<ContestInfo> list = s.upcoming();
                for (ContestInfo c : list) upsert(c);
                result.put(s.platform().name(), list.size());
            } catch (Exception e) {
                log.warn("Contest sync failed for {}: {}", s.platform(), e.toString());
                result.put(s.platform().name(), "error: " + e.getMessage());
            }
        }
        log.info("Contest sync: {}", result);
        return result;
    }

    void upsert(ContestInfo c) {
        jdbc.update("""
                insert into contests(platform, external_id, name, url, start_at, end_at, updated_at)
                values (?, ?, ?, ?, ?, ?, now())
                on conflict (platform, external_id) do update set name = excluded.name, url = excluded.url,
                    start_at = excluded.start_at, end_at = excluded.end_at, updated_at = now()""",
                c.platform().name(), c.externalId(), c.name().length() > 300 ? c.name().substring(0, 300) : c.name(),
                c.url(), Timestamp.from(c.startAt()), Timestamp.from(c.endAt()));
    }
}
