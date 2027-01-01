package app.codsync.auth;

import app.codsync.common.ApiException;
import app.codsync.config.AppProperties;
import com.fasterxml.jackson.databind.ObjectMapper;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class AppleTokenVerifierTest {

    private static AppProperties props(String clientIds) {
        return new AppProperties(
                new AppProperties.Google("g"),
                new AppProperties.Apple(clientIds),
                new AppProperties.Admin("admin-secret", "mohitxdev@gmail.com", "Mohit@1203"),
                "cron",
                new AppProperties.Jwt("dGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQ=", 15, 30),
                new AppProperties.Push("", false),
                new AppProperties.Sync("-", "-", 10, false),
                new AppProperties.Reminders(60000),
                new AppProperties.Cors("*")
        );
    }

    private static KeyPair rsaPair() throws Exception {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("RSA");
        gen.initialize(2048);
        return gen.generateKeyPair();
    }

    private static String base64UrlUnsigned(BigInteger v) {
        byte[] bytes = v.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] stripped = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, stripped, 0, stripped.length);
            bytes = stripped;
        }
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static AppleTokenVerifier stubVerifier(String kid, PublicKey pub) {
        return new AppleTokenVerifier(props("com.codsync.app"), null) {
            @Override
            protected Map<String, PublicKey> fetchAppleKeys() {
                return Map.of(kid, pub);
            }
        };
    }

    @Test
    void verifiesValidAppleJwtAndNonce() throws Exception {
        KeyPair pair = rsaPair();
        String rawNonce = "raw-random-nonce-123";
        String hashedNonce = AppleTokenVerifier.sha256Hex(rawNonce);

        String jwt = Jwts.builder()
                .header().keyId("kid-1").and()
                .issuer(AppleTokenVerifier.APPLE_ISSUER)
                .subject("001234.abcdef123456.7890")
                .claim("aud", List.of("com.codsync.app"))
                .claim("email", "mohit@privaterelay.appleid.com")
                .claim("email_verified", "true")
                .claim("nonce", hashedNonce)
                .issuedAt(Date.from(Instant.now().minusSeconds(10)))
                .expiration(Date.from(Instant.now().plusSeconds(300)))
                .signWith(pair.getPrivate(), Jwts.SIG.RS256)
                .compact();

        AppleTokenVerifier verifier = stubVerifier("kid-1", pair.getPublic());
        var user = verifier.verify(jwt, rawNonce);
        assertThat(user.sub()).isEqualTo("001234.abcdef123456.7890");
        assertThat(user.email()).isEqualTo("mohit@privaterelay.appleid.com");
        assertThat(user.emailVerified()).isTrue();
    }

    @Test
    void rejectsWrongSignatureIssuerAudienceExpiryAndNonce() throws Exception {
        KeyPair pair = rsaPair();
        KeyPair wrongPair = rsaPair();
        AppleTokenVerifier verifier = stubVerifier("kid-1", pair.getPublic());
        String rawNonce = "nonce-ok";
        String hashedNonce = AppleTokenVerifier.sha256Hex(rawNonce);
        Instant now = Instant.now();

        String wrongSig = Jwts.builder()
                .header().keyId("kid-1").and()
                .issuer(AppleTokenVerifier.APPLE_ISSUER)
                .subject("sub-1")
                .audience().add("com.codsync.app").and()
                .claim("nonce", hashedNonce)
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(wrongPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
        assertThatThrownBy(() -> verifier.verify(wrongSig, rawNonce)).isInstanceOf(ApiException.class);

        String wrongIss = Jwts.builder()
                .header().keyId("kid-1").and()
                .issuer("https://evil.example.com")
                .subject("sub-1")
                .audience().add("com.codsync.app").and()
                .claim("nonce", hashedNonce)
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(pair.getPrivate(), Jwts.SIG.RS256)
                .compact();
        assertThatThrownBy(() -> verifier.verify(wrongIss, rawNonce)).isInstanceOf(ApiException.class);

        String wrongAud = Jwts.builder()
                .header().keyId("kid-1").and()
                .issuer(AppleTokenVerifier.APPLE_ISSUER)
                .subject("sub-1")
                .audience().add("com.other.app").and()
                .claim("nonce", hashedNonce)
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(pair.getPrivate(), Jwts.SIG.RS256)
                .compact();
        assertThatThrownBy(() -> verifier.verify(wrongAud, rawNonce)).isInstanceOf(ApiException.class);

        String expired = Jwts.builder()
                .header().keyId("kid-1").and()
                .issuer(AppleTokenVerifier.APPLE_ISSUER)
                .subject("sub-1")
                .audience().add("com.codsync.app").and()
                .claim("nonce", hashedNonce)
                .expiration(Date.from(now.minusSeconds(120)))
                .signWith(pair.getPrivate(), Jwts.SIG.RS256)
                .compact();
        assertThatThrownBy(() -> verifier.verify(expired, rawNonce)).isInstanceOf(ApiException.class);

        String valid = Jwts.builder()
                .header().keyId("kid-1").and()
                .issuer(AppleTokenVerifier.APPLE_ISSUER)
                .subject("sub-1")
                .audience().add("com.codsync.app").and()
                .claim("nonce", hashedNonce)
                .expiration(Date.from(now.plusSeconds(300)))
                .signWith(pair.getPrivate(), Jwts.SIG.RS256)
                .compact();
        assertThatThrownBy(() -> verifier.verify(valid, "different-nonce")).isInstanceOf(ApiException.class);
    }

    @Test
    void parsesAppleRsaJwksPayload() throws Exception {
        KeyPair pair = rsaPair();
        RSAPublicKey rsa = (RSAPublicKey) pair.getPublic();
        String json = new ObjectMapper().writeValueAsString(Map.of(
                "keys", List.of(Map.of(
                        "kty", "RSA",
                        "kid", "apple-key-1",
                        "use", "sig",
                        "alg", "RS256",
                        "n", base64UrlUnsigned(rsa.getModulus()),
                        "e", base64UrlUnsigned(rsa.getPublicExponent())
                ))
        ));
        var keys = AppleTokenVerifier.parseJwks(new ObjectMapper().readTree(json).path("keys"));
        assertThat(keys).containsKey("apple-key-1");
        assertThat(keys.get("apple-key-1")).isEqualTo(rsa);
    }
}
