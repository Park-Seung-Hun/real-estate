package estate.notification.port;

import java.time.Instant;

public record VisitAlertMessage(long deliveryId, long userId, long complexId, String complexName, long listingId,
        Instant visitAt) implements NotificationMessage {
}
