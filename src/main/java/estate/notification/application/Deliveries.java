package estate.notification.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.postgresql.util.PSQLException;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import estate.notification.port.AlertKind;
import estate.notification.port.AlertLookup;
import estate.notification.port.NotificationChannel;
import estate.notification.port.NotificationMessage;
import estate.notification.port.TradeDetail;

/** 발송 기록. 트랜잭션을 열지 않아 행마다 커밋된다(research R6). */
@Service
public class Deliveries {

    private final JdbcClient jdbc;
    private final Clock clock;

    private final NotificationChannel channel;
    private final AlertLookup lookup;

    public Deliveries(JdbcClient jdbc, Clock clock, NotificationChannel channel, AlertLookup lookup) {
        this.jdbc = jdbc;
        this.clock = clock;
        this.channel = channel;
        this.lookup = lookup;
    }

    public record Sent(int sent, int failed) {}

    private record Pending(long id, long userId, AlertKind kind, long tradeId) {}

    /** 보낸 시각이 빈 행을 번호 순서로 보낸다. 보낸 행만 보낸 시각을 적는다. */
    public Sent sendPending(Instant now) {
        List<Pending> rows = jdbc.sql("""
                select id, user_id, kind, trade_id from notification_delivery
                where sent_at is null
                order by id""")
                .query((rs, n) -> new Pending(rs.getLong("id"), rs.getLong("user_id"),
                        AlertKind.ofDbValue(rs.getString("kind")), rs.getLong("trade_id")))
                .list();
        int sent = 0;
        int failed = 0;
        for (Pending row : rows) {
            TradeDetail trade = lookup.trade(row.tradeId());
            if (channel.send(new NotificationMessage(row.id(), row.userId(), row.kind(), trade.complexId(),
                    trade.complexName(), trade.dealDate(), trade.exclusiveArea(), trade.floor(), trade.amount()))) {
                jdbc.sql("update notification_delivery set sent_at = :sentAt where id = :id and sent_at is null")
                        .param("sentAt", Timestamp.from(clock.instant()))
                        .param("id", row.id())
                        .update();
                sent++;
            } else {
                failed++;
            }
        }
        return new Sent(sent, failed);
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
