package estate.trade.query;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.Collection;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** 다른 모듈이 쓰는 실거래 조회(research R4). {@code trade} 테이블을 읽기만 한다. */
@Component
public class TradeQueries {

    public record LatestTrade(LocalDate dealDate, BigDecimal exclusiveArea, long amount, boolean canceled) {
    }

    private record Row(long complexId, LatestTrade trade) {
    }

    private final JdbcClient jdbc;

    public TradeQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** 단지마다 계약일이 가장 늦은 거래 한 건. 해제 거래를 포함하고, 거래가 없는 단지는 결과에 없다. */
    public Map<Long, LatestTrade> latestByComplex(Collection<Long> complexIds) {
        if (complexIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                select distinct on (complex_id) complex_id, deal_date, round(exclusive_area, 2) as exclusive_area,
                       amount, canceled
                from trade
                where complex_id in (:ids) and same_key_count > 0
                order by complex_id, deal_date desc, id desc""")
                .param("ids", complexIds)
                .query((rs, n) -> new Row(rs.getLong("complex_id"),
                        new LatestTrade(rs.getObject("deal_date", LocalDate.class), rs.getBigDecimal("exclusive_area"),
                                rs.getLong("amount"), rs.getBoolean("canceled"))))
                .list()
                .stream()
                .collect(Collectors.toMap(Row::complexId, Row::trade));
    }
}
