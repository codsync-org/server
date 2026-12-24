package app.codepulse.notify;

import app.codepulse.common.Http;
import app.codepulse.config.AppProperties;
import com.fasterxml.jackson.databind.JsonNode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Sends through Expo's push service, which delivers to FCM (Android) and APNs (iOS) for us.
 * The FCM and APNs credentials live in the Expo project (EAS), not on this server.
 */
@Component
public class ExpoPushClient {
    private static final Logger log = LoggerFactory.getLogger(ExpoPushClient.class);
    private static final String URL = "https://exp.host/--/api/v2/push/send";

    public record Message(String to, String title, String body, Map<String, Object> data) {}

    private final Http http;
    private final JdbcTemplate jdbc;
    private final AppProperties props;

    public ExpoPushClient(Http http, JdbcTemplate jdbc, AppProperties props) {
        this.http = http;
        this.jdbc = jdbc;
        this.props = props;
    }

    /** Returns how many messages Expo accepted. Tokens Expo says are dead are removed. */
    public int send(List<Message> messages) {
        if (messages.isEmpty()) return 0;
        if (!props.push().enabled()) {
            messages.forEach(m -> log.info("[push disabled] {} -> {}: {}", m.to(), m.title(), m.body()));
            return messages.size();
        }
        int ok = 0;
        for (int i = 0; i < messages.size(); i += 100) {
            List<Message> batch = messages.subList(i, Math.min(i + 100, messages.size()));
            List<Map<String, Object>> body = new ArrayList<>();
            for (Message m : batch) {
                body.add(Map.of("to", m.to(), "title", m.title(), "body", m.body(), "data", m.data(),
                        "sound", "default", "priority", "high", "channelId", "contests"));
            }
            String token = props.push().expoAccessToken();
            JsonNode res;
            try {
                res = token == null || token.isBlank()
                        ? http.postJson(URL, body)
                        : http.postJson(URL, body, "Authorization", "Bearer " + token);
            } catch (Exception e) {
                log.warn("Expo push failed: {}", e.getMessage());
                continue;
            }
            JsonNode tickets = res.path("data");
            for (int j = 0; j < tickets.size() && j < batch.size(); j++) {
                JsonNode t = tickets.get(j);
                if ("ok".equals(t.path("status").asText())) {
                    ok++;
                } else if ("DeviceNotRegistered".equals(t.path("details").path("error").asText())) {
                    jdbc.update("delete from devices where push_token = ?", batch.get(j).to());
                } else {
                    log.info("Expo rejected a push: {}", t.path("message").asText());
                }
            }
        }
        return ok;
    }

    public List<String> tokensFor(long userId) {
        return jdbc.queryForList("select push_token from devices where user_id = ?", String.class, userId);
    }
}
