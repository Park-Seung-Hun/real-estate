package estate.trade.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import estate.support.Complexes;
import estate.support.LoginIntegrationTest;
import estate.trade.query.TradeQueries.LatestTrade;

/**
 * T020 단지별 최근 실거래 한 건(research R4, FR-003). 거래 번호 순서와 계약일 순서를 섞어 넣어,
 * 번호나 넣은 순서만으로 고르는 구현이 통과하지 않게 한다.
 */
@LoginIntegrationTest
class LatestTradeTest {

    private static final LocalDate EARLY = LocalDate.of(2026, 3, 5);
    private static final LocalDate LATE = LocalDate.of(2026, 9, 12);

    @Autowired
    TradeQueries queries;
    @Autowired
    JdbcClient jdbc;

    Complexes complexes;

    @BeforeEach
    void setUp() {
        complexes = new Complexes(jdbc);
    }

    @Test
    @DisplayName("계약일이 가장 늦은 거래가 해제 거래이면 그 거래를 면적, 금액, 해제 여부와 함께 준다")
    void latestCanceledTradeIsReturned() {
        long complex = complexes.complex("예시마을 1단지");
        complexes.trade(complex, LATE, 3, "84.97", 92000, true, 1);
        complexes.trade(complex, EARLY, 9, "59.98", 99000, false, 1);

        assertLatest(latestOf(complex), LATE, "84.97", 92000, true);
    }

    @Test
    @DisplayName("건수 0 거래는 계약일이 가장 늦어도 빠지고, 건수 0 거래만 있는 단지는 결과에 없다")
    void zeroCountTradeIsExcluded() {
        long mixed = complexes.complex("예시마을 1단지");
        long onlyZero = complexes.complex("예시마을 2단지");
        complexes.trade(mixed, EARLY, 3, "84.97", 90000, false, 1);
        complexes.trade(mixed, LATE, 4, "84.97", 95000, false, 0);
        complexes.trade(onlyZero, LATE, 5, "84.97", 95000, false, 0);

        Map<Long, LatestTrade> latest = queries.latestByComplex(List.of(mixed, onlyZero));

        assertThat(latest).containsOnlyKeys(mixed);
        assertLatest(latest.get(mixed), EARLY, "84.97", 90000, false);
    }

    @Test
    @DisplayName("거래가 없는 단지는 결과에 없다")
    void complexWithoutTradeIsAbsent() {
        long traded = complexes.complex("예시마을 1단지");
        long empty = complexes.complex("예시마을 2단지");
        complexes.trade(traded, LATE, 3, "84.97", 92000, false, 1);

        assertThat(queries.latestByComplex(List.of(traded, empty))).containsOnlyKeys(traded);
    }

    @Test
    @DisplayName("5년 조건이 없어 5년보다 오래된 거래만 있는 단지도 결과에 있다")
    void oldTradeIsStillReturned() {
        long complex = complexes.complex("예시마을 1단지");
        LocalDate old = LocalDate.of(2012, 4, 1);
        complexes.trade(complex, old, 3, "84.97", 50000, false, 1);

        assertLatest(latestOf(complex), old, "84.97", 50000, false);
    }

    @Test
    @DisplayName("계약일이 같으면 번호가 큰 거래를 주고, 번호가 더 커도 계약일이 이른 거래는 고르지 않는다")
    void sameDateIsDecidedByLargerId() {
        long complex = complexes.complex("예시마을 1단지");
        complexes.trade(complex, LATE, 20, "84.97", 99000, false, 1);
        complexes.trade(complex, LATE, 2, "59.98", 70000, false, 1);
        complexes.trade(complex, EARLY, 11, "84.97", 80000, false, 1);

        assertLatest(latestOf(complex), LATE, "59.98", 70000, false);
    }

    @Test
    @DisplayName("여러 단지를 한 번에 단지마다 한 건씩 주고, 묻지 않은 단지는 결과에 없다")
    void severalComplexesAtOnce() {
        long first = complexes.complex("예시마을 1단지");
        long second = complexes.complex("예시마을 2단지");
        long unasked = complexes.complex("예시마을 3단지");
        complexes.trade(second, LATE, 3, "59.98", 70000, false, 1);
        complexes.trade(first, EARLY, 4, "84.97", 90000, false, 1);
        complexes.trade(unasked, LATE, 5, "84.97", 88000, false, 1);
        complexes.trade(second, EARLY, 6, "59.98", 60000, false, 1);
        assertThat(queries.latestByComplex(List.of(unasked))).containsOnlyKeys(unasked);

        Map<Long, LatestTrade> latest = queries.latestByComplex(List.of(second, first));

        assertThat(latest).containsOnlyKeys(first, second);
        assertLatest(latest.get(first), EARLY, "84.97", 90000, false);
        assertLatest(latest.get(second), LATE, "59.98", 70000, false);
    }

    @Test
    @DisplayName("단지 번호를 하나도 주지 않으면 거래가 있어도 빈 결과다")
    void emptyIdsGiveEmptyResult() {
        long complex = complexes.complex("예시마을 1단지");
        complexes.trade(complex, LATE, 3, "84.97", 92000, false, 1);

        assertThat(queries.latestByComplex(List.of())).isEmpty();
    }

    @Test
    @DisplayName("전용면적은 소수 둘째 자리로 반올림한 값이다")
    void areaIsRoundedToTwoDecimals() {
        long down = complexes.complex("예시마을 1단지");
        long up = complexes.complex("예시마을 2단지");
        complexes.trade(down, LATE, 3, "59.9832", 71000, false, 1);
        complexes.trade(up, LATE, 3, "84.9962", 92000, false, 1);

        Map<Long, LatestTrade> latest = queries.latestByComplex(List.of(down, up));

        assertThat(latest.get(down).exclusiveArea()).isEqualByComparingTo("59.98");
        assertThat(latest.get(up).exclusiveArea()).isEqualByComparingTo("85.00");
    }

    private LatestTrade latestOf(long complexId) {
        Map<Long, LatestTrade> latest = queries.latestByComplex(List.of(complexId));
        assertThat(latest).containsOnlyKeys(complexId);
        return latest.get(complexId);
    }

    private static void assertLatest(LatestTrade trade, LocalDate dealDate, String area, long amount, boolean canceled) {
        assertThat(trade.dealDate()).isEqualTo(dealDate);
        assertThat(trade.exclusiveArea()).isEqualByComparingTo(area);
        assertThat(trade.amount()).isEqualTo(amount);
        assertThat(trade.canceled()).isEqualTo(canceled);
    }
}
