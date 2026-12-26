package dev.ledgerflow.activity;

import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class ActivityController {
    private final ActivityService activity;
    private final DeadLetterReplayer replayer;

    ActivityController(ActivityService activity, DeadLetterReplayer replayer) {
        this.activity = activity;
        this.replayer = replayer;
    }

    /** Newest first. Slightly behind the ledger, because it is built from events. */
    @GetMapping("/activity/{accountId}")
    List<ActivityService.Entry> history(@AuthenticationPrincipal Jwt caller, @PathVariable UUID accountId,
                                        @RequestParam(defaultValue = "9223372036854775807") long before,
                                        @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        return activity.history(caller.getSubject(), accountId, before, limit);
    }

    @GetMapping("/alerts")
    List<ActivityService.Alert> alerts(@AuthenticationPrincipal Jwt caller) {
        return activity.alerts(caller.getSubject());
    }

    @PostMapping("/admin/dead-letters/replay")
    Map<String, Integer> replay() {
        return Map.of("replayed", replayer.replay());
    }
}
