package app.codepulse.auth;

import app.codepulse.common.ApiException;
import app.codepulse.config.AppProperties;
import app.codepulse.config.JwtService;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
public class AuthService {
    public record Tokens(String accessToken, long expiresIn, String refreshToken) {}
    public record SignIn(Tokens tokens, boolean newUser) {}

    private final UserRepository users;
    private final GoogleTokenVerifier google;
    private final JwtService jwt;
    private final JdbcTemplate jdbc;
    private final long refreshTtlDays;
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserRepository users, GoogleTokenVerifier google, JwtService jwt, JdbcTemplate jdbc, AppProperties props) {
        this.users = users;
        this.google = google;
        this.jwt = jwt;
        this.jdbc = jdbc;
        this.refreshTtlDays = props.jwt().refreshTtlDays();
    }

    /** Signs in with a Google ID token, creating the account on first sign-in. */
    @Transactional
    public SignIn google(String idToken, String timezone) {
        var g = google.verify(idToken);
        var existing = users.findByGoogleSub(g.sub());
        boolean isNew = existing.isEmpty();
        long id;
        if (isNew) {
            String name = g.name() == null || g.name().isBlank() ? g.email().split("@")[0] : g.name();
            id = users.create(g.sub(), g.email(), g.picture(), name, uniqueUsername(g.email()), validZone(timezone));
        } else {
            id = existing.get().id();
            users.refreshGoogleProfile(id, g.email(), g.picture());
        }
        return new SignIn(issue(id, UUID.randomUUID()), isNew);
    }

    /** Creates a guest account with a generated username, so every feature works without Google. */
    @Transactional
    public SignIn guest(String timezone) {
        String username;
        do { username = "guest" + (100000 + random.nextInt(900000)); } while (users.usernameTaken(username));
        long id = users.createGuest("Guest " + username.substring(5), username, validZone(timezone));
        return new SignIn(issue(id, UUID.randomUUID()), true);
    }

    /** Links a Google account to the signed-in guest, keeping all their data. */
    @Transactional
    public void linkGoogle(long userId, String idToken) {
        var g = google.verify(idToken);
        var owner = users.findByGoogleSub(g.sub());
        if (owner.isPresent()) {
            if (owner.get().id() == userId) return;
            throw new ApiException(HttpStatus.CONFLICT, "google_account_in_use",
                    "This Google account already has a CodePulse profile. Sign out and sign in with Google instead.");
        }
        if (!users.linkGoogle(userId, g.sub(), g.email(), g.picture(), g.name())) {
            throw new ApiException(HttpStatus.CONFLICT, "already_linked", "This profile is already linked to Google");
        }
    }

    private String uniqueUsername(String email) {
        String base = email.split("@")[0].replaceAll("[^A-Za-z0-9_.]", "").toLowerCase();
        if (base.length() < 3) base = "coder" + base;
        if (base.length() > 24) base = base.substring(0, 24);
        String candidate = base;
        while (users.usernameTaken(candidate)) candidate = base + (1000 + random.nextInt(9000));
        return candidate;
    }

    private static String validZone(String tz) {
        try { return tz == null ? null : java.time.ZoneId.of(tz).getId(); } catch (Exception e) { return null; }
    }

    /** Rotates the refresh token. Re-use of an already rotated token revokes the whole session family. */
    @Transactional
    public Tokens refresh(String refreshToken) {
        String hash = sha256(refreshToken);
        List<Map<String, Object>> rows = jdbc.queryForList(
                "select id, user_id, family_id, expires_at, revoked_at from refresh_tokens where token_hash = ? for update", hash);
        if (rows.isEmpty()) throw invalid();
        Map<String, Object> row = rows.get(0);
        UUID family = (UUID) row.get("family_id");
        if (row.get("revoked_at") != null) {
            jdbc.update("update refresh_tokens set revoked_at = now() where family_id = ? and revoked_at is null", family);
            throw invalid();
        }
        if (((Timestamp) row.get("expires_at")).toInstant().isBefore(Instant.now())) throw invalid();
        jdbc.update("update refresh_tokens set revoked_at = now() where id = ?", row.get("id"));
        return issue(((Number) row.get("user_id")).longValue(), family);
    }

    public void logout(String refreshToken) {
        jdbc.update("update refresh_tokens set revoked_at = now() where token_hash = ? and revoked_at is null", sha256(refreshToken));
    }

    private Tokens issue(long userId, UUID family) {
        byte[] bytes = new byte[32];
        random.nextBytes(bytes);
        String refresh = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        jdbc.update("insert into refresh_tokens(user_id, token_hash, family_id, expires_at) values (?, ?, ?, ?)",
                userId, sha256(refresh), family, Timestamp.from(Instant.now().plus(refreshTtlDays, ChronoUnit.DAYS)));
        return new Tokens(jwt.issueAccessToken(userId), jwt.accessTtlSeconds(), refresh);
    }

    private static ApiException invalid() {
        return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_refresh_token", "Session expired, sign in again");
    }

    static String sha256(String s) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
