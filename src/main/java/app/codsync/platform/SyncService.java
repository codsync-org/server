package app.codsync.platform;

import app.codsync.common.ApiException;
import app.codsync.common.FetchException;
import app.codsync.config.AppProperties;
import app.codsync.platform.fetch.PlatformFetcher;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@Service
public class SyncService {
    private static final Logger log = LoggerFactory.getLogger(SyncService.class);

    private final Map<Platform, PlatformFetcher> fetchers = new EnumMap<>(Platform.class);
    private final PlatformAccountRepository accounts;
    private final StatsAggregator aggregator;
    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final Set<Long> running = ConcurrentHashMap.newKeySet();
    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

    public SyncService(List<PlatformFetcher> fetcherList, PlatformAccountRepository accounts, StatsAggregator aggregator,
                       JdbcTemplate jdbc, AppProperties props) {
        fetcherList.forEach(f -> fetchers.put(f.platform(), f));
        this.accounts = accounts;
        this.aggregator = aggregator;
        this.jdbc = jdbc;
        this.props = props;
    }

    public PlatformFetcher fetcher(Platform p) { return fetchers.get(p); }

    public boolean isSyncing(long userId) { return running.contains(userId); }

    public Instant nextSyncAt(long userId) {
        Instant last = jdbc.queryForList("select last_manual_sync from user_stats where user_id = ?", java.sql.Timestamp.class, userId)
                .stream().filter(java.util.Objects::nonNull).map(java.sql.Timestamp::toInstant).findFirst().orElse(null);
        if (last == null) return null;
        Instant next = last.plus(Duration.ofMinutes(props.sync().manualSyncCooldownMinutes()));
        return next.isAfter(Instant.now()) ? next : null;
    }

    /** Manual sync from the app, limited by a per-user cooldown. Refreshes verified platforms in the background. */
    public Instant requestSync(long userId) {
        boolean hasVerified = accounts.forUser(userId).stream().anyMatch(a -> a.verifiedAt() != null);
        if (!hasVerified) {
            throw ApiException.badRequest("no_verified_platforms", "Verify at least one coding platform first");
        }
        Instant now = Instant.now();
        Instant next = nextSyncAt(userId);
        if (next != null) {
            long secs = Math.max(1, Duration.between(now, next).getSeconds());
            long mins = (secs + 59) / 60;
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "sync_cooldown",
                    "You can sync again in " + (secs < 60 ? secs + "s" : mins + " min"));
        }
        jdbc.update("update user_stats set last_manual_sync = ? where user_id = ?", java.sql.Timestamp.from(now), userId);
        syncAsync(userId);
        return now.plus(Duration.ofMinutes(props.sync().manualSyncCooldownMinutes()));
    }

    public void syncAsync(long userId) {
        if (running.contains(userId)) return;
        executor.submit(() -> syncUser(userId));
    }

    public void syncUser(long userId) {
        if (!running.add(userId)) return;
        try {
            for (var acc : accounts.forUser(userId)) {
                if (acc.verifiedAt() != null) syncAccount(acc);
            }
            aggregator.recompute(userId);
        } catch (Exception e) {
            log.warn("Sync failed for user {}: {}", userId, e.toString());
        } finally {
            running.remove(userId);
        }
    }

    public void recompute(long userId) { aggregator.recompute(userId); }

    public void syncAccount(PlatformAccountRepository.Account acc) {
        try {
            var stats = fetchers.get(acc.platform()).fetch(acc.handle());
            accounts.saveStats(acc.id(), stats);
        } catch (FetchException.NotFound e) {
            accounts.markError(acc.id(), "Handle not found on " + acc.platform().label + ". Make sure your account is not private.");
        } catch (Exception e) {
            log.info("Fetch {} {} failed: {}", acc.platform(), acc.handle(), e.getMessage());
            accounts.markError(acc.id(), "Could not reach " + acc.platform().label + " right now");
        }
    }

    /** Background refresh of every linked user, one at a time to stay gentle with the platforms. */
    @Scheduled(cron = "${app.sync.profile-cron}", zone = "UTC")
    public void syncEveryone() {
        List<Long> users = accounts.usersWithAccounts();
        log.info("Scheduled profile sync for {} users", users.size());
        for (Long id : users) syncUser(id);
    }
}
