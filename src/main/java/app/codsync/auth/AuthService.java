package app.codsync.auth;

import app.codsync.common.ApiException;
import app.codsync.config.AppProperties;
import app.codsync.config.JwtService;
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
    public record SignIn(Tokens tokens, boolean newUser, boolean needsOnboarding) {}

    private final UserRepository users;
    private final GoogleTokenVerifier google;
    private final AppleTokenVerifier apple;
    private final JwtService jwt;
    private final JdbcTemplate jdbc;
    private final long refreshTtlDays;
    private final SecureRandom random = new SecureRandom();

    public AuthService(UserRepository users, GoogleTokenVerifier google, AppleTokenVerifier apple, JwtService jwt,
                       JdbcTemplate jdbc, AppProperties props) {
        this.users = users;
        this.google = google;
        this.apple = apple;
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
        boolean needsOnboarding;
        if (isNew) {
            String name = g.name() == null || g.name().isBlank() ? g.email().split("@")[0] : g.name();
            id = users.create(g.sub(), g.email(), g.picture(), name, uniqueUsername(g.email()), validZone(timezone));
            needsOnboarding = true;
        } else {
            id = existing.get().id();
            needsOnboarding = !existing.get().onboardingCompleted();
            users.refreshGoogleProfile(id, g.email(), g.picture());
        }
        return new SignIn(issue(id, UUID.randomUUID()), isNew, needsOnboarding);
    }

    /** Signs in with a Sign in with Apple identity token, creating or linking the user safely. */
    @Transactional
    public SignIn apple(String identityToken, String nonce, String fullName, String email, String timezone) {
        var a = apple.verify(identityToken, nonce);
        String resolvedEmail = firstNonBlank(a.email(), trimToNull(email));
        var existing = users.findByAppleSub(a.sub());
        if (existing.isEmpty() && a.email() != null && a.emailVerified()) {
            existing = users.findByEmailIgnoreCase(a.email());
            existing.ifPresent(u -> users.linkAppleSub(u.id(), a.sub()));
        }

        boolean isNew = existing.isEmpty();
        long id;
        boolean needsOnboarding;
        if (isNew) {
            String displayName = firstNonBlank(trimToNull(fullName), localPart(resolvedEmail), "CodSync User");
            String seed = resolvedEmail != null ? resolvedEmail : "apple_" + a.sub().replaceAll("[^A-Za-z0-9]", "");
            id = users.createWithApple(a.sub(), resolvedEmail, displayName, uniqueUsername(seed), validZone(timezone));
            needsOnboarding = true;
        } else {
            id = existing.get().id();
            needsOnboarding = !existing.get().onboardingCompleted();
            users.refreshAppleProfile(id, resolvedEmail);
        }
        return new SignIn(issue(id, UUID.randomUUID()), isNew, needsOnboarding);
    }

    private String uniqueUsername(String emailOrSeed) {
        String raw = emailOrSeed.contains("@") ? emailOrSeed.split("@")[0] : emailOrSeed;
        String base = raw.replaceAll("[^A-Za-z0-9_.]", "").toLowerCase();
        if (base.length() < 3) base = "coder" + base;
        if (base.length() > 24) base = base.substring(0, 24);
        String candidate = base;
        while (users.usernameTaken(candidate)) candidate = base + (1000 + random.nextInt(9000));
        return candidate;
    }

    private static String trimToNull(String s) {
        if (s == null) return null;
        String t = s.trim();
        return t.isEmpty() ? null : t;
    }

    private static String firstNonBlank(String... values) {
        for (String v : values) {
            if (v != null && !v.isBlank()) return v;
        }
        return null;
    }

    private static String localPart(String email) {
        if (email == null || !email.contains("@")) return null;
        String part = email.substring(0, email.indexOf('@')).trim();
        return part.isEmpty() ? null : part;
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
