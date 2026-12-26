package estate.notification.application;

import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.Set;

public final class VisitAlertRule {

    public static final Set<Integer> LEAD_HOURS = Set.of(3, 24, 48);

    private static final Duration LONGEST_LEAD = Duration.ofHours(Collections.max(LEAD_HOURS));

    private VisitAlertRule() {
    }

    public record VisitSetting(boolean on, int leadHours) {}

    public static Instant latest(Instant now) {
        return now.plus(LONGEST_LEAD);
    }

    public static boolean due(Instant visitAt, int leadHours, Instant now) {
        return !now.isBefore(visitAt.minus(Duration.ofHours(leadHours))) && now.isBefore(visitAt);
    }

    /** setting은 null일 수 있다. */
    public static boolean receives(boolean emailVerified, VisitSetting setting, Instant visitAt, Instant now) {
        return emailVerified && setting != null && setting.on() && due(visitAt, setting.leadHours(), now);
    }
}
