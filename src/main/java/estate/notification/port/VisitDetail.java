package estate.notification.port;

import java.time.Instant;

/** visitAt은 null일 수 있다. */
public record VisitDetail(long complexId, String complexName, Instant visitAt, boolean emailVerified) {
}
