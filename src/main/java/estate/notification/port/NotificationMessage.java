package estate.notification.port;

import java.math.BigDecimal;
import java.time.LocalDate;

public record NotificationMessage(long deliveryId, long userId, AlertKind kind, long complexId, String complexName,
        LocalDate dealDate, BigDecimal exclusiveArea, int floor, long amount) {
}
