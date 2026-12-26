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

    private boolean visitAlertOn;

    private int visitAlertLeadHours;

    protected NotificationSetting() {
    }

    public boolean isTradeAlertOn() {
        return tradeAlertOnAt != null;
    }

    /** 이미 켜져 있으면 켠 시각을 바꾸지 않는다(FR-016). */
    public void turnOn(Instant now) {
        if (tradeAlertOnAt == null) {
            tradeAlertOnAt = now;
        }
    }

    public void turnOff() {
        tradeAlertOnAt = null;
    }

    public boolean isVisitAlertOn() {
        return visitAlertOn;
    }

    public int getVisitAlertLeadHours() {
        return visitAlertLeadHours;
    }

    public void changeVisitAlert(boolean on, int leadHours) {
        visitAlertOn = on;
        visitAlertLeadHours = leadHours;
    }
}
