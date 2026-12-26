package estate.notification.db;

import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import estate.notification.port.AlertLookup;
import estate.notification.port.Recipient;
import estate.notification.port.TradeDetail;
import estate.notification.port.VisitDetail;
import estate.notification.port.VisitTarget;

@Component
public class DbAlertLookup implements AlertLookup {

    // 방문 알림의 두 조회가 함께 사용한다. 구성원은 그 단지를 둔 가구가 아니라 매물의 가구를 기준으로 잇는다
    private static final String VISIT_JOIN = """
            from listing l
            join interest_complex i on i.household_id = l.household_id and i.complex_id = l.complex_id
            join household_member m on m.household_id = l.household_id
            join "user" u on u.id = m.user_id
            """;

    private final JdbcClient jdbc;

    public DbAlertLookup(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<Recipient> recipients(long complexId) {
        return jdbc.sql("""
                select u.id, u.email_verified, m.joined_at, i.added_at
                from interest_complex i
                join household_member m on m.household_id = i.household_id
                join "user" u on u.id = m.user_id
                where i.complex_id = :complexId
                order by u.id""")
                .param("complexId", complexId)
                .query((rs, n) -> new Recipient(rs.getLong("id"), rs.getBoolean("email_verified"),
                        rs.getTimestamp("joined_at").toInstant(), rs.getTimestamp("added_at").toInstant()))
                .list();
    }

    @Override
    public TradeDetail trade(long tradeId) {
        return jdbc.sql("""
                select t.complex_id, c.name, t.deal_date, t.exclusive_area, t.floor, t.amount, t.first_seen_at
                from trade t
                join complex c on c.id = t.complex_id
                where t.id = :tradeId""")
                .param("tradeId", tradeId)
                .query((rs, n) -> new TradeDetail(rs.getLong("complex_id"), rs.getString("name"),
                        rs.getObject("deal_date", LocalDate.class), rs.getBigDecimal("exclusive_area"), rs.getInt("floor"),
                        rs.getLong("amount"), rs.getTimestamp("first_seen_at").toInstant()))
                .single();
    }

    @Override
    public byte[] loginEmail(long userId) {
        // 보내기 전 확인 뒤에 검증되지 않은 주소로 바뀌었으면 그 주소를 주지 않는다(research R7)
        return jdbc.sql("select login_email from \"user\" where id = :userId and email_verified")
                .param("userId", userId)
                .query((rs, n) -> rs.getBytes("login_email"))
                .single();
    }

    @Override
    public List<VisitTarget> visitTargets(Instant after, Instant until) {
        return jdbc.sql("select l.id, u.id as user_id, l.visit_at, u.email_verified\n" + VISIT_JOIN + """
                where l.visit_at > :after and l.visit_at <= :until
                order by l.visit_at, l.id, u.id""")
                .param("after", Timestamp.from(after))
                .param("until", Timestamp.from(until))
                .query((rs, n) -> new VisitTarget(rs.getLong("id"), rs.getLong("user_id"),
                        rs.getTimestamp("visit_at").toInstant(), rs.getBoolean("email_verified")))
                .list();
    }

    @Override
    public Optional<VisitDetail> visit(long listingId, long userId) {
        return jdbc.sql("select c.id, c.name, l.visit_at, u.email_verified\n" + VISIT_JOIN + """
                join complex c on c.id = l.complex_id
                where l.id = :listingId and u.id = :userId""")
                .param("listingId", listingId)
                .param("userId", userId)
                .query((rs, n) -> {
                    Timestamp visitAt = rs.getTimestamp("visit_at");
                    return new VisitDetail(rs.getLong("id"), rs.getString("name"),
                            visitAt == null ? null : visitAt.toInstant(), rs.getBoolean("email_verified"));
                })
                .optional();
    }
}
