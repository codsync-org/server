package app.codepulse.notify;

import app.codepulse.auth.CurrentUser;
import app.codepulse.common.ApiException;
import app.codepulse.platform.Platform;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.web.bind.annotation.*;

import java.util.*;

@RestController
public class NotificationController {
    public record DeviceRequest(@NotBlank String deviceId,
                                @Pattern(regexp = "ios|android") String platform,
                                @NotBlank @Pattern(regexp = "^(Exponent|Expo)PushToken\\[.+\\]$", message = "must be an Expo push token") String pushToken,
                                String appVersion) {}
    public record SettingsRequest(Boolean enabled, List<String> autoPlatforms, List<Integer> defaultLeadMinutes) {}

    private final JdbcTemplate jdbc;
    private final ExpoPushClient push;

    public NotificationController(JdbcTemplate jdbc, ExpoPushClient push) {
        this.jdbc = jdbc;
        this.push = push;
    }

    /** Called on every app start and whenever the push token changes. */
    @PutMapping("/v1/me/devices")
    public Map<String, Object> register(@Valid @RequestBody DeviceRequest r) {
        long userId = CurrentUser.id();
        // A token belongs to one phone; if another account used it before, move it.
        jdbc.update("delete from devices where push_token = ? and user_id <> ?", r.pushToken(), userId);
        jdbc.update("""
                insert into devices(user_id, device_id, platform, push_token, app_version, updated_at)
                values (?, ?, ?, ?, ?, now())
                on conflict (user_id, device_id) do update set push_token = excluded.push_token,
                    platform = excluded.platform, app_version = excluded.app_version, updated_at = now()""",
                userId, r.deviceId(), r.platform(), r.pushToken(), r.appVersion());
        return Map.of("registered", true);
    }

    @DeleteMapping("/v1/me/devices/{deviceId}")
    public ResponseEntity<Void> unregister(@PathVariable String deviceId) {
        jdbc.update("delete from devices where user_id = ? and device_id = ?", CurrentUser.id(), deviceId);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/v1/me/devices/test")
    public Map<String, Object> test() {
        long userId = CurrentUser.id();
        var tokens = push.tokensFor(userId);
        if (tokens.isEmpty()) throw ApiException.badRequest("no_device", "No device registered for push yet");
        int sent = push.send(tokens.stream().map(t -> new ExpoPushClient.Message(t, "Notifications are on",
                "You will get contest reminders here.", Map.of("type", "test"))).toList());
        return Map.of("sent", sent);
    }

    @GetMapping("/v1/me/notification-settings")
    public Map<String, Object> settings() {
        return jdbc.queryForObject("select * from notification_settings where user_id = ?", (rs, i) -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("enabled", rs.getBoolean("enabled"));
            m.put("autoPlatforms", Arrays.asList((Object[]) rs.getArray("auto_platforms").getArray()));
            m.put("defaultLeadMinutes", Arrays.asList((Object[]) rs.getArray("default_lead_minutes").getArray()));
            return m;
        }, CurrentUser.id());
    }

    @PatchMapping("/v1/me/notification-settings")
    public Map<String, Object> update(@RequestBody SettingsRequest r) {
        long userId = CurrentUser.id();
        if (r.enabled() != null) jdbc.update("update notification_settings set enabled = ? where user_id = ?", r.enabled(), userId);
        if (r.autoPlatforms() != null) {
            String arr = "{" + String.join(",", r.autoPlatforms().stream().map(p -> Platform.parse(p).name()).distinct().toList()) + "}";
            jdbc.update("update notification_settings set auto_platforms = ?::varchar[] where user_id = ?", arr, userId);
        }
        if (r.defaultLeadMinutes() != null) {
            if (r.defaultLeadMinutes().isEmpty() || r.defaultLeadMinutes().stream().anyMatch(m -> m < 1 || m > 10080)) {
                throw ApiException.badRequest("bad_lead", "Reminder times must be between 1 minute and 7 days");
            }
            String arr = "{" + String.join(",", r.defaultLeadMinutes().stream().distinct().sorted(Comparator.reverseOrder()).map(String::valueOf).toList()) + "}";
            jdbc.update("update notification_settings set default_lead_minutes = ?::int[] where user_id = ?", arr, userId);
        }
        return settings();
    }
}
