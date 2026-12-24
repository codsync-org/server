package app.codepulse.platform;

import app.codepulse.platform.fetch.PlatformStats;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;
import org.springframework.transaction.annotation.Transactional;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Optional;

@Repository
public class PlatformAccountRepository {
    public record Account(long id, long userId, Platform platform, String handle, String status,
                          String lastError, Instant lastSyncedAt, Instant verifiedAt, String verifyCode, Instant verifyExpiresAt) {}

    private static final RowMapper<Account> MAPPER = (rs, i) -> new Account(
            rs.getLong("id"), rs.getLong("user_id"), Platform.valueOf(rs.getString("platform")),
            rs.getString("handle"), rs.getString("status"), rs.getString("last_error"),
            ts(rs.getTimestamp("last_synced_at")), ts(rs.getTimestamp("verified_at")),
            rs.getString("verify_code"), ts(rs.getTimestamp("verify_expires_at")));

    private static Instant ts(Timestamp t) { return t == null ? null : t.toInstant(); }

    private final JdbcTemplate jdbc;

    public PlatformAccountRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public List<Account> forUser(long userId) {
        return jdbc.query("select * from platform_accounts where user_id = ? order by platform", MAPPER, userId);
    }

    public Optional<Account> find(long userId, Platform p) {
        return jdbc.query("select * from platform_accounts where user_id = ? and platform = ?", MAPPER, userId, p.name())
                .stream().findFirst();
    }

    public List<Long> usersWithAccounts() {
        return jdbc.queryForList("select distinct user_id from platform_accounts order by user_id", Long.class);
    }

    /** Linking a new handle replaces the old one and clears its data. */
    @Transactional
    public Account upsert(long userId, Platform p, String handle) {
        jdbc.update("delete from platform_accounts where user_id = ? and platform = ? and lower(handle) <> lower(?)",
                userId, p.name(), handle);
        jdbc.update("""
                insert into platform_accounts(user_id, platform, handle) values (?, ?, ?)
                on conflict (user_id, platform) do update set handle = excluded.handle""", userId, p.name(), handle);
        return find(userId, p).orElseThrow();
    }

    public void setVerifyCode(long accountId, String code, Instant expiresAt) {
        jdbc.update("update platform_accounts set verify_code = ?, verify_expires_at = ? where id = ?",
                code, Timestamp.from(expiresAt), accountId);
    }

    /** Marks the handle verified for this account and takes the mark off anyone else holding the same handle. */
    @Transactional
    public void markVerified(Account a) {
        jdbc.update("""
                update platform_accounts set verified_at = null
                where platform = ? and lower(handle) = lower(?) and id <> ?""", a.platform().name(), a.handle(), a.id());
        jdbc.update("update platform_accounts set verified_at = now(), verify_code = null, verify_expires_at = null where id = ?", a.id());
    }

    public void delete(long userId, Platform p) {
        jdbc.update("delete from platform_accounts where user_id = ? and platform = ?", userId, p.name());
    }

    public void markError(long accountId, String error) {
        jdbc.update("update platform_accounts set status = 'ERROR', last_error = ?, last_synced_at = now() where id = ?",
                error.length() > 300 ? error.substring(0, 300) : error, accountId);
    }

    @Transactional
    public void saveStats(long accountId, PlatformStats s) {
        jdbc.update("""
                insert into platform_stats(account_id, total_solved, easy_solved, medium_solved, hard_solved,
                    rating, max_rating, rank_title, contests_attended, updated_at)
                values (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                on conflict (account_id) do update set total_solved = excluded.total_solved,
                    easy_solved = excluded.easy_solved, medium_solved = excluded.medium_solved,
                    hard_solved = excluded.hard_solved, rating = excluded.rating, max_rating = excluded.max_rating,
                    rank_title = excluded.rank_title, contests_attended = excluded.contests_attended, updated_at = now()""",
                accountId, s.totalSolved(), s.easySolved(), s.mediumSolved(), s.hardSolved(), s.rating(),
                s.maxRating(), s.rankTitle(), s.contestsAttended());

        // Platforms return a window of recent activity; keep older days we already have.
        if (!s.dailySubmissions().isEmpty()) {
            jdbc.batchUpdate("""
                    insert into daily_activity(account_id, day, submissions) values (?, ?, ?)
                    on conflict (account_id, day) do update set submissions = excluded.submissions""",
                    s.dailySubmissions().entrySet().stream()
                            .map(e -> new Object[]{accountId, Date.valueOf(e.getKey()), e.getValue()}).toList());
        }

        jdbc.update("delete from rating_history where account_id = ?", accountId);
        jdbc.batchUpdate("""
                insert into rating_history(account_id, contest_name, contest_at, rating, contest_rank)
                values (?, ?, ?, ?, ?) on conflict do nothing""",
                s.ratingHistory().stream().map(r -> new Object[]{accountId, truncate(r.contestName(), 200),
                        Timestamp.from(r.at()), r.rating(), r.rank()}).toList());

        jdbc.update("delete from topic_stats where account_id = ?", accountId);
        jdbc.batchUpdate("insert into topic_stats(account_id, topic, solved) values (?, ?, ?) on conflict do nothing",
                s.topics().entrySet().stream().filter(e -> e.getValue() > 0)
                        .map(e -> new Object[]{accountId, truncate(e.getKey(), 80), e.getValue()}).toList());

        jdbc.update("update platform_accounts set status = 'OK', last_error = null, last_synced_at = now() where id = ?", accountId);
    }

    public Map<String, Object> statsRow(long accountId) {
        var rows = jdbc.queryForList("select * from platform_stats where account_id = ?", accountId);
        return rows.isEmpty() ? null : rows.get(0);
    }

    private static String truncate(String s, int n) {
        return s == null ? "" : s.length() > n ? s.substring(0, n) : s;
    }
}
