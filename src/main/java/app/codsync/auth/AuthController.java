package app.codsync.auth;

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

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/google")
    public Map<String, Object> google(@Valid @RequestBody GoogleRequest r) {
        var s = auth.google(r.idToken(), r.timezone());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accessToken", s.tokens().accessToken());
        m.put("expiresIn", s.tokens().expiresIn());
        m.put("refreshToken", s.tokens().refreshToken());
        m.put("newUser", s.newUser());
        m.put("needsOnboarding", s.needsOnboarding());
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
