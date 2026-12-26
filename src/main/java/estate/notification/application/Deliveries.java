package estate.notification.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;

import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import estate.notification.port.AlertKind;

/** 발송 기록. 트랜잭션을 열지 않아 행마다 커밋된다(research R6). */
@Service
public class Deliveries {

    private final JdbcClient jdbc;
    private final Clock clock;

    public Deliveries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 꺼졌거나 행이 없으면 null. */
    public Instant tradeAlertOnAt(long userId) {
        return jdbc.sql("""
                select trade_alert_on_at from notification_setting
                where user_id = :userId and trade_alert_on_at is not null""")
                .param("userId", userId)
                .query(Timestamp.class)
                .optional()
                .map(Timestamp::toInstant)
                .orElse(null);
    }

    /** 만들었으면 참. 이미 있거나 탈퇴와 겹쳐 건너뛰면 거짓. */
    public boolean create(long userId, long tradeId, AlertKind kind) {
        try {
            return jdbc.sql("""
                    insert into notification_delivery (id, user_id, kind, trade_id, created_at)
                    values (nextval('notification_delivery_id_seq'), :userId, :kind, :tradeId, :createdAt)
                    on conflict on constraint notification_delivery_user_trade_kind_key do nothing""")
                    .param("userId", userId)
                    .param("kind", kind.dbValue())
                    .param("tradeId", tradeId)
                    .param("createdAt", Timestamp.from(clock.instant()))
                    .update() == 1;
        } catch (DataIntegrityViolationException e) {
            if (isWithdrawnUser(e)) {
                return false;
            }
            throw e;
        }
    }

    // 메시지 문장이 아니라 서버가 보낸 제약 필드로 읽는다
    private static boolean isWithdrawnUser(DataIntegrityViolationException e) {
        return e.getMostSpecificCause() instanceof PSQLException psql
                && "23503".equals(psql.getSQLState())
                && psql.getServerErrorMessage() != null
                && "notification_delivery_user_id_fkey".equals(psql.getServerErrorMessage().getConstraint());
    }
}
