package app.codepulse.notify;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.util.*;

/**
 * Every minute: find reminders whose time has come for contests that have not started, claim them in
 * reminder_log (so no reminder goes twice, even with two server instances) and push them.
 * Reminders come from manual subscriptions and from "remind me for every contest on platform X".
 * If the server was asleep, a late reminder still goes as long as the contest has not started.
 */
@Service
public class ReminderScheduler {
    private static final Logger log = LoggerFactory.getLogger(ReminderScheduler.class);

    private static final String DUE = """
            with wanted as (
              select s.user_id, s.contest_id, unnest(s.lead_minutes) as lead
              from contest_subscriptions s
              union
              select ns.user_id, c.id, unnest(ns.default_lead_minutes)
              from notification_settings ns
              join contests c on c.platform = any(ns.auto_platforms)
              where not exists (select 1 from contest_subscriptions x where x.user_id = ns.user_id and x.contest_id = c.id)
            )
            select w.user_id, w.contest_id, w.lead, c.name, c.platform, c.url, c.start_at
            from wanted w
            join contests c on c.id = w.contest_id
            join notification_settings ns on ns.user_id = w.user_id and ns.enabled
            where c.start_at > now()
              and c.start_at - make_interval(mins => w.lead) <= now()
              and not exists (select 1 from reminder_log r
                              where r.user_id = w.user_id and r.contest_id = w.contest_id and r.lead_minutes = w.lead)
            """;

    private final JdbcTemplate jdbc;
    private final ExpoPushClient push;

    public ReminderScheduler(JdbcTemplate jdbc, ExpoPushClient push) {
        this.jdbc = jdbc;
        this.push = push;
    }

    @Scheduled(fixedDelayString = "${app.reminders.poll-ms}", initialDelay = 30_000)
    public void tick() {
        try {
            int n = runOnce();
            if (n > 0) log.info("Sent {} contest reminders", n);
        } catch (Exception e) {
            log.warn("Reminder run failed: {}", e.toString());
        }
    }

    @Transactional
    public int runOnce() {
        record Due(long userId, long contestId, int lead, String name, String platform, String url, Instant start) {}
        List<Due> due = jdbc.query(DUE, (rs, i) -> new Due(rs.getLong("user_id"), rs.getLong("contest_id"), rs.getInt("lead"),
                rs.getString("name"), rs.getString("platform"), rs.getString("url"), rs.getTimestamp("start_at").toInstant()));
        if (due.isEmpty()) return 0;

        // One push per user and contest, even when several reminder times are due at once.
        Map<String, Due> latest = new LinkedHashMap<>();
        for (Due d : due) {
            int claimed = jdbc.update("insert into reminder_log(user_id, contest_id, lead_minutes) values (?, ?, ?) on conflict do nothing",
                    d.userId(), d.contestId(), d.lead());
            if (claimed == 0) continue;
            latest.merge(d.userId() + ":" + d.contestId(), d, (a, b) -> a.lead() <= b.lead() ? a : b);
        }

        List<ExpoPushClient.Message> messages = new ArrayList<>();
        for (Due d : latest.values()) {
            long mins = Math.max(1, Duration.between(Instant.now(), d.start()).toMinutes());
            String when = mins >= 120 ? "in " + (mins / 60) + " hours" : mins >= 60 ? "in 1 hour" : "in " + mins + " min";
            Map<String, Object> data = Map.of("type", "contest_reminder", "contestId", d.contestId(), "url", d.url(),
                    "platform", d.platform());
            for (String token : push.tokensFor(d.userId())) {
                messages.add(new ExpoPushClient.Message(token, d.name() + " starts " + when,
                        label(d.platform()) + " · tap to open the contest", data));
            }
        }
        return push.send(messages);
    }

    private static String label(String platform) {
        return switch (platform) {
            case "LEETCODE" -> "LeetCode";
            case "CODEFORCES" -> "Codeforces";
            case "CODECHEF" -> "CodeChef";
            case "ATCODER" -> "AtCoder";
            default -> platform;
        };
    }
}
