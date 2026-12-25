package estate.trade.query;

import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.simple.JdbcClient;

import estate.support.Complexes;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.trade.query.TradeQueries.RecentTrade;
import estate.trade.query.TradeQueries.Trend;
import estate.trade.query.TradeQueries.TrendItem;

/**
 * 해제된 거래를 뺀 유효한 거래 조회(006 research R3, FR-008, FR-009, FR-012). 규칙과 경계는 {@code recentValid}에서 모두 보고
 * {@code trend}는 대표 사례만 본다. 시각은 UTC로는 아직 전날인 한국 시간 2026-12-25 0시 30분에 멈춘다.
 */
@LoginIntegrationTest
class ValidTradeTest {

    private static final Instant NOW = Instant.parse("2026-12-24T15:30:00Z");
    private static final LocalDate TODAY = LocalDate.of(2026, 12, 25);
    private static final LocalDate FIVE_YEARS_AGO = LocalDate.of(2021, 12, 25);
    private static final LocalDate EARLY = LocalDate.of(2026, 3, 5);
    private static final LocalDate LATE = LocalDate.of(2026, 9, 12);
    private static final BigDecimal AREA = new BigDecimal("84.97");

    @Autowired
    TradeQueries queries;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    MutableClock clock;

    Complexes complexes;

    @BeforeEach
    void setUp() {
        complexes = new Complexes(jdbc);
        clock.freezeAt(NOW);
    }

    @Test
    @DisplayName("006/FR-009 006/SC-003: 해제되지 않은 건수에서 해제된 건수를 뺀 값이 1 이상인 거래만 그 건수로 나온다")
    void canceledCountIsSubtracted() {
        // 건수가 null이면 행이 없고, shown이 0이면 나오지 않는다
        record Row(Integer notCanceled, Integer canceled, int shown) {
        }
        List<Row> table = List.of(new Row(1, null, 1), new Row(1, 1, 0), new Row(3, 1, 2), new Row(3, 2, 1),
                new Row(1, 2, 0), new Row(0, null, 0), new Row(1, 0, 1), new Row(null, 1, 0));

        for (Row row : table) {
            long complex = complexes.complex("예시마을 1단지");
            List<RecentTrade> expected = new ArrayList<>();
            if (row.notCanceled() != null) {
                long id = complexes.trade(complex, LATE, 3, "84.97", 92000, false, row.notCanceled());
                if (row.shown() > 0) {
                    expected.add(new RecentTrade(id, LATE, 3, 92000, row.shown()));
                }
            }
            if (row.canceled() != null) {
                complexes.trade(complex, LATE, 3, "84.97", 92000, true, row.canceled());
            }
            // 조회가 늘 비어도 통과하지 않게 표와 관계없는 유효한 거래를 함께 둔다
            long other = complexes.trade(complex, EARLY, 9, "84.97", 88000, false, 1);
            expected.add(new RecentTrade(other, EARLY, 9, 88000, 1));

            assertThat(queries.recentValid(complex, AREA)).as(row.toString()).isEqualTo(expected);
        }
    }

    @Test
    @DisplayName("006/FR-009: 단지, 계약일, 층, 전용면적, 거래 금액 가운데 하나라도 다른 해제 거래는 짝이 아니다")
    void canceledTradeWithAnyDifferentKeyIsNotPaired() {
        long same = complexes.complex("예시마을 1단지");
        complexes.trade(same, LATE, 3, "84.97", 92000, false, 1);
        assertThat(queries.recentValid(same, AREA)).as("해제 거래를 넣기 전").hasSize(1);
        complexes.trade(same, LATE, 3, "84.97", 92000, true, 1);
        assertThat(queries.recentValid(same, AREA)).as("다섯 항목이 모두 같음").isEmpty();

        long byComplex = complexes.complex("예시마을 2단지");
        long another = complexes.complex("예시마을 3단지");
        assertStaysValid("단지", byComplex, another, LATE, 3, "84.97", 92000);
        long byDate = complexes.complex("예시마을 4단지");
        assertStaysValid("계약일", byDate, byDate, LATE.minusDays(1), 3, "84.97", 92000);
        long byFloor = complexes.complex("예시마을 5단지");
        assertStaysValid("층", byFloor, byFloor, LATE, 4, "84.97", 92000);
        // 반올림하면 같은 면적이지만 식별 키는 반올림하지 않은 값이다
        long byArea = complexes.complex("예시마을 6단지");
        assertStaysValid("전용면적", byArea, byArea, LATE, 3, "84.9701", 92000);
        long byAmount = complexes.complex("예시마을 7단지");
        assertStaysValid("거래 금액", byAmount, byAmount, LATE, 3, "84.97", 92001);
    }

    @Test
    @DisplayName("006/FR-008 006/US2-5 006/US2-7: 반올림한 면적이 같은 거래만 함께 나오고 다른 면적과 다른 단지의 거래는 없다")
    void areaIsComparedAfterRounding() {
        long complex = complexes.complex("예시마을 1단지");
        long another = complexes.complex("예시마을 2단지");
        long rounded = complexes.trade(complex, LATE, 6, "59.9832", 71000, false, 1);
        long plain = complexes.trade(complex, EARLY, 5, "59.98", 70000, false, 1);
        long roundedUp = complexes.trade(complex, LATE, 8, "59.9751", 69000, false, 1);
        complexes.trade(complex, LATE, 9, "59.9856", 73000, false, 1);
        complexes.trade(complex, LATE, 3, "84.97", 92000, false, 1);
        complexes.trade(another, LATE, 7, "59.98", 72000, false, 1);

        assertThat(queries.recentValid(complex, new BigDecimal("59.98"))).containsExactly(
                new RecentTrade(roundedUp, LATE, 8, 69000, 1),
                new RecentTrade(rounded, LATE, 6, 71000, 1), new RecentTrade(plain, EARLY, 5, 70000, 1));
    }

    @Test
    @DisplayName("006/FR-008 006/FR-009 006/US2-5: 한국 날짜로 5년 전 날과 오늘의 거래는 나오고 그 전날과 내일의 거래는 없다")
    void periodFollowsKoreanDate() {
        long complex = complexes.complex("예시마을 1단지");
        complexes.trade(complex, FIVE_YEARS_AGO.minusDays(1), 1, "84.97", 60000, false, 1);
        long first = complexes.trade(complex, FIVE_YEARS_AGO, 2, "84.97", 61000, false, 1);
        long last = complexes.trade(complex, TODAY, 3, "84.97", 95000, false, 1);
        complexes.trade(complex, TODAY.plusDays(1), 4, "84.97", 96000, false, 1);

        assertThat(queries.recentValid(complex, AREA)).containsExactly(
                new RecentTrade(last, TODAY, 3, 95000, 1), new RecentTrade(first, FIVE_YEARS_AGO, 2, 61000, 1));
    }

    @Test
    @DisplayName("006/FR-008 006/US2-2 006/US2-4 006/US2-8: 해제된 거래와 해제 전 행을 뺀 뒤 계약일과 번호의 내림차순으로 다섯 건이고, 2건인 거래도 한 건으로 센다")
    void latestFiveValidTrades() {
        long complex = complexes.complex("예시마을 1단지");
        LocalDate canceledDate = LocalDate.of(2026, 11, 3);
        // 번호 순서와 계약일 순서를 섞어 넣는다
        long may = complexes.trade(complex, LocalDate.of(2026, 5, 10), 5, "84.97", 85000, false, 1);
        long lateFirst = complexes.trade(complex, LATE, 12, "84.97", 93000, false, 1);
        complexes.trade(complex, EARLY, 3, "84.97", 83000, false, 1);
        complexes.trade(complex, canceledDate, 8, "84.97", 97000, false, 1);
        long august = complexes.trade(complex, LocalDate.of(2026, 8, 3), 7, "84.97", 90500, false, 2);
        long lateSecond = complexes.trade(complex, LATE, 2, "84.97", 92000, false, 1);
        complexes.trade(complex, canceledDate, 8, "84.97", 97000, true, 1);
        long july = complexes.trade(complex, LocalDate.of(2026, 7, 21), 9, "84.97", 89000, false, 1);

        assertThat(queries.recentValid(complex, AREA)).containsExactly(
                new RecentTrade(lateSecond, LATE, 2, 92000, 1),
                new RecentTrade(lateFirst, LATE, 12, 93000, 1),
                new RecentTrade(august, LocalDate.of(2026, 8, 3), 7, 90500, 2),
                new RecentTrade(july, LocalDate.of(2026, 7, 21), 9, 89000, 1),
                new RecentTrade(may, LocalDate.of(2026, 5, 10), 5, 85000, 1));
    }

    @Test
    @DisplayName("006/FR-008 006/US2-2: 유효한 거래가 둘뿐이면 둘이고 없으면 빈 목록이다")
    void fewerThanFiveTrades() {
        long two = complexes.complex("예시마을 1단지");
        long none = complexes.complex("예시마을 2단지");
        long early = complexes.trade(two, EARLY, 5, "84.97", 85000, false, 1);
        long late = complexes.trade(two, LATE, 12, "84.97", 93000, false, 1);

        assertThat(queries.recentValid(two, AREA)).extracting(RecentTrade::tradeId).containsExactly(late, early);
        assertThat(queries.recentValid(none, AREA)).isEmpty();
    }

    @Test
    @DisplayName("006/FR-012 006/SC-006: 추이는 유효한 거래 전부를 계약일과 번호의 오름차순으로 주고 기간은 5년 전 날부터 오늘까지다")
    void trendHasEveryValidTradeInAscendingOrder() {
        long complex = complexes.complex("예시마을 1단지");
        // TrendItem에 번호가 없어 같은 날의 두 거래는 금액으로 가린다
        complexes.trade(complex, LocalDate.of(2026, 5, 10), 5, "84.97", 85000, false, 1);
        complexes.trade(complex, LATE, 12, "84.97", 93000, false, 1);
        complexes.trade(complex, EARLY, 3, "84.97", 83000, false, 1);
        complexes.trade(complex, LocalDate.of(2026, 8, 3), 7, "84.97", 90500, false, 1);
        complexes.trade(complex, LATE, 2, "84.97", 92000, false, 1);
        complexes.trade(complex, LocalDate.of(2026, 7, 21), 9, "84.97", 89000, false, 1);

        assertThat(queries.trend(complex, "84.97")).isEqualTo(new Trend(FIVE_YEARS_AGO, TODAY, List.of(
                new TrendItem(EARLY, 83000, 1),
                new TrendItem(LocalDate.of(2026, 5, 10), 85000, 1),
                new TrendItem(LocalDate.of(2026, 7, 21), 89000, 1),
                new TrendItem(LocalDate.of(2026, 8, 3), 90500, 1),
                new TrendItem(LATE, 93000, 1),
                new TrendItem(LATE, 92000, 1))));
    }

    @Test
    @DisplayName("006/US3-4 006/SC-006: 추이도 3건 가운데 1건이 해제된 거래를 2건으로 준다")
    void trendSubtractsCanceledCount() {
        long complex = complexes.complex("예시마을 1단지");
        complexes.trade(complex, LATE, 3, "84.97", 92000, false, 3);
        complexes.trade(complex, LATE, 3, "84.97", 92000, true, 1);

        assertThat(queries.trend(complex, "84.97").items()).containsExactly(new TrendItem(LATE, 92000, 2));
    }

    @Test
    @DisplayName("006/FR-012: 거래가 없는 면적의 추이는 빈 목록이고 기간은 그대로 있다")
    void trendWithoutTradeKeepsPeriod() {
        long complex = complexes.complex("예시마을 1단지");
        complexes.trade(complex, LATE, 3, "84.97", 92000, false, 1);

        assertThat(queries.trend(complex, "59.98")).isEqualTo(new Trend(FIVE_YEARS_AGO, TODAY, List.of()));
    }

    /** 해제되지 않은 거래(LATE, 3층, 84.97, 92000) 1건과 주어진 해제 거래 1건을 넣어도 앞의 거래가 1건으로 남는다. */
    private void assertStaysValid(String different, long complexId, long canceledComplexId, LocalDate dealDate, int floor,
            String area, long amount) {
        long id = complexes.trade(complexId, LATE, 3, "84.97", 92000, false, 1);
        complexes.trade(canceledComplexId, dealDate, floor, area, amount, true, 1);

        assertThat(queries.recentValid(complexId, AREA)).as(different + "만 다름")
                .containsExactly(new RecentTrade(id, LATE, 3, 92000, 1));
    }
}
