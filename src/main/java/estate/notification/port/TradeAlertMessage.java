package estate.notification.port;

import java.math.BigDecimal;
import java.time.LocalDate;

public record TradeAlertMessage(long deliveryId, long userId, AlertKind kind, long complexId, String complexName,
        LocalDate dealDate, BigDecimal exclusiveArea, int floor, long amount) implements NotificationMessage {

    public TradeAlertMessage {
        if (kind == AlertKind.VISIT) {
            throw new IllegalArgumentException("거래 알림 메시지는 거래 종류만 받습니다");
        }
    }
}
