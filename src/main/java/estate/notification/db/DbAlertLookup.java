package estate.notification.db;

import java.time.LocalDate;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import estate.notification.port.AlertLookup;
import estate.notification.port.Recipient;
import estate.notification.port.TradeDetail;

@Component
public class DbAlertLookup implements AlertLookup {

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
}
