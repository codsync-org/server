package app.codepulse.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/v1/auth")
public class AuthController {
    public record GoogleRequest(@NotBlank String idToken, String timezone) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}
    public record GuestRequest(String timezone) {}

    private final AuthService auth;
    private final GuestLimiter guestLimiter;

    public AuthController(AuthService auth, GuestLimiter guestLimiter) {
        this.auth = auth;
        this.guestLimiter = guestLimiter;
    }

    /** Continue without Google: creates a guest profile and returns its tokens. */
    @PostMapping("/guest")
    public Map<String, Object> guest(@RequestBody(required = false) GuestRequest r, jakarta.servlet.http.HttpServletRequest req) {
        guestLimiter.check(clientIp(req));
        var s = auth.guest(r == null ? null : r.timezone());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accessToken", s.tokens().accessToken());
        m.put("expiresIn", s.tokens().expiresIn());
        m.put("refreshToken", s.tokens().refreshToken());
        m.put("newUser", true);
        return m;
    }

    private static String clientIp(jakarta.servlet.http.HttpServletRequest req) {
        String fwd = req.getHeader("X-Forwarded-For");
        if (fwd != null && !fwd.isBlank()) return fwd.split(",")[0].trim();
        return req.getRemoteAddr();
    }

    @PostMapping("/google")
    public Map<String, Object> google(@Valid @RequestBody GoogleRequest r) {
        var s = auth.google(r.idToken(), r.timezone());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accessToken", s.tokens().accessToken());
        m.put("expiresIn", s.tokens().expiresIn());
        m.put("refreshToken", s.tokens().refreshToken());
        m.put("newUser", s.newUser());
        return m;
    }

    @PostMapping("/refresh")
    public AuthService.Tokens refresh(@Valid @RequestBody RefreshRequest r) {
        return auth.refresh(r.refreshToken());
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest r) {
        auth.logout(r.refreshToken());
        return ResponseEntity.noContent().build();
    }
}
