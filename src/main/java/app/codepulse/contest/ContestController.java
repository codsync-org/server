package app.codepulse.contest;

import app.codepulse.auth.CurrentUser;
import app.codepulse.common.ApiException;
import app.codepulse.platform.Platform;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.sql.Array;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.*;

@RestController
public class ContestController {
    public record SubscribeRequest(List<Integer> leadMinutes) {}

    private final JdbcTemplate jdbc;

    public ContestController(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    /** Contests in a time window (default: now - 1 day to now + 30 days), with the caller's subscription if signed in. */
    @GetMapping("/v1/contests")
    public Map<String, Object> list(@RequestParam(required = false) Instant from,
                                    @RequestParam(required = false) Instant to,
                                    @RequestParam(required = false) List<String> platform,
                                    @RequestParam(defaultValue = "false") boolean subscribed) {
        Instant f = from != null ? from : Instant.now().minus(1, ChronoUnit.DAYS);
        Instant t = to != null ? to : Instant.now().plus(30, ChronoUnit.DAYS);
        if (Duration.between(f, t).toDays() > 120) throw ApiException.badRequest("range_too_large", "Ask for 120 days or less");
        long userId = CurrentUser.optionalId().orElse(-1L);

        List<Object> args = new ArrayList<>(List.of(userId, Timestamp.from(t), Timestamp.from(f)));
        StringBuilder where = new StringBuilder("c.start_at < ? and c.end_at > ?");
        if (platform != null && !platform.isEmpty()) {
            List<String> ps = platform.stream().map(p -> Platform.parse(p).name()).toList();
            where.append(" and c.platform in (").append(String.join(",", Collections.nCopies(ps.size(), "?"))).append(")");
            args.addAll(ps);
        }
        if (subscribed) where.append(" and (s.user_id is not null or c.platform = any(ns.auto_platforms))");

        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query("""
                select c.*, s.lead_minutes, ns.auto_platforms, ns.default_lead_minutes,
                       (select count(*) from contest_subscriptions x where x.contest_id = c.id) as subscribers
                from contests c
                left join contest_subscriptions s on s.contest_id = c.id and s.user_id = ?
                left join notification_settings ns on ns.user_id = %d
                where %s order by c.start_at""".formatted(userId, where), rs -> {
            rows.add(toJson(rs));
        }, args.toArray());
        return Map.of("from", f, "to", t, "contests", rows);
    }

    @GetMapping("/v1/contests/{id}")
    public Map<String, Object> get(@PathVariable long id) {
        long userId = CurrentUser.optionalId().orElse(-1L);
        List<Map<String, Object>> rows = new ArrayList<>();
        jdbc.query("""
                select c.*, s.lead_minutes, ns.auto_platforms, ns.default_lead_minutes,
                       (select count(*) from contest_subscriptions x where x.contest_id = c.id) as subscribers
                from contests c
                left join contest_subscriptions s on s.contest_id = c.id and s.user_id = ?
                left join notification_settings ns on ns.user_id = ?
                where c.id = ?""", rs -> { rows.add(toJson(rs)); }, userId, userId, id);
        if (rows.isEmpty()) throw ApiException.notFound("Contest");
        return rows.get(0);
    }

    @PutMapping("/v1/contests/{id}/subscription")
    public Map<String, Object> subscribe(@PathVariable long id, @RequestBody(required = false) SubscribeRequest r) {
        long userId = CurrentUser.id();
        List<Integer> leads = r == null || r.leadMinutes() == null || r.leadMinutes().isEmpty()
                ? defaultLeads(userId) : r.leadMinutes();
        if (leads.stream().anyMatch(m -> m < 1 || m > 7 * 24 * 60)) {
            throw ApiException.badRequest("bad_lead", "Reminder times must be between 1 minute and 7 days");
        }
        Integer exists = jdbc.queryForObject("select count(*) from contests where id = ?", Integer.class, id);
        if (exists == null || exists == 0) throw ApiException.notFound("Contest");
        jdbc.update("""
                insert into contest_subscriptions(user_id, contest_id, lead_minutes) values (?, ?, ?::int[])
                on conflict (user_id, contest_id) do update set lead_minutes = excluded.lead_minutes""",
                userId, id, toPgArray(leads));
        return get(id);
    }

    @DeleteMapping("/v1/contests/{id}/subscription")
    public ResponseEntity<Void> unsubscribe(@PathVariable long id) {
        jdbc.update("delete from contest_subscriptions where user_id = ? and contest_id = ?", CurrentUser.id(), id);
        return ResponseEntity.noContent().build();
    }

    private List<Integer> defaultLeads(long userId) {
        var list = jdbc.query("select default_lead_minutes from notification_settings where user_id = ?",
                (rs, i) -> Arrays.asList((Integer[]) rs.getArray(1).getArray()), userId);
        return list.isEmpty() ? List.of(60, 10) : list.get(0);
    }

    static String toPgArray(List<Integer> xs) {
        return "{" + String.join(",", xs.stream().distinct().sorted(Comparator.reverseOrder()).map(String::valueOf).toList()) + "}";
    }

    private static Map<String, Object> toJson(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> m = new LinkedHashMap<>();
        String platform = rs.getString("platform");
        m.put("id", rs.getLong("id"));
        m.put("platform", platform);
        m.put("name", rs.getString("name"));
        m.put("url", rs.getString("url"));
        m.put("startAt", rs.getTimestamp("start_at").toInstant());
        m.put("endAt", rs.getTimestamp("end_at").toInstant());
        m.put("durationMinutes", Duration.between(rs.getTimestamp("start_at").toInstant(), rs.getTimestamp("end_at").toInstant()).toMinutes());
        m.put("subscribers", rs.getInt("subscribers"));
        Array leads = rs.getArray("lead_minutes");
        Array auto = rs.getArray("auto_platforms");
        boolean autoOn = auto != null && Arrays.asList((Object[]) auto.getArray()).contains(platform);
        if (leads != null) {
            m.put("reminder", Map.of("source", "manual", "leadMinutes", Arrays.asList((Integer[]) leads.getArray())));
        } else if (autoOn) {
            Array d = rs.getArray("default_lead_minutes");
            m.put("reminder", Map.of("source", "auto", "leadMinutes", d == null ? List.of() : Arrays.asList((Integer[]) d.getArray())));
        }
        return m;
    }
}
