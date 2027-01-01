package app.codsync.config;

import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class JwtServiceTest {
    private static JwtService service() {
        AppProperties props = new AppProperties(
                new AppProperties.Google("g"),
                new AppProperties.Apple("com.codsync.app"),
                new AppProperties.Admin("", "mohitxdev@gmail.com", "Mohit@1203"),
                "cron",
                new AppProperties.Jwt("dGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQtdGVzdC1zZWNyZXQ=", 15, 30),
                new AppProperties.Push("", false),
                new AppProperties.Sync("-", "-", 10, false),
                new AppProperties.Reminders(60000),
                new AppProperties.Cors("*")
        );
        return new JwtService(props);
    }

    @Test
    void adminTokenValidatesForAdminAndNotRegularUserAuth() {
        JwtService jwt = service();
        String adminJwt = jwt.issueAdminToken("mohitxdev@gmail.com");
        assertThat(jwt.isValidAdminToken(adminJwt)).isTrue();
        assertThat(jwt.parseUserId(adminJwt)).isEmpty();

        String userJwt = jwt.issueAccessToken(42L);
        assertThat(jwt.parseUserId(userJwt)).contains(42L);
        assertThat(jwt.isValidAdminToken(userJwt)).isFalse();
    }
}
