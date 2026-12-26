package estate.notification.domain;

import java.time.Instant;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

/** 사용자마다 한 행인 알림 설정(data-model `notification_setting`). */
@Entity
@Table(name = "notification_setting")
public class NotificationSetting {

    @Id
    private Long userId;

    private Instant tradeAlertOnAt;

    protected NotificationSetting() {
    }
}
