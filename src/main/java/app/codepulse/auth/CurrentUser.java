package app.codepulse.auth;

import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import app.codepulse.common.ApiException;

import java.util.Optional;

public final class CurrentUser {
    private CurrentUser() {}

    public static long id() {
        return optionalId().orElseThrow(() -> new ApiException(HttpStatus.UNAUTHORIZED, "unauthorized", "Sign in first"));
    }

    public static Optional<Long> optionalId() {
        Authentication a = SecurityContextHolder.getContext().getAuthentication();
        if (a != null && a.getPrincipal() instanceof Long id) return Optional.of(id);
        return Optional.empty();
    }
}
