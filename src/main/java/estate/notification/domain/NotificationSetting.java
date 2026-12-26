package estate.notification.domain;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;

/** 사용자마다 한 행인 알림 설정(data-model `notification_setting`). */
@Entity
public class NotificationSetting {

    @Id
    private Long userId;

    private Instant tradeAlertOnAt;

    protected NotificationSetting() {
    }
}
