package app.codsync.auth;

import app.codsync.common.ApiException;
import app.codsync.common.Http;
import app.codsync.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.LocatorAdapter;
import io.jsonwebtoken.ProtectedHeader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.security.KeyFactory;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.security.spec.RSAPublicKeySpec;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Verifies Apple Identity Tokens issued by Sign in with Apple against Apple's live JWKS.
 * Validates RS256 signature, issuer, audience, expiry, and SHA-256 nonce hash.
 */
@Component
public class AppleTokenVerifier {
    private static final Logger log = LoggerFactory.getLogger(AppleTokenVerifier.class);
    static final String APPLE_ISSUER = "https://appleid.apple.com";
    static final String APPLE_JWKS_URL = "https://appleid.apple.com/auth/keys";
    private static final Duration CACHE_TTL = Duration.ofHours(6);
    private static final Duration REFRESH_COOLDOWN = Duration.ofSeconds(15);

    public record AppleUser(String sub, String email, boolean emailVerified) {}

    private final Http http;
    private final Set<String> allowedAudiences;
    private final Object jwksLock = new Object();
    private volatile Map<String, PublicKey> cachedKeys = Map.of();
    private volatile Instant cachedAt = Instant.EPOCH;
    private volatile Instant lastRefreshAttempt = Instant.EPOCH;

    public AppleTokenVerifier(AppProperties props, Http http) {
        this.http = http;
        String ids = props.apple() == null ? null : props.apple().clientIds();
        this.allowedAudiences = ids == null ? Set.of()
                : Arrays.stream(ids.split(",")).map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toUnmodifiableSet());
    }

    public AppleUser verify(String identityToken, String rawNonce) {
        if (allowedAudiences.isEmpty()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "apple_not_configured", "APPLE_CLIENT_IDS is not set on the server");
        }
        if (identityToken == null || identityToken.isBlank()) {
            throw invalid("Apple identity token is missing");
        }
        if (rawNonce == null || rawNonce.isBlank()) {
            throw invalid("Apple sign-in nonce is missing");
        }

        Claims claims;
        try {
            claims = Jwts.parser()
                    .requireIssuer(APPLE_ISSUER)
                    .clockSkewSeconds(30)
                    .keyLocator(new LocatorAdapter<Key>() {
                        @Override
                        protected Key locate(ProtectedHeader header) {
                            if (!"RS256".equals(header.getAlgorithm())) {
                                throw new JwtException("Unsupported Apple token algorithm: " + header.getAlgorithm());
                            }
                            String kid = header.getKeyId();
                            if (kid == null || kid.isBlank()) {
                                throw new JwtException("Missing Apple token kid header");
                            }
                            PublicKey key = resolveKey(kid);
                            if (key == null) {
                                throw new JwtException("Unknown Apple JWKS key id: " + kid);
                            }
                            return key;
                        }
                    })
                    .build()
                    .parseSignedClaims(identityToken)
                    .getPayload();
        } catch (ApiException e) {
            throw e;
        } catch (JwtException | IllegalArgumentException e) {
            log.warn("Apple identity token verification failed: {}", e.getMessage());
            throw invalid("Apple sign-in could not be verified");
        }

        if (claims.getExpiration() == null) {
            throw invalid("Apple token expiry is missing");
        }

        Set<String> tokenAudience = claims.getAudience();
        if (tokenAudience == null || Collections.disjoint(tokenAudience, allowedAudiences)) {
            log.warn("Rejected Apple token with audience {} (expected one of {})", tokenAudience, allowedAudiences);
            throw invalid("Apple sign-in audience mismatch");
        }

        String tokenNonce = claims.get("nonce", String.class);
        String expectedNonceHash = sha256Hex(rawNonce);
        if (tokenNonce == null || tokenNonce.isBlank()
                || !MessageDigest.isEqual(
                        expectedNonceHash.getBytes(StandardCharsets.UTF_8),
                        tokenNonce.toLowerCase(Locale.ROOT).getBytes(StandardCharsets.UTF_8))) {
            log.warn("Rejected Apple token due to nonce mismatch");
            throw invalid("Apple sign-in nonce mismatch");
        }

        String sub = claims.getSubject();
        if (sub == null || sub.isBlank()) {
            throw invalid("Apple token subject is missing");
        }

        String email = claims.get("email", String.class);
        Object rawVerified = claims.get("email_verified");
        boolean emailVerified = parseBool(rawVerified);
        if (email != null && !email.isBlank() && rawVerified != null && !emailVerified) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "email_not_verified", "Your Apple email is not verified");
        }
        return new AppleUser(sub, email == null || email.isBlank() ? null : email.trim(), emailVerified);
    }

    private PublicKey resolveKey(String kid) {
        Map<String, PublicKey> keys = cachedKeys;
        if (keys.containsKey(kid) && Instant.now().isBefore(cachedAt.plus(CACHE_TTL))) {
            return keys.get(kid);
        }
        synchronized (jwksLock) {
            keys = cachedKeys;
            if (keys.containsKey(kid) && Instant.now().isBefore(cachedAt.plus(CACHE_TTL))) {
                return keys.get(kid);
            }
            Instant now = Instant.now();
            if (!keys.isEmpty() && !keys.containsKey(kid) && now.isBefore(lastRefreshAttempt.plus(REFRESH_COOLDOWN))) {
                return null;
            }
            lastRefreshAttempt = now;
            Map<String, PublicKey> refreshed = fetchAppleKeys();
            if (!refreshed.isEmpty()) {
                cachedKeys = refreshed;
                cachedAt = now;
            }
            return cachedKeys.get(kid);
        }
    }

    protected Map<String, PublicKey> fetchAppleKeys() {
        JsonNode root;
        try {
            root = http.getJson(APPLE_JWKS_URL);
        } catch (Exception e) {
            log.error("Failed to fetch Apple JWKS: {}", e.getMessage());
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "apple_jwks_unavailable", "Unable to reach Apple verification keys");
        }
        JsonNode arr = root.path("keys");
        if (!arr.isArray()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "apple_jwks_invalid", "Apple verification keys response was invalid");
        }
        return parseJwks(arr);
    }

    static Map<String, PublicKey> parseJwks(JsonNode keysArray) {
        Map<String, PublicKey> out = new HashMap<>();
        Base64.Decoder urlDecoder = Base64.getUrlDecoder();
        try {
            KeyFactory kf = KeyFactory.getInstance("RSA");
            for (JsonNode entry : keysArray) {
                if (!"RSA".equals(entry.path("kty").asText())) continue;
                String kid = entry.path("kid").asText("");
                String nB64 = entry.path("n").asText("");
                String eB64 = entry.path("e").asText("");
                if (kid.isBlank() || nB64.isBlank() || eB64.isBlank()) continue;
                BigInteger n = new BigInteger(1, urlDecoder.decode(nB64));
                BigInteger e = new BigInteger(1, urlDecoder.decode(eB64));
                out.put(kid, kf.generatePublic(new RSAPublicKeySpec(n, e)));
            }
        } catch (Exception e) {
            throw new IllegalStateException("Could not parse Apple RSA public keys", e);
        }
        return Collections.unmodifiableMap(out);
    }

    static String sha256Hex(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    private static boolean parseBool(Object val) {
        if (val instanceof Boolean b) return b;
        if (val instanceof String s) return Boolean.parseBoolean(s);
        return false;
    }

    private static ApiException invalid(String message) {
        return new ApiException(HttpStatus.UNAUTHORIZED, "invalid_apple_token", message);
    }
}
