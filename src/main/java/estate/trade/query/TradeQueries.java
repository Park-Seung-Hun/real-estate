package estate.trade.query;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

import estate.common.web.Problem;
import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;

/** 다른 모듈이 쓰는 실거래 조회(research R4). {@code trade} 테이블을 읽기만 한다. */
@Component
public class TradeQueries {

    public record LatestTrade(LocalDate dealDate, BigDecimal exclusiveArea, long amount, boolean canceled) {
    }

    public record Trade(long tradeId, LocalDate dealDate, int floor, BigDecimal exclusiveArea, long amount,
            boolean canceled, int sameKeyCount) {
    }

    /** nextCursor는 다음 페이지가 없으면 null이다. */
    public record Page(List<Trade> items, String nextCursor) {
    }

    private record Row(long complexId, LatestTrade trade) {
    }

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final int DEFAULT_LIMIT = 20;
    private static final int MAX_LIMIT = 50;

    private final JdbcClient jdbc;
    private final Clock clock;

    public TradeQueries(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** 단지의 거래에 나온 전용면적 구분. 작은 것부터이고 5년 조건은 없다. */
    public List<BigDecimal> areas(long complexId) {
        return jdbc.sql("""
                select distinct round(exclusive_area, 2) as area
                from trade
                where complex_id = :id and same_key_count > 0
                order by 1""")
                .param("id", complexId)
                .query(BigDecimal.class)
                .list();
    }

    /** 고른 면적의 최근 5년 거래 한 페이지. 인자는 질의 값 그대로이고(없으면 null) 틀리면 400이다. */
    public Page page(long complexId, String area, String limit, String cursor) {
        BigDecimal selected = parseArea(area);
        int size = parseLimit(limit);
        TradeCursor after = cursor == null ? null : TradeCursor.decode(cursor)
                .orElseThrow(() -> invalid("cursor", "이어 볼 위치가 올바르지 않습니다."));
        var query = jdbc.sql("""
                select id, deal_date, floor, round(exclusive_area, 2) as exclusive_area, amount, canceled, same_key_count
                from trade
                where complex_id = :id and round(exclusive_area, 2) = :area and same_key_count > 0
                  and deal_date >= :since
                """ + (after == null ? "" : "  and (deal_date, id) < (:date, :tradeId)\n") + """
                order by deal_date desc, id desc
                limit :rows""")
                .param("id", complexId)
                .param("area", selected)
                .param("since", LocalDate.ofInstant(clock.instant(), SEOUL).minusYears(5))
                // 다음 페이지가 있는지 보려고 하나 더 읽는다
                .param("rows", size + 1);
        if (after != null) {
            query = query.param("date", after.dealDate()).param("tradeId", after.tradeId());
        }
        List<Trade> rows = query.query((rs, n) -> new Trade(rs.getLong("id"), rs.getObject("deal_date", LocalDate.class),
                        rs.getInt("floor"), rs.getBigDecimal("exclusive_area"), rs.getLong("amount"),
                        rs.getBoolean("canceled"), rs.getInt("same_key_count")))
                .list();
        if (rows.size() <= size) {
            return new Page(rows, null);
        }
        List<Trade> items = rows.subList(0, size);
        Trade last = items.getLast();
        return new Page(items, new TradeCursor(last.dealDate(), last.tradeId()).encode());
    }

    private static BigDecimal parseArea(String value) {
        if (value == null || !value.matches("[0-9]{1,3}(\\.[0-9]{1,2})?")) {
            throw invalid("area", "전용면적은 소수 둘째 자리까지의 숫자로 보내 주세요.");
        }
        return new BigDecimal(value);
    }

    private static int parseLimit(String value) {
        if (value == null) {
            return DEFAULT_LIMIT;
        }
        int limit = value.matches("[0-9]{1,2}") ? Integer.parseInt(value) : 0;
        if (limit < 1 || limit > MAX_LIMIT) {
            throw invalid("limit", "한 번에 받을 수는 1부터 50까지의 정수입니다.");
        }
        return limit;
    }

    private static ProblemException invalid(String pointer, String detail) {
        return new ProblemException(ProblemCode.VALIDATION_FAILED, List.of(new Problem.FieldError(pointer, detail)));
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
