package estate.notification.port;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

public record TradeDetail(long complexId, String complexName, LocalDate dealDate, BigDecimal exclusiveArea, int floor,
        long amount, Instant firstSeenAt) {
}
