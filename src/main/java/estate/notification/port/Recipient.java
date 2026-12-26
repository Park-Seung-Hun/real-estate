package estate.notification.port;

import java.time.Instant;

public record Recipient(long userId, boolean emailVerified, Instant joinedAt, Instant addedAt) {
}
