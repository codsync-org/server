package app.codepulse.leaderboard;

import app.codepulse.auth.CurrentUser;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Leaderboard over user_stats. Ranks use SQL window functions, so ties share a rank.
 * scope=college limits it to users with the same college as the signed-in user.
 */
@RestController
public class LeaderboardController {
    private static final Map<String, String> METRICS = Map.of(
            "score", "s.score",
            "solved", "s.total_solved",
            "leetcode", "s.leetcode_rating",
            "codeforces", "s.codeforces_rating",
            "codechef", "s.codechef_rating",
            "streak", "s.max_streak");

    private final JdbcTemplate jdbc;

    public LeaderboardController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    @GetMapping("/v1/leaderboard")
    public Map<String, Object> page(@RequestParam(defaultValue = "score") String metric,
                                    @RequestParam(defaultValue = "global") String scope,
                                    @RequestParam(defaultValue = "0") int offset,
                                    @RequestParam(defaultValue = "25") int limit) {
        String col = column(metric);
        limit = Math.max(1, Math.min(limit, 100));
        offset = Math.max(0, offset);
        String college = collegeFilter(scope);
        List<Object> args = new ArrayList<>();
        String where = col + " is not null and " + col + " > 0";
        if (college != null) { where += " and lower(u.college) = lower(?)"; args.add(college); }

        Integer total = jdbc.queryForObject("select count(*) from user_stats s join users u on u.id = s.user_id where " + where,
                Integer.class, args.toArray());
        args.add(limit);
        args.add(offset);
        var rows = jdbc.queryForList("""
                select rank() over (order by %1$s desc) as rank, u.username, u.display_name as "displayName",
                       u.avatar_url as "avatarUrl", u.college, %1$s as value, s.total_solved as "totalSolved",
                       exists(select 1 from platform_accounts pa where pa.user_id = u.id and pa.verified_at is not null) as verified
                from user_stats s join users u on u.id = s.user_id
                where %2$s order by %1$s desc, u.id limit ? offset ?""".formatted(col, where), args.toArray());
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("metric", metric);
        out.put("scope", college == null ? "global" : "college");
        out.put("total", total);
        out.put("offset", offset);
        out.put("entries", rows);
        out.put("nextOffset", offset + rows.size() < (total == null ? 0 : total) ? offset + rows.size() : null);
        return out;
    }

    @GetMapping("/v1/leaderboard/me")
    public Map<String, Object> me(@RequestParam(defaultValue = "score") String metric,
                                  @RequestParam(defaultValue = "global") String scope) {
        String col = column(metric);
        long userId = CurrentUser.id();
        String college = collegeFilter(scope);
        List<Object> args = new ArrayList<>();
        String filter = "";
        if (college != null) {
            filter = " and lower(u.college) = lower(?)";
            args.add(college);
        }
        args.add(userId);
        var rows = jdbc.queryForList("""
                with ranked as (
                  select s.user_id, rank() over (order by %1$s desc) as rank, %1$s as value
                  from user_stats s join users u on u.id = s.user_id
                  where %1$s is not null and %1$s > 0 %2$s)
                select rank, value, (select count(*) from ranked) as total from ranked where user_id = ?""".formatted(col, filter), args.toArray());
        if (rows.isEmpty()) return Map.of("ranked", false);
        Map<String, Object> m = new LinkedHashMap<>(rows.get(0));
        m.put("ranked", true);
        return m;
    }

    private String collegeFilter(String scope) {
        if (!"college".equalsIgnoreCase(scope)) return null;
        Long id = CurrentUser.optionalId().orElse(null);
        if (id == null) return null;
        var list = jdbc.queryForList("select college from users where id = ?", String.class, id);
        return list.isEmpty() || list.get(0) == null || list.get(0).isBlank() ? null : list.get(0);
    }

    private static String column(String metric) {
        String c = METRICS.get(metric.toLowerCase(Locale.ROOT));
        if (c == null) throw new IllegalArgumentException("metric must be one of " + METRICS.keySet());
        return c;
    }
}
