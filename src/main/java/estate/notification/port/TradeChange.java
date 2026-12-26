package estate.notification.port;

import java.time.Instant;

public record TradeChange(long tradeId, long complexId, String changeType, Instant observedAt, Instant firstSeenAt) {
}
