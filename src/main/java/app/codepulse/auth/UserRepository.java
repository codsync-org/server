package app.codepulse.auth;

import org.springframework.dao.EmptyResultDataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Repository;

import java.time.Instant;
import java.util.Optional;

@Repository
public class UserRepository {
    public record User(long id, String googleSub, String email, String avatarUrl, String displayName, String username,
                       String college, String timezone, boolean guest, Instant createdAt) {}

    private static final RowMapper<User> MAPPER = (rs, i) -> new User(
            rs.getLong("id"), rs.getString("google_sub"), rs.getString("email"), rs.getString("avatar_url"),
            rs.getString("display_name"), rs.getString("username"), rs.getString("college"), rs.getString("timezone"),
            rs.getBoolean("is_guest"), rs.getTimestamp("created_at").toInstant());

    private final JdbcTemplate jdbc;

    public UserRepository(JdbcTemplate jdbc) { this.jdbc = jdbc; }

    public long create(String googleSub, String email, String avatarUrl, String displayName, String username, String timezone) {
        Long id = jdbc.queryForObject("""
                insert into users(google_sub, email, avatar_url, display_name, username, timezone)
                values (?, ?, ?, ?, ?, coalesce(?, 'Asia/Kolkata')) returning id""",
                Long.class, googleSub, email, avatarUrl, displayName, username, timezone);
        jdbc.update("insert into user_stats(user_id) values (?)", id);
        jdbc.update("insert into notification_settings(user_id) values (?)", id);
        return id;
    }

    public long createGuest(String displayName, String username, String timezone) {
        Long id = jdbc.queryForObject("""
                insert into users(display_name, username, timezone, is_guest)
                values (?, ?, coalesce(?, 'Asia/Kolkata'), true) returning id""",
                Long.class, displayName, username, timezone);
        jdbc.update("insert into user_stats(user_id) values (?)", id);
        jdbc.update("insert into notification_settings(user_id) values (?)", id);
        return id;
    }

    /** Turns a guest into a Google account. Returns false when the row was not a guest. */
    public boolean linkGoogle(long id, String googleSub, String email, String avatarUrl, String displayName) {
        return jdbc.update("""
                update users set google_sub = ?, email = ?, avatar_url = coalesce(?, avatar_url),
                display_name = case when display_name like 'Guest %' and ? is not null then ? else display_name end,
                is_guest = false where id = ? and is_guest""",
                googleSub, email, avatarUrl, displayName, displayName, id) == 1;
    }

    public Optional<User> findByGoogleSub(String sub) {
        return one("select * from users where google_sub = ?", sub);
    }

    public Optional<User> findById(long id) {
        return one("select * from users where id = ?", id);
    }

    public Optional<User> findByUsername(String username) {
        return one("select * from users where lower(username) = lower(?)", username);
    }

    public boolean usernameTaken(String username) {
        Integer n = jdbc.queryForObject("select count(*) from users where lower(username) = lower(?)", Integer.class, username);
        return n != null && n > 0;
    }

    public void refreshGoogleProfile(long id, String email, String avatarUrl) {
        jdbc.update("update users set email = ?, avatar_url = coalesce(?, avatar_url) where id = ?", email, avatarUrl, id);
    }

    public void updateProfile(long id, String displayName, String username, String college, String timezone) {
        jdbc.update("""
                update users set display_name = coalesce(?, display_name), username = coalesce(?, username),
                college = case when ? is null then college else nullif(?, '') end, timezone = coalesce(?, timezone) where id = ?""",
                displayName, username, college, college, timezone, id);
    }

    public void delete(long id) {
        jdbc.update("delete from users where id = ?", id);
    }

    private Optional<User> one(String sql, Object... args) {
        try {
            return Optional.ofNullable(jdbc.queryForObject(sql, MAPPER, args));
        } catch (EmptyResultDataAccessException e) {
            return Optional.empty();
        }
    }
}
