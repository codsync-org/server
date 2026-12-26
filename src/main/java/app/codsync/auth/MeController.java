package app.codsync.auth;

import app.codsync.common.ApiException;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.validation.annotation.Validated;
import org.springframework.web.bind.annotation.*;

import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.Map;

@RestController
@RequestMapping("/v1/me")
public class MeController {
    public record UpdateMe(@Size(max = 80) String displayName,
                           @Pattern(regexp = "^[A-Za-z0-9_.]{3,30}$", message = "must be 3-30 letters, digits, dots or underscores") String username,
                           @Size(max = 160) String college,
                           String timezone) {}

    public record OnboardingRequest(@NotBlank @Size(max = 80) String displayName,
                                    @NotBlank @Size(max = 160) String college) {}

    private final UserRepository users;

    public MeController(UserRepository users) {
        this.users = users;
    }

    /** Completes initial profile setup (Name and College) after Google sign-in. */
    @PostMapping("/onboarding")
    public Map<String, Object> completeOnboarding(@Validated @RequestBody OnboardingRequest r) {
        String name = r.displayName().trim();
        String college = r.college().trim();
        if (name.isEmpty()) throw ApiException.badRequest("bad_display_name", "Name is required");
        if (college.isEmpty()) throw ApiException.badRequest("bad_college", "College name is required");
        users.completeOnboarding(CurrentUser.id(), name, college);
        return me();
    }

    @GetMapping
    public Map<String, Object> me() {
        var u = users.findById(CurrentUser.id()).orElseThrow(() -> ApiException.notFound("User"));
        return toJson(u);
    }

    @PatchMapping
    public Map<String, Object> update(@Validated @RequestBody UpdateMe r) {
        long id = CurrentUser.id();
        if (r.displayName() != null && r.displayName().isBlank()) {
            throw ApiException.badRequest("bad_display_name", "Display name cannot be blank");
        }
        if (r.timezone() != null) {
            try { ZoneId.of(r.timezone()); } catch (Exception e) { throw ApiException.badRequest("bad_timezone", "Unknown time zone"); }
        }
        if (r.username() != null) {
            var owner = users.findByUsername(r.username());
            if (owner.isPresent() && owner.get().id() != id) {
                throw new ApiException(HttpStatus.CONFLICT, "username_taken", "This username is taken");
            }
        }
        users.updateProfile(id, r.displayName() == null ? null : r.displayName().trim(),
                r.username(), r.college() == null ? null : r.college().trim(), r.timezone());
        return me();
    }

    @DeleteMapping
    public ResponseEntity<Void> delete() {
        users.delete(CurrentUser.id());
        return ResponseEntity.noContent().build();
    }

    static Map<String, Object> toJson(UserRepository.User u) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("id", u.id());
        m.put("email", u.email());
        m.put("guest", u.guest());
        m.put("avatarUrl", u.avatarUrl());
        m.put("displayName", u.displayName());
        m.put("username", u.username());
        m.put("college", u.college());
        m.put("timezone", u.timezone());
        m.put("onboardingCompleted", u.onboardingCompleted());
        m.put("createdAt", u.createdAt());
        return m;
    }
}
