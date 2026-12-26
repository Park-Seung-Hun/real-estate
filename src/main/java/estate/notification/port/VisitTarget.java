package estate.notification.port;

import java.time.Instant;

public record VisitTarget(long listingId, long userId, Instant visitAt, boolean emailVerified) {
}
