package estate.notification.application;

import java.sql.Timestamp;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import org.postgresql.util.PSQLException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

import estate.notification.port.AlertKind;
import estate.notification.port.AlertLookup;
import estate.notification.port.NotificationChannel;
import estate.notification.port.NotificationMessage;
import estate.notification.port.TradeAlertMessage;
import estate.notification.port.TradeDetail;
import estate.notification.port.VisitAlertMessage;
import estate.notification.port.VisitDetail;

/** 발송 기록. 트랜잭션을 열지 않아 행마다 커밋된다(research R6). */
@Service
public class Deliveries {

    private static final Logger log = LoggerFactory.getLogger(Deliveries.class);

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

    public record Sent(int sent, int failed, int skipped) {}

    // 거래 알림은 tradeId만, 방문 알림은 listingId와 visitAt만 값이 있다
    private record Pending(long id, long userId, AlertKind kind, long tradeId, long listingId, Instant visitAt) {}

    /** 보낸 시각이 빈 행 가운데 기한 안의 거래 알림과 방문 전의 방문 알림을 번호 순서로 보낸다. 지금도 받을 자격이 있는 행만 보내고, 보낸 행만 보낸 시각을 적는다. */
    public Sent sendPending(Instant now) {
        List<Pending> rows = jdbc.sql("""
                select id, user_id, kind, trade_id, listing_id, visit_at from notification_delivery
                where sent_at is null
                  and (trade_id is not null and created_at >= :oldest or visit_at > :now)
                order by id""")
                .param("oldest", Timestamp.from(TradeAlertRule.oldest(now)))
                .param("now", Timestamp.from(now))
                .query((rs, n) -> {
                    Timestamp visitAt = rs.getTimestamp("visit_at");
                    return new Pending(rs.getLong("id"), rs.getLong("user_id"),
                            AlertKind.ofDbValue(rs.getString("kind")), rs.getLong("trade_id"),
                            rs.getLong("listing_id"), visitAt == null ? null : visitAt.toInstant());
                })
                .list();
        int sent = 0;
        int failed = 0;
        int skipped = 0;
        for (Pending row : rows) {
            // 읽기, 보내기, 기록의 실패는 그 행에서 끝낸다(research R6)
            try {
                NotificationMessage message = row.kind() == AlertKind.VISIT ? visitMessage(row) : tradeMessage(row);
                if (message == null) {
                    skipped++;
                } else if (channel.send(message)) {
                    jdbc.sql("update notification_delivery set sent_at = :sentAt where id = :id and sent_at is null")
                            .param("sentAt", Timestamp.from(clock.instant()))
                            .param("id", row.id())
                            .update();
                    sent++;
                } else {
                    failed++;
                }
            } catch (Exception e) {
                // 예외 메시지에는 SQL 값이 들어갈 수 있어 클래스 이름만 남긴다
                log.warn("알림 발송 실패: 발송 기록={}, 예외={}", row.id(), e.getClass().getSimpleName());
                failed++;
            }
        }
        return new Sent(sent, failed, skipped);
    }

    // 판정 뒤에 나감, 끔, 관심 단지 빼기가 있었을 수 있어 메일마다 다시 읽는다. 받지 않으면 null
    private TradeAlertMessage tradeMessage(Pending row) {
        TradeDetail trade = lookup.trade(row.tradeId());
        if (!stillReceives(row.userId(), trade)) {
            return null;
        }
        return new TradeAlertMessage(row.id(), row.userId(), row.kind(), trade.complexId(), trade.complexName(),
                trade.dealDate(), trade.exclusiveArea(), trade.floor(), trade.amount());
    }

    // 방문 일시 변경, 매물 삭제, 나감, 끔도 같은 까닭으로 다시 읽는다. 시각도 이 행의 차례에 새로 읽는다
    private VisitAlertMessage visitMessage(Pending row) {
        VisitDetail visit = lookup.visit(row.listingId(), row.userId()).orElse(null);
        if (visit == null || !row.visitAt().equals(visit.visitAt())
                || !VisitAlertRule.receives(visit.emailVerified(), visitSetting(row.userId()), visit.visitAt(),
                        clock.instant())) {
            return null;
        }
        return new VisitAlertMessage(row.id(), row.userId(), visit.complexId(), visit.complexName(), row.listingId(),
                visit.visitAt());
    }

    private boolean stillReceives(long userId, TradeDetail trade) {
        return lookup.recipients(trade.complexId()).stream()
                .anyMatch(recipient -> recipient.userId() == userId
                        && TradeAlertRule.receives(recipient, tradeAlertOnAt(userId), trade.firstSeenAt()));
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

    /** 설정 행이 없으면 null. */
    public VisitAlertRule.VisitSetting visitSetting(long userId) {
        return jdbc.sql("""
                select visit_alert_on, visit_alert_lead_hours from notification_setting
                where user_id = :userId""")
                .param("userId", userId)
                .query((rs, n) -> new VisitAlertRule.VisitSetting(rs.getBoolean("visit_alert_on"),
                        rs.getInt("visit_alert_lead_hours")))
                .optional()
                .orElse(null);
    }

    /** 만들었으면 참. 이미 있거나 탈퇴, 매물 삭제와 겹쳐 건너뛰면 거짓. */
    public boolean createVisit(long userId, long listingId, Instant visitAt) {
        return insert(jdbc.sql("""
                insert into notification_delivery (id, user_id, kind, listing_id, visit_at, created_at)
                values (nextval('notification_delivery_id_seq'), :userId, :kind, :listingId, :visitAt, :createdAt)
                on conflict on constraint notification_delivery_user_listing_visit_key do nothing""")
                .param("userId", userId)
                .param("kind", AlertKind.VISIT.dbValue())
                .param("listingId", listingId)
                .param("visitAt", Timestamp.from(visitAt))
                .param("createdAt", Timestamp.from(clock.instant())));
    }

    /** 만들었으면 참. 이미 있거나 탈퇴와 겹쳐 건너뛰면 거짓. */
    public boolean create(long userId, long tradeId, AlertKind kind) {
        return insert(jdbc.sql("""
                insert into notification_delivery (id, user_id, kind, trade_id, created_at)
                values (nextval('notification_delivery_id_seq'), :userId, :kind, :tradeId, :createdAt)
                on conflict on constraint notification_delivery_user_trade_kind_key do nothing""")
                .param("userId", userId)
                .param("kind", kind.dbValue())
                .param("tradeId", tradeId)
                .param("createdAt", Timestamp.from(clock.instant())));
    }

    // 행 하나를 넣는다. 판정과 겹친 탈퇴, 매물 삭제는 그 행만 건너뛴다
    private boolean insert(JdbcClient.StatementSpec statement) {
        try {
            return statement.update() == 1;
        } catch (DataIntegrityViolationException e) {
            if (isDeletedReference(e)) {
                return false;
            }
            throw e;
        }
    }

    // 메시지 문장이 아니라 서버가 보낸 제약 필드로 읽는다
    private static boolean isDeletedReference(DataIntegrityViolationException e) {
        return e.getMostSpecificCause() instanceof PSQLException psql
                && "23503".equals(psql.getSQLState())
                && psql.getServerErrorMessage() != null
                && psql.getServerErrorMessage().getConstraint() instanceof String constraint
                && (constraint.equals("notification_delivery_user_id_fkey")
                        || constraint.equals("notification_delivery_listing_id_fkey"));
    }
}
