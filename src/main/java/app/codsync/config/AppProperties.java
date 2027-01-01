package app.codsync.config;

import org.springframework.boot.context.properties.ConfigurationProperties;

@ConfigurationProperties(prefix = "app")
public record AppProperties(Google google, Apple apple, Admin admin, String cronToken, Jwt jwt, Push push, Sync sync, Reminders reminders, Cors cors) {
    public record Google(String clientIds) {}
    public record Apple(String clientIds) {}
    public record Admin(String token, String email, String password) {}
    public record Jwt(String secret, long accessTtlMinutes, long refreshTtlDays) {}
    public record Push(String expoAccessToken, boolean enabled) {}
    public record Sync(String profileCron, String contestCron, long manualSyncCooldownMinutes, boolean runContestSyncOnStartup) {}
    public record Reminders(long pollMs) {}
    public record Cors(String allowedOrigins) {}
}
