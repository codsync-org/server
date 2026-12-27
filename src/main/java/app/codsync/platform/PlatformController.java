package app.codsync.platform;

import app.codsync.auth.CurrentUser;
import app.codsync.common.ApiException;
import app.codsync.common.FetchException;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
public class PlatformController {
    public record LinkRequest(@NotBlank @Size(max = 80) String handle) {}

    private final PlatformAccountRepository accounts;
    private final SyncService sync;

    public PlatformController(PlatformAccountRepository accounts, SyncService sync) {
        this.accounts = accounts;
        this.sync = sync;
    }

    /** Supported platforms, for the app's "link a platform" screen. */
    @GetMapping("/v1/meta")
    public Map<String, Object> meta() {
        return Map.of("platforms", Arrays.stream(Platform.values())
                .map(p -> Map.of("id", p.name(), "label", p.label)).toList());
    }

    @GetMapping("/v1/me/platforms")
    public Map<String, Object> list() {
        long userId = CurrentUser.id();
        List<Map<String, Object>> out = new ArrayList<>();
        for (var a : accounts.forUser(userId)) out.add(toJson(a));
        Map<String, Object> res = new LinkedHashMap<>();
        res.put("accounts", out);
        res.put("syncing", sync.isSyncing(userId));
        java.time.Instant nextSyncAt = sync.nextSyncAt(userId);
        if (nextSyncAt != null) res.put("nextSyncAt", nextSyncAt);
        return res;
    }

    /** Link or change a handle. The handle is checked against the platform before it is saved. */
    @PutMapping("/v1/me/platforms/{platform}")
    public Map<String, Object> link(@PathVariable String platform, @Valid @RequestBody LinkRequest r) {
        long userId = CurrentUser.id();
        Platform p = Platform.parse(platform);
        String handle = r.handle().trim();
        if (!handle.matches("^[A-Za-z0-9_.\\-]{1,80}$")) throw ApiException.badRequest("bad_handle", "That handle has characters platforms do not allow");
        var stats = fetchOrFail(p, handle);
        var acc = accounts.upsert(userId, p, handle);
        accounts.saveStats(acc.id(), stats);
        sync.recompute(userId);
        return toJson(accounts.find(userId, p).orElseThrow());
    }

    @DeleteMapping("/v1/me/platforms/{platform}")
    public ResponseEntity<Void> unlink(@PathVariable String platform) {
        long userId = CurrentUser.id();
        accounts.delete(userId, Platform.parse(platform));
        sync.recompute(userId);
        return ResponseEntity.noContent().build();
    }

    /** Sync one platform now and wait for it (used by the per-profile refresh button). */
    @PostMapping("/v1/me/platforms/{platform}/sync")
    public Map<String, Object> syncOne(@PathVariable String platform) {
        long userId = CurrentUser.id();
        Platform p = Platform.parse(platform);
        var acc = accounts.find(userId, p).orElseThrow(() -> ApiException.notFound(p.label + " account"));
        if (acc.verifiedAt() == null) {
            throw ApiException.badRequest("not_verified", "Verify " + p.label + " first to sync stats");
        }
        if (acc.lastSyncedAt() != null && acc.lastSyncedAt().isAfter(java.time.Instant.now().minusSeconds(120))) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "sync_cooldown", p.label + " was synced less than 2 minutes ago");
        }
        sync.syncAccount(acc);
        sync.recompute(userId);
        return toJson(accounts.find(userId, p).orElseThrow());
    }

    @PostMapping("/v1/me/sync")
    public ResponseEntity<Map<String, Object>> syncNow() {
        long userId = CurrentUser.id();
        java.time.Instant nextSyncAt = sync.requestSync(userId);
        return ResponseEntity.accepted().body(Map.of("syncing", true, "nextSyncAt", nextSyncAt));
    }

    private static final String CODE_CHARS = "abcdefghjkmnpqrstuvwxyz23456789";
    private static final java.security.SecureRandom RANDOM = new java.security.SecureRandom();
    private static final java.time.Duration CODE_TTL = java.time.Duration.ofMinutes(30);

    /** Starts (or resumes) verification: returns a code to put in the public profile for a few minutes. */
    @PostMapping("/v1/me/platforms/{platform}/verification")
    public Map<String, Object> startVerification(@PathVariable String platform) {
        long userId = CurrentUser.id();
        Platform p = Platform.parse(platform);
        var acc = accounts.find(userId, p).orElseThrow(() -> ApiException.notFound(p.label + " account"));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("platform", p.name());
        m.put("handle", acc.handle());
        m.put("verified", acc.verifiedAt() != null);
        if (acc.verifiedAt() != null) return m;
        String code = acc.verifyCode();
        java.time.Instant expires = acc.verifyExpiresAt();
        if (code == null || !code.matches("^[a-z0-9]+$") || expires == null || expires.isBefore(java.time.Instant.now().plusSeconds(120))) {
            StringBuilder sb = new StringBuilder("cs");
            for (int i = 0; i < 6; i++) sb.append(CODE_CHARS.charAt(RANDOM.nextInt(CODE_CHARS.length())));
            code = sb.toString();
            expires = java.time.Instant.now().plus(CODE_TTL);
            accounts.setVerifyCode(acc.id(), code, expires);
        }
        m.put("code", code);
        m.put("expiresAt", expires);
        m.put("where", sync.fetcher(p).verifyWhere());
        m.put("profileUrl", p.profileUrl(acc.handle()));
        return m;
    }

    /** Looks for the code in the public profile and marks the account verified when it is there. */
    @PostMapping("/v1/me/platforms/{platform}/verification/check")
    public Map<String, Object> checkVerification(@PathVariable String platform) {
        long userId = CurrentUser.id();
        Platform p = Platform.parse(platform);
        var acc = accounts.find(userId, p).orElseThrow(() -> ApiException.notFound(p.label + " account"));
        if (acc.verifiedAt() != null) return toJson(acc);
        if (acc.verifyCode() == null) throw ApiException.badRequest("no_code", "Ask for a verification code first");
        if (acc.verifyExpiresAt() == null || acc.verifyExpiresAt().isBefore(java.time.Instant.now())) {
            throw new ApiException(HttpStatus.GONE, "code_expired", "This code has expired. Get a new one and try again.");
        }
        String text;
        try {
            text = sync.fetcher(p).profileText(acc.handle());
        } catch (FetchException.NotFound e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "handle_not_found",
                    "No " + p.label + " profile found for " + acc.handle() + ". Check the username and make sure your account is not private.");
        } catch (FetchException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "platform_unreachable", p.label + " did not answer. Try again in a minute.");
        }
        if (text == null || !text.toLowerCase(java.util.Locale.ROOT).contains(acc.verifyCode().toLowerCase(java.util.Locale.ROOT))) {
            throw new ApiException(HttpStatus.CONFLICT, "code_not_found",
                    "We couldn't find " + acc.verifyCode() + " on your " + p.label + " profile yet. Saved changes can take a minute to show.");
        }
        accounts.markVerified(acc);
        if (accounts.statsRow(acc.id()) == null) {
            sync.syncAccount(acc);
        }
        sync.recompute(userId);
        return toJson(accounts.find(userId, p).orElseThrow());
    }

    private app.codsync.platform.fetch.PlatformStats fetchOrFail(Platform p, String handle) {
        try {
            return sync.fetcher(p).fetch(handle);
        } catch (FetchException.NotFound e) {
            throw new ApiException(HttpStatus.UNPROCESSABLE_ENTITY, "handle_not_found",
                    "No " + p.label + " profile found for " + handle + ". Check the username and make sure your account is not private.");
        } catch (FetchException e) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "platform_unreachable",
                    p.label + " did not answer. Try again in a minute.");
        }
    }

    private Map<String, Object> toJson(PlatformAccountRepository.Account a) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("platform", a.platform().name());
        m.put("label", a.platform().label);
        m.put("handle", a.handle());
        m.put("profileUrl", a.platform().profileUrl(a.handle()));
        m.put("status", a.status());
        m.put("lastError", a.lastError());
        m.put("lastSyncedAt", a.lastSyncedAt());
        m.put("verified", a.verifiedAt() != null);
        m.put("verifiedAt", a.verifiedAt());
        if (a.verifiedAt() != null) {
            Map<String, Object> s = accounts.statsRow(a.id());
            if (s != null) {
                m.put("totalSolved", s.get("total_solved"));
                m.put("rating", s.get("rating"));
                m.put("maxRating", s.get("max_rating"));
                m.put("rankTitle", s.get("rank_title"));
                m.put("contestsAttended", s.get("contests_attended"));
            }
        }
        return m;
    }
}
