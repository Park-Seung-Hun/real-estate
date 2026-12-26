package estate.notification.application;

import java.sql.Timestamp;
import java.time.Clock;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import estate.notification.domain.NotificationSettingRepository;

/** 사용자의 알림 설정 행 만들기와 탈퇴 때의 삭제(research R8, R9). */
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

    /** 그 사용자의 발송 기록과 설정을 삭제한다. 사용자 행 삭제보다 먼저 부른다. */
    @Transactional(propagation = Propagation.MANDATORY)
    public void deleteAllOf(long userId) {
        jdbc.sql("delete from notification_delivery where user_id = :userId").param("userId", userId).update();
        settings.deleteByUser(userId);
    }
}
