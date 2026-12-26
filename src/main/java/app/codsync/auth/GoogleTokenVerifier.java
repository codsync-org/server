package app.codsync.auth;

import app.codsync.common.ApiException;
import app.codsync.config.AppProperties;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/** Checks the ID token the app got from Google Sign-In: signature, expiry, issuer and audience. */
@Component
public class GoogleTokenVerifier {
    private static final Logger log = LoggerFactory.getLogger(GoogleTokenVerifier.class);
    public record GoogleUser(String sub, String email, String name, String picture) {}

    private final GoogleIdTokenVerifier verifier;
    private final boolean configured;

    public GoogleTokenVerifier(AppProperties props) {
        String ids = props.google().clientIds();
        List<String> audiences = ids == null ? List.of()
                : Arrays.stream(ids.split(",")).map(String::trim).filter(s -> !s.isEmpty()).toList();
        this.configured = !audiences.isEmpty();
        this.verifier = new GoogleIdTokenVerifier.Builder(new NetHttpTransport(), GsonFactory.getDefaultInstance())
                .setAudience(audiences)
                .build();
    }

    public GoogleUser verify(String idToken) {
        if (!configured) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "google_not_configured", "GOOGLE_CLIENT_IDS is not set on the server");
        }
        GoogleIdToken token;
        try {
            token = verifier.verify(idToken);
        } catch (Exception e) {
            log.warn("Google ID token verification failed: {}", e.getMessage());
            token = null;
        }
        if (token == null) {
            log.warn("Rejected Google ID token (audience mismatch, expired, or malformed)");
            throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_google_token", "Google sign-in could not be verified");
        }
        GoogleIdToken.Payload p = token.getPayload();
        if (!Boolean.TRUE.equals(p.getEmailVerified())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "email_not_verified", "Your Google email is not verified");
        }
        return new GoogleUser(p.getSubject(), p.getEmail(), (String) p.get("name"), (String) p.get("picture"));
    }
}
