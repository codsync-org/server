package app.codepulse.platform;

import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Map;
import java.util.TreeSet;

/** Rolls per-platform numbers up into user_stats, which the dashboard summary and leaderboard read. */
@Service
public class StatsAggregator {
    private final JdbcTemplate jdbc;

    public StatsAggregator(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public void recompute(long userId) {
        Map<String, Object> t = jdbc.queryForMap("""
                select coalesce(sum(s.total_solved),0) total, coalesce(sum(s.easy_solved),0) easy,
                       coalesce(sum(s.medium_solved),0) medium, coalesce(sum(s.hard_solved),0) hard,
                       coalesce(sum(s.contests_attended),0) contests,
                       max(case when a.platform='LEETCODE' then s.rating end) lc,
                       max(case when a.platform='CODEFORCES' then s.rating end) cf,
                       max(case when a.platform='CODECHEF' then s.rating end) cc,
                       max(case when a.platform='ATCODER' then s.rating end) ac
                from platform_accounts a join platform_stats s on s.account_id = a.id
                where a.user_id = ? and a.verified_at is not null""", userId);

        String tz = jdbc.queryForObject("select timezone from users where id = ?", String.class, userId);
        TreeSet<LocalDate> days = new TreeSet<>(jdbc.queryForList("""
                select distinct d.day from daily_activity d join platform_accounts a on a.id = d.account_id
                where a.user_id = ? and a.verified_at is not null and d.submissions > 0""", LocalDate.class, userId));
        Streaks.Result streak = Streaks.compute(days, LocalDate.now(ZoneId.of(tz)));

        int total = num(t.get("total")), easy = num(t.get("easy")), medium = num(t.get("medium")), hard = num(t.get("hard"));
        Integer lc = nullableNum(t.get("lc")), cf = nullableNum(t.get("cf")), cc = nullableNum(t.get("cc")), ac = nullableNum(t.get("ac"));
        int other = Math.max(0, total - easy - medium - hard);
        double score = ScoreCalculator.score(easy, medium, hard, other, lc, cf, cc, ac, days.size(), streak.max());

        jdbc.update("""
                update user_stats set total_solved=?, easy_solved=?, medium_solved=?, hard_solved=?, active_days=?,
                    current_streak=?, max_streak=?, total_contests=?, leetcode_rating=?, codeforces_rating=?,
                    codechef_rating=?, atcoder_rating=?, score=?, updated_at=now() where user_id=?""",
                total, easy, medium, hard, days.size(), streak.current(), streak.max(), num(t.get("contests")),
                lc, cf, cc, ac, score, userId);
    }

    private static int num(Object o) { return o == null ? 0 : ((Number) o).intValue(); }
    private static Integer nullableNum(Object o) { return o == null ? null : ((Number) o).intValue(); }
}
