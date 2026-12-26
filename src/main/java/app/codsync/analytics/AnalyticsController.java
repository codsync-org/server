package app.codsync.analytics;

import app.codsync.auth.CurrentUser;
import app.codsync.auth.UserRepository;
import app.codsync.common.ApiException;
import app.codsync.platform.Platform;
import app.codsync.platform.SyncService;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Date;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.*;

/** Dashboard analytics for the signed-in user, and the same view for any public profile. */
@RestController
public class AnalyticsController {
    private final JdbcTemplate jdbc;
    private final UserRepository users;
    private final SyncService sync;

    public AnalyticsController(JdbcTemplate jdbc, UserRepository users, SyncService sync) {
        this.jdbc = jdbc;
        this.users = users;
        this.sync = sync;
    }

    @GetMapping("/v1/me/dashboard")
    public Map<String, Object> myDashboard(@RequestParam(defaultValue = "365") int days) {
        long userId = CurrentUser.id();
        Map<String, Object> out = dashboard(userId, days);
        var nextSyncAt = sync.nextSyncAt(userId);
        if (nextSyncAt != null) out.put("nextSyncAt", nextSyncAt);
        return out;
    }

    @GetMapping("/v1/profiles/{username}")
    public Map<String, Object> publicDashboard(@PathVariable String username, @RequestParam(defaultValue = "365") int days) {
        var u = users.findByUsername(username).orElseThrow(() -> ApiException.notFound("Profile"));
        return dashboard(u.id(), days);
    }

    @GetMapping("/v1/me/ratings")
    public Map<String, Object> ratings(@RequestParam String platform) {
        Platform p = Platform.parse(platform);
        var rows = jdbc.queryForList("""
                select r.contest_name as name, r.contest_at as at, r.rating, r.contest_rank as rank
                from rating_history r join platform_accounts a on a.id = r.account_id
                where a.user_id = ? and a.platform = ? and a.verified_at is not null order by r.contest_at""", CurrentUser.id(), p.name());
        return Map.of("platform", p.name(), "points", rows);
    }

    Map<String, Object> dashboard(long userId, int days) {
        days = Math.max(30, Math.min(days, 730));
        var user = users.findById(userId).orElseThrow(() -> ApiException.notFound("User"));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("user", Map.of("username", user.username(), "displayName", user.displayName(),
                "avatarUrl", Objects.toString(user.avatarUrl(), ""), "college", Objects.toString(user.college(), "")));

        Map<String, Object> s = jdbc.queryForMap("select * from user_stats where user_id = ?", userId);
        Integer rank = jdbc.queryForObject("select count(*) + 1 from user_stats where score > ?", Integer.class, s.get("score"));
        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalSolved", s.get("total_solved"));
        summary.put("activeDays", s.get("active_days"));
        summary.put("currentStreak", s.get("current_streak"));
        summary.put("maxStreak", s.get("max_streak"));
        summary.put("totalContests", s.get("total_contests"));
        summary.put("score", s.get("score"));
        summary.put("globalRank", rank);
        summary.put("updatedAt", s.get("updated_at"));
        out.put("summary", summary);
        out.put("difficulty", Map.of("easy", s.get("easy_solved"), "medium", s.get("medium_solved"), "hard", s.get("hard_solved"),
                "other", Math.max(0, num(s.get("total_solved")) - num(s.get("easy_solved")) - num(s.get("medium_solved")) - num(s.get("hard_solved")))));

        out.put("platforms", jdbc.queryForList("""
                select a.platform, a.handle, a.status, a.last_error as "lastError", a.last_synced_at as "lastSyncedAt",
                       coalesce(p.total_solved,0) as "totalSolved", p.rating, p.max_rating as "maxRating",
                       p.rank_title as "rankTitle", coalesce(p.contests_attended,0) as "contestsAttended",
                       (a.verified_at is not null) as verified
                from platform_accounts a left join platform_stats p on p.account_id = a.id
                where a.user_id = ? and a.verified_at is not null order by coalesce(p.total_solved,0) desc""", userId));

        LocalDate today = LocalDate.now(ZoneId.of(user.timezone()));
        LocalDate from = today.minusDays(days - 1L);
        List<Map<String, Object>> heat = new ArrayList<>();
        jdbc.query("""
                select d.day, sum(d.submissions) as n from daily_activity d join platform_accounts a on a.id = d.account_id
                where a.user_id = ? and a.verified_at is not null and d.day between ? and ? group by d.day order by d.day""",
                rs -> { heat.add(Map.of("date", rs.getDate("day").toLocalDate().toString(), "count", rs.getInt("n"))); },
                userId, Date.valueOf(from), Date.valueOf(today));
        out.put("heatmap", Map.of("from", from.toString(), "to", today.toString(), "days", heat));

        out.put("topics", jdbc.queryForList("""
                select t.topic, sum(t.solved) as solved from topic_stats t join platform_accounts a on a.id = t.account_id
                where a.user_id = ? and a.verified_at is not null and a.platform <> 'HACKERRANK' group by t.topic order by solved desc limit 15""", userId));

        out.put("ratingSeries", jdbc.queryForList("""
                select a.platform, r.contest_name as name, r.contest_at as at, r.rating
                from rating_history r join platform_accounts a on a.id = r.account_id
                where a.user_id = ? and a.verified_at is not null order by a.platform, r.contest_at""", userId));

        out.put("syncing", sync.isSyncing(userId));
        return out;
    }

    private static int num(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
}
