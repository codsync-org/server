package app.codsync;

import app.codsync.auth.UserRepository;
import app.codsync.config.JwtService;
import app.codsync.notify.ReminderScheduler;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import java.sql.Date;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

/** Runs against the database in DATABASE_URL (a local Postgres in CI). Cleans its own tables. */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ApiIntegrationTest {
    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired UserRepository users;
    @Autowired JwtService jwt;
    @Autowired ReminderScheduler reminders;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean app.codsync.platform.fetch.LeetCodeFetcher leetcode;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean app.codsync.auth.GoogleTokenVerifier googleVerifier;
    @org.springframework.test.context.bean.override.mockito.MockitoSpyBean app.codsync.auth.AppleTokenVerifier appleVerifier;

    long alice, bob;
    String aliceToken;

    @BeforeEach
    void setUp() {
        jdbc.execute("truncate users, contests restart identity cascade");
        alice = users.create("g-alice", "alice@example.com", null, "Alice", "alice", "Asia/Kolkata");
        bob = users.create("g-bob", "bob@example.com", null, "Bob", "bob", "UTC");
        aliceToken = "Bearer " + jwt.issueAccessToken(alice);

        // Fake synced data for Alice: one verified LeetCode account with 3 active days in a row
        Long acc = jdbc.queryForObject("insert into platform_accounts(user_id, platform, handle, status, verified_at) values (?, 'LEETCODE', 'alice_lc', 'OK', now()) returning id", Long.class, alice);
        jdbc.update("insert into platform_stats(account_id, total_solved, easy_solved, medium_solved, hard_solved, rating, max_rating, contests_attended) values (?, 300, 120, 150, 30, 1850, 1900, 12)", acc);
        LocalDate today = LocalDate.now(java.time.ZoneId.of("Asia/Kolkata"));
        for (int i = 0; i < 3; i++) jdbc.update("insert into daily_activity values (?, ?, 4)", acc, Date.valueOf(today.minusDays(i)));
        jdbc.update("insert into topic_stats values (?, 'Array', 80), (?, 'Dynamic Programming', 40)", acc, acc);
        jdbc.update("insert into rating_history values (?, 'Weekly Contest 530', now() - interval '20 days', 1850, 1200)", acc);
        new app.codsync.platform.StatsAggregator(jdbc).recompute(alice);
        jdbc.update("update user_stats set total_solved = 50, score = 120 where user_id = ?", bob);
    }

    @Test
    void protectedEndpointsNeedAToken() throws Exception {
        mvc.perform(get("/v1/me/dashboard")).andExpect(status().isUnauthorized());
        mvc.perform(post("/v1/auth/google").contentType(MediaType.APPLICATION_JSON).content("{\"idToken\":\"nope\"}"))
                .andExpect(status().isUnauthorized());
    }

    @Test
    void dashboardShowsAggregates() throws Exception {
        mvc.perform(get("/v1/me/dashboard").header("Authorization", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalSolved").value(300))
                .andExpect(jsonPath("$.summary.currentStreak").value(3))
                .andExpect(jsonPath("$.summary.globalRank").value(1))
                .andExpect(jsonPath("$.difficulty.medium").value(150))
                .andExpect(jsonPath("$.heatmap.days.length()").value(3))
                .andExpect(jsonPath("$.topics[0].topic").value("Array"))
                .andExpect(jsonPath("$.platforms[0].rating").value(1850));
    }

    @Test
    void leaderboardRanksUsers() throws Exception {
        mvc.perform(get("/v1/leaderboard?metric=solved"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.total").value(2))
                .andExpect(jsonPath("$.entries[0].username").value("alice"))
                .andExpect(jsonPath("$.entries[1].rank").value(2));
        mvc.perform(get("/v1/leaderboard/me?metric=score").header("Authorization", aliceToken))
                .andExpect(jsonPath("$.rank").value(1));
    }

    @Test
    void subscribeAndRemind() throws Exception {
        Instant start = Instant.now().plus(5, ChronoUnit.MINUTES).truncatedTo(ChronoUnit.SECONDS);
        Long contest = jdbc.queryForObject("""
                insert into contests(platform, external_id, name, url, start_at, end_at)
                values ('CODEFORCES', '9999', 'Codeforces Round 9999', 'https://codeforces.com/contest/9999', ?, ?) returning id""",
                Long.class, Timestamp.from(start), Timestamp.from(start.plus(2, ChronoUnit.HOURS)));

        mvc.perform(put("/v1/me/devices").header("Authorization", aliceToken).contentType(MediaType.APPLICATION_JSON)
                        .content("{\"deviceId\":\"phone-1\",\"platform\":\"android\",\"pushToken\":\"ExponentPushToken[abc123]\"}"))
                .andExpect(status().isOk());
        mvc.perform(put("/v1/contests/" + contest + "/subscription").header("Authorization", aliceToken)
                        .contentType(MediaType.APPLICATION_JSON).content("{\"leadMinutes\":[60,10]}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.reminder.leadMinutes[0]").value(60));

        mvc.perform(get("/v1/contests?subscribed=true").header("Authorization", aliceToken))
                .andExpect(jsonPath("$.contests.length()").value(1));

        // Both the 60 and 10 minute reminders are due (contest is 5 minutes away): one push, both claimed.
        assertThat(reminders.runOnce()).isEqualTo(1);
        assertThat(reminders.runOnce()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from reminder_log", Integer.class)).isEqualTo(2);
    }

    @Test
    void autoRemindersForAPlatform() throws Exception {
        Instant start = Instant.now().plus(30, ChronoUnit.MINUTES);
        jdbc.update("insert into contests(platform, external_id, name, url, start_at, end_at) values ('LEETCODE','weekly-1','Weekly 1','https://leetcode.com/contest/weekly-1/',?,?)",
                Timestamp.from(start), Timestamp.from(start.plus(90, ChronoUnit.MINUTES)));
        jdbc.update("insert into devices(user_id, device_id, platform, push_token) values (?, 'p', 'ios', 'ExponentPushToken[x]')", bob);
        mvc.perform(patch("/v1/me/notification-settings").header("Authorization", "Bearer " + jwt.issueAccessToken(bob))
                        .contentType(MediaType.APPLICATION_JSON).content("{\"autoPlatforms\":[\"leetcode\"],\"defaultLeadMinutes\":[60]}"))
                .andExpect(jsonPath("$.autoPlatforms[0]").value("LEETCODE"));
        assertThat(reminders.runOnce()).isEqualTo(1);
    }

    @Test
    void googleAuthCreatesUserAndCompletesOnboarding() throws Exception {
        mvc.perform(post("/v1/auth/guest").contentType(MediaType.APPLICATION_JSON).content("{\"timezone\":\"Asia/Kolkata\"}"))
                .andExpect(status().isNotFound());

        org.mockito.Mockito.doReturn(new app.codsync.auth.GoogleTokenVerifier.GoogleUser(
                "g-charlie", "charlie@example.com", "Charlie", null))
                .when(googleVerifier).verify("valid-id-token");

        String body = mvc.perform(post("/v1/auth/google").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"idToken\":\"valid-id-token\",\"timezone\":\"Asia/Kolkata\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.newUser").value(true))
                .andExpect(jsonPath("$.needsOnboarding").value(true))
                .andReturn().getResponse().getContentAsString();
        String token = "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("accessToken").asText();
        mvc.perform(get("/v1/me").header("Authorization", token))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(false));
        mvc.perform(post("/v1/me/onboarding").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Charlie Kumar\",\"college\":\"IIT Bombay\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.displayName").value("Charlie Kumar"))
                .andExpect(jsonPath("$.college").value("IIT Bombay"))
                .andExpect(jsonPath("$.onboardingCompleted").value(true));
    }

    @Test
    void appleAuthCreatesUserAndHandlesSubsequentSignInsSafely() throws Exception {
        mvc.perform(post("/api/auth/apple").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identityToken\":\"bad\",\"nonce\":\"n\"}"))
                .andExpect(status().isUnauthorized());

        org.mockito.Mockito.doReturn(new app.codsync.auth.AppleTokenVerifier.AppleUser(
                "001234.apple.sub", "mohit@privaterelay.appleid.com", true))
                .when(appleVerifier).verify("valid-apple-token", "raw-nonce-1");

        String body = mvc.perform(post("/api/auth/apple").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identityToken\":\"valid-apple-token\",\"nonce\":\"raw-nonce-1\",\"fullName\":\"Mohit Kumar\",\"timezone\":\"Asia/Kolkata\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.refreshToken").isNotEmpty())
                .andExpect(jsonPath("$.newUser").value(true))
                .andExpect(jsonPath("$.needsOnboarding").value(true))
                .andReturn().getResponse().getContentAsString();

        String token = "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("accessToken").asText();
        mvc.perform(post("/v1/me/onboarding").header("Authorization", token)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{\"displayName\":\"Mohit Kumar\",\"college\":\"Chandigarh University\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.onboardingCompleted").value(true));

        // Repeat Apple sign-in where Apple omits email and fullName
        org.mockito.Mockito.doReturn(new app.codsync.auth.AppleTokenVerifier.AppleUser(
                "001234.apple.sub", null, false))
                .when(appleVerifier).verify("valid-apple-token-2", "raw-nonce-2");

        mvc.perform(post("/api/auth/apple").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"identityToken\":\"valid-apple-token-2\",\"nonce\":\"raw-nonce-2\",\"timezone\":\"Asia/Kolkata\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.newUser").value(false))
                .andExpect(jsonPath("$.needsOnboarding").value(false));
    }

    @Test
    void verifyAccountWithProfileCode() throws Exception {
        String body = mvc.perform(post("/v1/me/platforms/leetcode/verification").header("Authorization", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(false))
                .andExpect(jsonPath("$.code").value(org.hamcrest.Matchers.matchesPattern("^cs[a-z0-9]{6}$")))
                .andReturn().getResponse().getContentAsString();
        String code = new com.fasterxml.jackson.databind.ObjectMapper().readTree(body).path("code").asText();

        org.mockito.Mockito.doReturn("Full stack developer").when(leetcode).profileText("alice_lc");
        mvc.perform(post("/v1/me/platforms/leetcode/verification/check").header("Authorization", aliceToken))
                .andExpect(status().isConflict());

        org.mockito.Mockito.doReturn("Full stack developer " + code.toLowerCase()).when(leetcode).profileText("alice_lc");
        mvc.perform(post("/v1/me/platforms/leetcode/verification/check").header("Authorization", aliceToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.verified").value(true));
        mvc.perform(get("/v1/me/platforms").header("Authorization", aliceToken))
                .andExpect(jsonPath("$.accounts[0].verified").value(true));
        mvc.perform(get("/v1/leaderboard?metric=solved"))
                .andExpect(jsonPath("$.entries[0].verified").value(true));
    }

    @Test
    void cronEndpointNeedsToken() throws Exception {
        mvc.perform(post("/internal/jobs/reminders")).andExpect(status().isUnauthorized());
        mvc.perform(post("/internal/jobs/reminders").header("X-Cron-Token", "test-cron")).andExpect(status().isOk());
        mvc.perform(get("/internal/jobs/reminders").header("X-Cron-Token", " test-cron ")).andExpect(status().isOk());
        mvc.perform(get("/internal/jobs/reminders").header("Authorization", "Bearer test-cron")).andExpect(status().isOk());
        mvc.perform(get("/internal/jobs/reminders").header("X-Cron-Token", "wrong")).andExpect(status().isUnauthorized());
    }

    @Test
    void adminLoginAndUsersEndpointWork() throws Exception {
        mvc.perform(post("/api/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"mohitxdev@gmail.com\",\"password\":\"wrong\"}"))
                .andExpect(status().isUnauthorized());

        String loginBody = mvc.perform(post("/api/admin/login").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"email\":\"mohitxdev@gmail.com\",\"password\":\"Mohit@1203\"}"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.accessToken").isNotEmpty())
                .andExpect(jsonPath("$.email").value("mohitxdev@gmail.com"))
                .andReturn().getResponse().getContentAsString();
        String adminJwt = "Bearer " + new com.fasterxml.jackson.databind.ObjectMapper().readTree(loginBody).path("accessToken").asText();

        mvc.perform(get("/api/admin/users")).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/admin/users").header("Authorization", adminJwt))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.summary.totalUsers").value(2))
                .andExpect(jsonPath("$.summary.totalVerifiedAccounts").value(1))
                .andExpect(jsonPath("$.users[0].username").isNotEmpty());
    }
}
