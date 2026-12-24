package app.codepulse.notify;

import app.codepulse.common.ApiException;
import app.codepulse.config.AppProperties;
import app.codepulse.contest.ContestService;
import app.codepulse.platform.SyncService;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.*;

import java.security.MessageDigest;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.concurrent.Executors;

/**
 * Lets an outside scheduler run the background jobs. Needed when the host puts the server to sleep
 * (free tiers, scale-to-zero), because in-process schedules do not run while it sleeps.
 * Call with GET or POST and header X-Cron-Token: <CRON_TOKEN> (or Authorization: Bearer <CRON_TOKEN>).
 */
@RestController
@RequestMapping("/internal/jobs")
public class JobsController {
    private final AppProperties props;
    private final ReminderScheduler reminders;
    private final ContestService contests;
    private final SyncService sync;

    public JobsController(AppProperties props, ReminderScheduler reminders, ContestService contests, SyncService sync) {
        this.props = props;
        this.reminders = reminders;
        this.contests = contests;
        this.sync = sync;
    }

    @RequestMapping(value = "/reminders", method = {RequestMethod.GET, RequestMethod.POST})
    public Map<String, Object> reminders(@RequestHeader(value = "X-Cron-Token", required = false) String token,
                                       @RequestHeader(value = "Authorization", required = false) String authorization) {
        check(token, authorization);
        return Map.of("sent", reminders.runOnce());
    }

    @RequestMapping(value = "/contests", method = {RequestMethod.GET, RequestMethod.POST})
    public Map<String, Object> contests(@RequestHeader(value = "X-Cron-Token", required = false) String token,
                                       @RequestHeader(value = "Authorization", required = false) String authorization) {
        check(token, authorization);
        return contests.syncAll();
    }

    @RequestMapping(value = "/profiles", method = {RequestMethod.GET, RequestMethod.POST})
    public Map<String, Object> profiles(@RequestHeader(value = "X-Cron-Token", required = false) String token,
                                       @RequestHeader(value = "Authorization", required = false) String authorization) {
        check(token, authorization);
        Executors.newVirtualThreadPerTaskExecutor().submit(sync::syncEveryone);
        return Map.of("started", true);
    }

    private void check(String token, String authorization) {
        String expected = props.cronToken() == null ? "" : props.cronToken().trim();
        if (expected.isEmpty()) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "cron_token_not_set", "CRON_TOKEN is not set on the server");
        }
        String given = token;
        if ((given == null || given.isBlank()) && authorization != null) {
            given = authorization.trim().regionMatches(true, 0, "Bearer ", 0, 7) ? authorization.trim().substring(7) : authorization;
        }
        if (given == null || !MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                given.trim().getBytes(StandardCharsets.UTF_8))) {
            throw new ApiException(HttpStatus.UNAUTHORIZED, "bad_cron_token",
                    given == null || given.isBlank() ? "Missing X-Cron-Token header" : "X-Cron-Token does not match CRON_TOKEN");
        }
    }
}
