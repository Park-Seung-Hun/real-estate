package estate.notification.db;

import java.sql.Timestamp;
import java.time.Instant;
import java.util.List;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import estate.notification.application.TradeAlertRule;
import estate.notification.port.TradeChange;
import estate.notification.port.TradeChangeSource;

/** 받는 조건은 {@link TradeAlertRule}과 같은 것을 SQL로 한 번 더 적었다(research R4). 함께 바꾼다. */
@Component
public class DbTradeChangeSource implements TradeChangeSource {

    private final JdbcClient jdbc;

    public DbTradeChangeSource(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<TradeChange> changes(Instant now) {
        return jdbc.sql("""
                select h.trade_id, t.complex_id, h.change_type, h.observed_at, t.first_seen_at
                from trade_history h
                join trade t on t.id = h.trade_id
                where h.change_type in ('신규', '해제')
                  and h.observed_at = t.first_seen_at
                  and h.observed_at >= :oldest
                  and exists (
                      select 1
                      from interest_complex i
                      join household_member m on m.household_id = i.household_id
                      join "user" u on u.id = m.user_id
                      join notification_setting s on s.user_id = u.id
                      where i.complex_id = t.complex_id
                        and u.email_verified
                        and h.observed_at > i.added_at
                        and h.observed_at > m.joined_at
                        and h.observed_at > s.trade_alert_on_at
                        and not exists (
                            select 1 from notification_delivery d
                            where d.user_id = u.id and d.trade_id = h.trade_id
                              and d.kind = case h.change_type when '신규' then '거래 신규' else '거래 해제' end))
                order by h.id""")
                .param("oldest", Timestamp.from(TradeAlertRule.oldest(now)))
                .query((rs, n) -> new TradeChange(rs.getLong("trade_id"), rs.getLong("complex_id"),
                        rs.getString("change_type"), rs.getTimestamp("observed_at").toInstant(),
                        rs.getTimestamp("first_seen_at").toInstant()))
                .list();
    }
}
