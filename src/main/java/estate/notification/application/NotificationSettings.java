package estate.notification.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.Collection;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import estate.notification.domain.NotificationSetting;
import estate.notification.domain.NotificationSettingRepository;

/** 사용자의 알림 설정 행 만들기, 조회, 저장과 탈퇴 때의 삭제(research R8, R9), 매물이나 가구를 삭제할 때의 방문 알림 발송 기록 삭제(010 research R9). */
@Service
public class NotificationSettings {

    private final NotificationSettingRepository settings;
    private final JdbcClient jdbc;
    private final Clock clock;

    public NotificationSettings(NotificationSettingRepository settings, JdbcClient jdbc, Clock clock) {
        this.settings = settings;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 행이 없으면 지금 켠 것으로 만든다. 이미 있는 행은 바꾸지 않는다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void ensure(long userId) {
        jdbc.sql("""
                insert into notification_setting (user_id, trade_alert_on_at)
                values (:userId, :onAt)
                on conflict (user_id) do nothing""")
                .param("userId", userId)
                .param("onAt", Timestamp.from(clock.instant()))
                .update();
    }

    public record Settings(boolean tradeAlertOn, boolean visitAlertOn, int visitAlertLeadHours) {}

    /** 행이 없으면 만들지 않고 기본값(거래 알림과 방문 알림 켜짐, 24시간 전)이다. */
    @Transactional(readOnly = true)
    public Settings find(long userId) {
        return settings.findById(userId)
                .map(setting -> new Settings(setting.isTradeAlertOn(), setting.isVisitAlertOn(),
                        setting.getVisitAlertLeadHours()))
                .orElse(new Settings(true, true, 24));
    }

    /** 지금은 잠그기 전에 읽는다. 겹친 켜기 둘 뒤에는 먼저 처리한 요청의 시각이 남는다(research R8). */
    @Transactional
    public void save(long userId, boolean tradeAlertOn, boolean visitAlertOn, int visitAlertLeadHours) {
        Instant now = clock.instant();
        ensure(userId);
        NotificationSetting setting = settings.findByIdForUpdate(userId).orElseThrow();
        if (tradeAlertOn) {
            setting.turnOn(now);
        } else {
            setting.turnOff();
        }
        setting.changeVisitAlert(visitAlertOn, visitAlertLeadHours);
    }

    /** 그 매물들의 방문 알림 발송 기록을 수신자와 관계없이 삭제한다. 매물 행 삭제보다 먼저 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteVisitDeliveries(Collection<Long> listingIds) {
        // 빈 목록은 in ()가 되어 SQL 오류다
        if (listingIds.isEmpty()) {
            return;
        }
        jdbc.sql("delete from notification_delivery where listing_id in (:listingIds)")
                .param("listingIds", listingIds)
                .update();
    }

    /** 그 사용자의 발송 기록과 설정을 삭제한다. 사용자 행 삭제보다 먼저 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAllOf(long userId) {
        jdbc.sql("delete from notification_delivery where user_id = :userId").param("userId", userId).update();
        settings.deleteByUser(userId);
    }
}
