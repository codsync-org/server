package app.codsync.admin;

import app.codsync.common.ApiException;
import app.codsync.config.AppProperties;
import app.codsync.config.JwtService;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.HttpStatus;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.*;

/**
 * Admin API exposing email/password authentication, registered users, linked platform accounts, and college summaries.
 * Protected by admin JWT from POST /api/admin/login (or X-Admin-Token matching ADMIN_TOKEN / CRON_TOKEN).
 */
@RestController
@RequestMapping({"/api/admin", "/v1/admin"})
public class AdminController {
    public record AdminLoginRequest(@NotBlank String email, @NotBlank String password) {}

    private final JdbcTemplate jdbc;
    private final AppProperties props;
    private final JwtService jwt;

    public AdminController(JdbcTemplate jdbc, AppProperties props, JwtService jwt) {
        this.jdbc = jdbc;
        this.props = props;
        this.jwt = jwt;
    }

    @PostMapping("/login")
    public Map<String, Object> login(@Valid @RequestBody AdminLoginRequest req) {
        String expectedEmail = props.admin() != null && props.admin().email() != null
                ? props.admin().email().trim().toLowerCase(Locale.ROOT)
                : "";
        String expectedPass = props.admin() != null && props.admin().password() != null
                ? props.admin().password()
                : "";
        if (expectedEmail.isEmpty() || expectedPass.isEmpty()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "admin_not_configured", "Admin credentials are not configured on the server");
        }

        String givenEmail = req.email().trim().toLowerCase(Locale.ROOT);
        boolean emailMatches = constantTimeEquals(expectedEmail, givenEmail);
        boolean passMatches = constantTimeEquals(expectedPass, req.password());
        if (!emailMatches || !passMatches) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_admin_credentials", "Invalid admin email or password");
        }

        String token = jwt.issueAdminToken(expectedEmail);
        return Map.of(
                "accessToken", token,
                "expiresIn", 8 * 3600L,
                "email", expectedEmail
        );
    }

    @GetMapping("/users")
    public Map<String, Object> users(@RequestHeader(value = "X-Admin-Token", required = false) String token,
                                     @RequestHeader(value = "Authorization", required = false) String authorization,
                                     @RequestParam(defaultValue = "") String q,
                                     @RequestParam(defaultValue = "all") String provider,
                                     @RequestParam(defaultValue = "all") String onboarding) {
        check(token, authorization);

        List<Map<String, Object>> userRows = jdbc.queryForList("""
                select u.id,
                       u.email,
                       u.avatar_url as "avatarUrl",
                       u.display_name as "displayName",
                       u.username,
                       u.college,
                       u.timezone,
                       u.onboarding_completed as "onboardingCompleted",
                       u.google_sub is not null as "hasGoogle",
                       u.apple_sub is not null as "hasApple",
                       u.created_at as "createdAt",
                       coalesce(us.total_solved, 0) as "totalSolved",
                       coalesce(us.easy_solved, 0) as "easySolved",
                       coalesce(us.medium_solved, 0) as "mediumSolved",
                       coalesce(us.hard_solved, 0) as "hardSolved",
                       coalesce(us.active_days, 0) as "activeDays",
                       coalesce(us.current_streak, 0) as "currentStreak",
                       coalesce(us.max_streak, 0) as "maxStreak",
                       coalesce(us.total_contests, 0) as "totalContests",
                       coalesce(us.score, 0) as score,
                       us.last_manual_sync as "lastManualSync",
                       (select count(*) from devices d where d.user_id = u.id) as "deviceCount"
                from users u
                left join user_stats us on us.user_id = u.id
                order by u.created_at desc, u.id desc
                """);

        List<Map<String, Object>> accountRows = jdbc.queryForList("""
                select pa.user_id as "userId",
                       pa.platform,
                       pa.handle,
                       pa.status,
                       pa.last_error as "lastError",
                       pa.last_synced_at as "lastSyncedAt",
                       pa.verified_at as "verifiedAt",
                       coalesce(ps.total_solved, 0) as "totalSolved",
                       ps.rating,
                       ps.max_rating as "maxRating",
                       ps.rank_title as "rankTitle",
                       coalesce(ps.contests_attended, 0) as "contestsAttended"
                from platform_accounts pa
                left join platform_stats ps on ps.account_id = pa.id
                order by pa.platform
                """);

        Map<Long, List<Map<String, Object>>> accountsByUser = new HashMap<>();
        int totalVerifiedAccounts = 0;
        int totalLinkedAccounts = accountRows.size();
        for (Map<String, Object> acc : accountRows) {
            long userId = ((Number) acc.get("userId")).longValue();
            boolean verified = acc.get("verifiedAt") != null;
            if (verified) totalVerifiedAccounts++;
            Map<String, Object> clean = new LinkedHashMap<>();
            clean.put("platform", acc.get("platform"));
            clean.put("handle", acc.get("handle"));
            clean.put("status", acc.get("status"));
            clean.put("lastError", acc.get("lastError"));
            clean.put("lastSyncedAt", iso(acc.get("lastSyncedAt")));
            clean.put("verified", verified);
            clean.put("verifiedAt", iso(acc.get("verifiedAt")));
            clean.put("totalSolved", ((Number) acc.get("totalSolved")).intValue());
            clean.put("rating", acc.get("rating"));
            clean.put("maxRating", acc.get("maxRating"));
            clean.put("rankTitle", acc.get("rankTitle"));
            clean.put("contestsAttended", ((Number) acc.get("contestsAttended")).intValue());
            accountsByUser.computeIfAbsent(userId, k -> new ArrayList<>()).add(clean);
        }

        String search = q.trim().toLowerCase(Locale.ROOT);
        String provFilter = provider.trim().toLowerCase(Locale.ROOT);
        String onbFilter = onboarding.trim().toLowerCase(Locale.ROOT);

        Instant sevenDaysAgo = Instant.now().minusSeconds(7L * 24 * 3600);
        int totalUsers = userRows.size();
        int newLast7Days = 0;
        int onboardedCount = 0;
        int googleCount = 0;
        int appleCount = 0;
        Set<String> colleges = new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        List<Map<String, Object>> filtered = new ArrayList<>();

        for (Map<String, Object> row : userRows) {
            long id = ((Number) row.get("id")).longValue();
            boolean hasGoogle = Boolean.TRUE.equals(row.get("hasGoogle"));
            boolean hasApple = Boolean.TRUE.equals(row.get("hasApple"));
            boolean doneOnboarding = Boolean.TRUE.equals(row.get("onboardingCompleted"));
            String college = str(row.get("college"));
            Instant createdAt = toInstant(row.get("createdAt"));

            if (createdAt != null && createdAt.isAfter(sevenDaysAgo)) newLast7Days++;
            if (doneOnboarding) onboardedCount++;
            if (hasGoogle) googleCount++;
            if (hasApple) appleCount++;
            if (college != null && !college.isBlank()) colleges.add(college.trim());

            if ("google".equals(provFilter) && !hasGoogle) continue;
            if ("apple".equals(provFilter) && !hasApple) continue;
            if ("completed".equals(onbFilter) && !doneOnboarding) continue;
            if ("pending".equals(onbFilter) && doneOnboarding) continue;

            List<Map<String, Object>> linked = accountsByUser.getOrDefault(id, List.of());
            if (!search.isEmpty() && !matchesSearch(row, linked, search)) continue;

            Map<String, Object> item = new LinkedHashMap<>();
            item.put("id", id);
            item.put("displayName", row.get("displayName"));
            item.put("username", row.get("username"));
            item.put("email", row.get("email"));
            item.put("avatarUrl", row.get("avatarUrl"));
            item.put("college", college);
            item.put("timezone", row.get("timezone"));
            item.put("onboardingCompleted", doneOnboarding);
            item.put("authProviders", providersList(hasGoogle, hasApple));
            item.put("createdAt", iso(row.get("createdAt")));
            item.put("lastManualSync", iso(row.get("lastManualSync")));
            item.put("deviceCount", ((Number) row.get("deviceCount")).intValue());
            item.put("score", ((Number) row.get("score")).doubleValue());
            item.put("totalSolved", ((Number) row.get("totalSolved")).intValue());
            item.put("easySolved", ((Number) row.get("easySolved")).intValue());
            item.put("mediumSolved", ((Number) row.get("mediumSolved")).intValue());
            item.put("hardSolved", ((Number) row.get("hardSolved")).intValue());
            item.put("activeDays", ((Number) row.get("activeDays")).intValue());
            item.put("currentStreak", ((Number) row.get("currentStreak")).intValue());
            item.put("maxStreak", ((Number) row.get("maxStreak")).intValue());
            item.put("totalContests", ((Number) row.get("totalContests")).intValue());
            item.put("verifiedAccounts", (int) linked.stream().filter(a -> Boolean.TRUE.equals(a.get("verified"))).count());
            item.put("platforms", linked);
            filtered.add(item);
        }

        Map<String, Object> summary = new LinkedHashMap<>();
        summary.put("totalUsers", totalUsers);
        summary.put("newLast7Days", newLast7Days);
        summary.put("onboardedUsers", onboardedCount);
        summary.put("googleUsers", googleCount);
        summary.put("appleUsers", appleCount);
        summary.put("collegesCount", colleges.size());
        summary.put("totalLinkedAccounts", totalLinkedAccounts);
        summary.put("totalVerifiedAccounts", totalVerifiedAccounts);

        return Map.of(
                "summary", summary,
                "users", filtered,
                "generatedAt", Instant.now().toString()
        );
    }

    private static boolean matchesSearch(Map<String, Object> row, List<Map<String, Object>> linked, String q) {
        if (contains(row.get("displayName"), q)
                || contains(row.get("username"), q)
                || contains(row.get("email"), q)
                || contains(row.get("college"), q)) {
            return true;
        }
        for (Map<String, Object> a : linked) {
            if (contains(a.get("handle"), q) || contains(a.get("platform"), q)) return true;
        }
        return false;
    }

    private static boolean contains(Object val, String q) {
        return val != null && val.toString().toLowerCase(Locale.ROOT).contains(q);
    }

    private static List<String> providersList(boolean google, boolean apple) {
        List<String> list = new ArrayList<>();
        if (google) list.add("GOOGLE");
        if (apple) list.add("APPLE");
        return list;
    }

    private static String str(Object o) { return o == null ? null : o.toString(); }

    private static Instant toInstant(Object o) {
        if (o instanceof Timestamp ts) return ts.toInstant();
        if (o instanceof Instant i) return i;
        return null;
    }

    private static String iso(Object o) {
        Instant i = toInstant(o);
        return i == null ? null : i.toString();
    }

    private void check(String token, String authorization) {
        String given = token;
        if ((given == null || given.isBlank()) && authorization != null) {
            String trimmed = authorization.trim();
            given = trimmed.regionMatches(true, 0, "Bearer ", 0, 7) ? trimmed.substring(7).trim() : trimmed;
        }
        if (given != null && !given.isBlank() && jwt.isValidAdminToken(given.trim())) {
            return;
        }

        String adminSecret = props.admin() == null || props.admin().token() == null ? "" : props.admin().token().trim();
        String cronSecret = props.cronToken() == null ? "" : props.cronToken().trim();
        String expected = !adminSecret.isEmpty() ? adminSecret : cronSecret;
        if (!expected.isEmpty() && given != null && constantTimeEquals(expected, given.trim())) {
            return;
        }
        throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_admin_token", "Invalid or expired admin session");
    }

    private static boolean constantTimeEquals(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }
}
