package estate.notification.application;

import java.time.Duration;
import java.time.Instant;

import estate.notification.port.Recipient;
import estate.notification.port.TradeChange;

public final class TradeAlertRule {

    private static final Duration DEADLINE = Duration.ofDays(3);

    private TradeAlertRule() {
    }

    public static Instant oldest(Instant now) {
        return now.minus(DEADLINE);
    }

    public static boolean candidate(TradeChange change, Instant now) {
        return (change.changeType().equals("신규") || change.changeType().equals("해제"))
                && change.observedAt().equals(change.firstSeenAt())
                && !change.observedAt().isBefore(oldest(now));
    }

    /** tradeAlertOnAt은 null일 수 있다. */
    public static boolean receives(Recipient recipient, Instant tradeAlertOnAt, Instant observedAt) {
        return recipient.emailVerified()
                && tradeAlertOnAt != null
                && observedAt.isAfter(recipient.addedAt())
                && observedAt.isAfter(recipient.joinedAt())
                && observedAt.isAfter(tradeAlertOnAt);
    }
}
