package app.codsync.auth;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.LinkedHashMap;
import java.util.Map;

@RestController
public class AuthController {
    public record GoogleRequest(@NotBlank String idToken, String timezone) {}
    public record AppleRequest(@NotBlank String identityToken, @NotBlank String nonce, String fullName, String email, String timezone) {}
    public record RefreshRequest(@NotBlank String refreshToken) {}

    private final AuthService auth;

    public AuthController(AuthService auth) {
        this.auth = auth;
    }

    @PostMapping("/v1/auth/google")
    public Map<String, Object> google(@Valid @RequestBody GoogleRequest r) {
        return signInResponse(auth.google(r.idToken(), r.timezone()));
    }

    @PostMapping({"/api/auth/apple", "/v1/auth/apple"})
    public Map<String, Object> apple(@Valid @RequestBody AppleRequest r) {
        return signInResponse(auth.apple(r.identityToken(), r.nonce(), r.fullName(), r.email(), r.timezone()));
    }

    @PostMapping("/v1/auth/refresh")
    public AuthService.Tokens refresh(@Valid @RequestBody RefreshRequest r) {
        return auth.refresh(r.refreshToken());
    }

    @PostMapping("/v1/auth/logout")
    public ResponseEntity<Void> logout(@Valid @RequestBody RefreshRequest r) {
        auth.logout(r.refreshToken());
        return ResponseEntity.noContent().build();
    }

    private static Map<String, Object> signInResponse(AuthService.SignIn s) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("accessToken", s.tokens().accessToken());
        m.put("expiresIn", s.tokens().expiresIn());
        m.put("refreshToken", s.tokens().refreshToken());
        m.put("newUser", s.newUser());
        m.put("needsOnboarding", s.needsOnboarding());
        return m;
    }
}
