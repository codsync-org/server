package app.codepulse.auth;

import app.codepulse.common.ApiException;
import app.codepulse.config.AppProperties;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdToken;
import com.google.api.client.googleapis.auth.oauth2.GoogleIdTokenVerifier;
import com.google.api.client.http.javanet.NetHttpTransport;
import com.google.api.client.json.gson.GsonFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Arrays;
import java.util.List;

/** Checks the ID token the app got from Google Sign-In: signature, expiry, issuer and audience. */
@Component
public class GoogleTokenVerifier {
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
            token = null;
        }
        if (token == null) throw new ApiException(HttpStatus.UNAUTHORIZED, "invalid_google_token", "Google sign-in could not be verified");
        GoogleIdToken.Payload p = token.getPayload();
        if (!Boolean.TRUE.equals(p.getEmailVerified())) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "email_not_verified", "Your Google email is not verified");
        }
        return new GoogleUser(p.getSubject(), p.getEmail(), (String) p.get("name"), (String) p.get("picture"));
    }
}
