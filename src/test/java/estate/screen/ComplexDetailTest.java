package estate.screen;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.Complexes.Standard;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;

/**
 * T034 US2 단지 상세, 실거래 목록, 관심 단지 추가와 빼기(FR-005~FR-011, contracts/openapi.yaml).
 * 커서 경계와 질의 값 400은 TradeCursorSecurityTest, 잠금 순서와 404 응답 순서는 listing/security의 다른 테스트가 본다.
 * 매물이 있는 관심 단지의 상세는 부르지 않는다(매물 요약은 US3 몫).
 * 006 T032 US3 실거래 추이(006 contracts/openapi.yaml). 유효한 거래의 규칙과 기간 경계는 ValidTradeTest가 본다.
 * 007 T055 남은 기록 수(007 contracts/openapi.yaml). 이 사례는 관심 단지의 상세도 부르므로 매물을 API로 등록한다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class ComplexDetailTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    Complexes complexes;
    World world;

    @BeforeEach
    void setUp() throws Exception {
        complexes = new Complexes(jdbc);
        world = new Households(mvc, jdbc, sessions).world();
    }

    @Test
    @DisplayName("US2-1 FR-005 US2-6 FR-008: 상세는 계약의 필드를 모두 담고, 면적은 둘째 자리로 반올림해 작은 것부터 하나씩이며, 건수 0뿐인 면적은 빠지고 5년보다 오래된 거래뿐인 면적은 남는다")
    void detailFieldsAndAreas() throws Exception {
        LocalDate today = clock.freezeToday();
        Standard s = complexes.standard(today);
        complexes.trade(s.complexId(), today.minusDays(3), 2, "49.5", 50000, false, 0);
        complexes.trade(s.complexId(), today.minusYears(6), 2, "135.00", 99000, false, 1);

        JsonNode body = detail(world.ownerA(), s.complexId());

        assertThat(body.propertyNames()).contains("complexId", "name", "address", "areas", "interest", "listings",
                "remainingListingCount");
        assertThat(body.get("complexId").isIntegralNumber()).isTrue();
        assertThat(body.get("complexId").longValue()).isEqualTo(s.complexId());
        assertThat(body.get("name").stringValue()).isEqualTo("예시마을 1단지");
        assertThat(body.get("address").stringValue()).isEqualTo("예시동 123-4");
        assertThat(areas(body)).containsExactly("59.98", "84.97", "135");
        assertNotInterest(body);
        assertThat(body.get("remainingListingCount").isIntegralNumber()).isTrue();
        assertThat(body.get("remainingListingCount").intValue()).isZero();
    }

    @Test
    @DisplayName("US2-1 R2: 지번이 없는 단지의 주소는 법정동뿐이고, 거래가 없으면 면적 구분은 빈 배열이다")
    void addressWithoutJibun() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        jdbc.sql("update complex set jibun = null where id = :id").param("id", complex).update();

        JsonNode body = detail(world.ownerA(), complex);

        assertThat(body.get("address").stringValue()).isEqualTo("예시동");
        assertThat(body.get("areas").isArray()).isTrue();
        assertThat(body.get("areas").size()).isZero();
    }

    @Test
    @DisplayName("US2-2 US2-5 FR-006: limit이 없으면 처음 20건이고 다음 5건이 이어지며 5년보다 오래된 거래는 없고, 커서 없이 다른 면적을 요청하면 그 면적의 처음부터다")
    void tradesTwentyThenRest() throws Exception {
        Standard s = complexes.standard(clock.freezeToday());

        JsonNode first = trades(world.ownerA(), s.complexId(), "84.97", null);
        assertThat(tradeIds(first)).containsExactlyElementsOf(s.listed84().subList(0, 20));
        assertThat(first.get("nextCursor").isString()).isTrue();

        JsonNode second = trades(world.ownerA(), s.complexId(), "84.97", first.get("nextCursor").stringValue());
        assertThat(tradeIds(second)).containsExactlyElementsOf(s.listed84().subList(20, 25)).doesNotContain(s.old());
        assertThat(second.has("nextCursor")).isTrue();
        assertThat(second.get("nextCursor").isNull()).isTrue();

        JsonNode other = trades(world.ownerA(), s.complexId(), "59.98", null);
        assertThat(tradeIds(other)).containsExactly(s.plain5998(), s.rounded5998());
        assertThat(other.get("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("US2-2 US2-3 FR-006 FR-007: 거래 항목은 번호, 계약일, 층, 전용면적, 금액, 해제 여부, 건수를 담고 해제 거래도 목록에 있으며 건수 0 거래는 없다")
    void tradeItemFields() throws Exception {
        LocalDate today = clock.freezeToday();
        long complex = complexes.complex("예시마을 4단지");
        long third = complexes.trade(complex, today.minusDays(30), 3, "59.9832", 125000, false, 3);
        long canceled = complexes.trade(complex, today.minusDays(20), 12, "59.98", 68000, true, 1);
        complexes.trade(complex, today.minusDays(10), 7, "59.98", 69000, false, 0);
        long latest = complexes.trade(complex, today.minusDays(5), 21, "59.98", 92000, false, 1);

        JsonNode page = trades(world.ownerA(), complex, "59.98", null);

        assertThat(tradeIds(page)).containsExactly(latest, canceled, third);
        assertTrade(page.get("items").get(0), today.minusDays(5), 21, 92000, false, 1);
        assertTrade(page.get("items").get(1), today.minusDays(20), 12, 68000, true, 1);
        assertTrade(page.get("items").get(2), today.minusDays(30), 3, 125000, false, 3);
    }

    @Test
    @DisplayName("US2-4: 5년 안 거래가 없는 면적은 면적 구분에 있고 실거래 목록은 빈 배열에 nextCursor null이다")
    void areaWithoutRecentTrades() throws Exception {
        LocalDate today = clock.freezeToday();
        long complex = complexes.complex("예시마을 4단지");
        complexes.trade(complex, today.minusYears(6), 2, "135.00", 99000, false, 1);
        assertThat(areas(detail(world.ownerA(), complex))).containsExactly("135");

        JsonNode page = trades(world.ownerA(), complex, "135", null);

        assertThat(page.get("items").isArray()).isTrue();
        assertThat(page.get("items").size()).isZero();
        assertThat(page.has("nextCursor")).isTrue();
        assertThat(page.get("nextCursor").isNull()).isTrue();
    }

    @Test
    @DisplayName("US2-6 FR-009: 우리 가구의 관심 단지이면 interest true, 매물이 없으면 listings는 빈 배열이고 남은 매물 수는 0이다")
    void interestDetailWithoutListings() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        complexes.interest(world.householdA(), complex);

        assertInterestWithoutListings(detail(world.memberA(), complex));
        assertNotInterest(detail(world.ownerB(), complex));
    }

    @Test
    @DisplayName("US2-7 FR-010: 임장 후보로 추가하면 204이고 added_at은 그 시각이며 두 구성원의 상세가 관심 단지의 모습이다")
    void addMakesInterestComplex() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        assertNotInterest(detail(world.ownerA(), complex));
        Instant now = clock.freezeLater(60);

        assertThat(add(world.ownerA(), complex)).isEqualTo(204);

        assertThat(complexes.addedAt(world.householdA(), complex)).containsExactly(now);
        assertInterestWithoutListings(detail(world.ownerA(), complex));
        assertInterestWithoutListings(detail(world.memberA(), complex));
        assertThat(complexes.addedAt(world.householdB(), complex)).isEmpty();
    }

    @Test
    @DisplayName("US2-9 FR-011: 빼면 204이고 우리 가구의 관심 단지 행만 사라지며 매물과 호가 행은 남고 상세는 관심 단지가 아닌 모습이다")
    void removeKeepsListings() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        complexes.interest(world.householdA(), complex);
        complexes.interest(world.householdB(), complex);
        long listing = listingWithPrice(world.householdA(), complex);

        assertThat(remove(world.memberA(), complex)).isEqualTo(204);

        assertThat(complexes.addedAt(world.householdA(), complex)).isEmpty();
        assertThat(complexes.addedAt(world.householdB(), complex)).hasSize(1);
        assertThat(count("listing", "id", listing)).isOne();
        assertThat(count("asking_price", "listing_id", listing)).isOne();
        assertNotInterest(detail(world.ownerA(), complex));
    }

    @Test
    @DisplayName("US2-11 FR-011: 관심 단지인 적 없는 단지와 이미 뺀 단지를 다시 빼도 204이고 빠진 상태다")
    void removeTwiceIsNoContent() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);

        complexes.interest(world.householdA(), complex);
        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);
        assertThat(remove(world.memberA(), complex)).isEqualTo(204);

        assertThat(complexes.addedAt(world.householdA(), complex)).isEmpty();
    }

    @Test
    @DisplayName("US2-11 FR-010: 같은 단지를 두 번 추가해도 둘 다 204이고 행은 하나이며 시각은 처음 값이다")
    void addTwiceKeepsFirstTime() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        Instant first = clock.freezeLater(60);
        assertThat(add(world.ownerA(), complex)).isEqualTo(204);
        clock.freezeLater(60);

        assertThat(add(world.memberA(), complex)).isEqualTo(204);

        assertThat(complexes.addedAt(world.householdA(), complex)).containsExactly(first);
    }

    @Test
    @DisplayName("US2-13: 없는 단지 번호의 상세와 실거래 목록은 404 NOT_FOUND이고 있는 단지는 200이다")
    void unknownComplexIsNotFound() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        detail(world.ownerA(), complex);
        trades(world.ownerA(), complex, "84.97", null);
        long unknown = complex + 1_000_000;

        for (String path : new String[] {"/api/v1/complexes/" + unknown,
                "/api/v1/complexes/" + unknown + "/trades?area=84.97"}) {
            MvcResult result = mvc.perform(secure(get(path), world.ownerA())).andReturn();
            assertThat(result.getResponse().getStatus()).as(path).isEqualTo(404);
            assertThat(json(result).path("code").stringValue()).as(path).isEqualTo("NOT_FOUND");
        }
    }

    @Test
    @DisplayName("006/US3-1 006/SC-006: 추이는 계약의 필드만 담고, 고른 면적의 유효한 거래 24건이 계약일이 이른 것부터 건수와 함께 나오며, 기간은 5년 전 날부터 오늘까지다")
    void trendFieldsAndOrder() throws Exception {
        LocalDate today = clock.freezeToday();
        Standard s = complexes.standard(today);

        JsonNode body = trend(world.ownerA(), s.complexId(), "84.97");

        assertThat(body.propertyNames()).containsExactlyInAnyOrder("from", "to", "items");
        assertThat(body.get("from").stringValue()).isEqualTo(today.minusYears(5).toString());
        assertThat(body.get("to").stringValue()).isEqualTo(today.toString());
        List<String> expected = s.listed84().reversed().stream().filter(id -> id != s.canceled())
                .map(id -> dealDate(id) + " 90000 " + (id == s.countTwo() ? 2 : 1)).toList();
        assertThat(expected).hasSize(24);
        assertThat(trendItems(body)).containsExactlyElementsOf(expected);
    }

    @Test
    @DisplayName("006/US3-4: 해제된 거래와 그 해제 전 행은 추이에 없고, 같은 면적의 실거래 목록에는 둘 다 있다")
    void trendWithoutCanceledTrades() throws Exception {
        LocalDate today = clock.freezeToday();
        long complex = complexes.complex("예시마을 4단지");
        long valid = complexes.trade(complex, today.minusDays(30), 3, "59.98", 67000, false, 1);
        long before = complexes.trade(complex, today.minusDays(20), 12, "59.98", 68000, false, 1);
        long canceled = complexes.trade(complex, today.minusDays(20), 12, "59.98", 68000, true, 1);

        assertThat(trendItems(trend(world.ownerA(), complex, "59.98"))).containsExactly(today.minusDays(30) + " 67000 1");
        assertThat(tradeIds(trades(world.ownerA(), complex, "59.98", null))).containsExactlyInAnyOrder(valid, before, canceled);
    }

    @Test
    @DisplayName("006/US3-8 006/FR-012: 관심 단지로 둔 가구와 두지 않은 가구가 같은 추이를 받는다")
    void trendIsSameWithoutInterest() throws Exception {
        LocalDate today = clock.freezeToday();
        long complex = complexes.complex("예시마을 4단지");
        complexes.trade(complex, today.minusDays(30), 3, "59.98", 67000, false, 1);
        complexes.interest(world.householdA(), complex);
        assertInterestWithoutListings(detail(world.ownerA(), complex));
        assertNotInterest(detail(world.ownerB(), complex));

        JsonNode notInterest = trend(world.ownerB(), complex, "59.98");

        assertThat(trendItems(notInterest)).containsExactly(today.minusDays(30) + " 67000 1");
        assertThat(notInterest).isEqualTo(trend(world.ownerA(), complex, "59.98"));
    }

    @Test
    @DisplayName("007/FR-018 007/US4-4: 매물 둘에 두 구성원의 기록과 작성자가 비워진 기록이 있는 관심 단지는 남은 기록 수가 0이고, 빼면 두 구성원에게 남은 매물 수 2와 기록 수 3이며(다른 단지와 다른 가구의 기록은 세지 않음), 다시 추가하면 0이고 기록 목록이 그대로다")
    void removedComplexCountsRemainingVisitLogs() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        long otherComplex = complexes.complex("예시마을 5단지");
        LocalDate visitedOn = LocalDate.of(2026, 10, 18);
        String log = VisitLogs.body(visitedOn, List.of(), "가짜 메모", 4);
        long first = ListingWrite.register(mvc, world.ownerA().cookie(), complex, "예시동 1-1");
        long second = ListingWrite.register(mvc, world.memberA().cookie(), complex, "예시동 2-2");
        VisitLogs.create(mvc, world.ownerA().cookie(), first, log);
        VisitLogs.create(mvc, world.memberA().cookie(), first, log);
        new VisitLogs(jdbc).insert(second, null, visitedOn, 2, "나간 사람의 가짜 메모", new LinkedHashMap<>(), Instant.parse("2026-10-19T00:30:00Z"));
        VisitLogs.create(mvc, world.ownerA().cookie(), ListingWrite.register(mvc, world.ownerA().cookie(), otherComplex, "예시동 3-3"), log);
        VisitLogs.create(mvc, world.ownerB().cookie(), ListingWrite.register(mvc, world.ownerB().cookie(), complex, "예시동 4-4"), log);
        JsonNode firstLogs = VisitLogs.list(mvc, world.memberA().cookie(), first);
        JsonNode secondLogs = VisitLogs.list(mvc, world.memberA().cookie(), second);
        assertThat(firstLogs.size()).isEqualTo(2);
        assertThat(secondLogs.size()).isEqualTo(1);
        assertRemaining(detail(world.ownerA(), complex), true, 0, 0);

        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);

        assertRemaining(detail(world.ownerA(), complex), false, 2, 3);
        assertRemaining(detail(world.memberA(), complex), false, 2, 3);

        assertThat(add(world.memberA(), complex)).isEqualTo(204);

        assertRemaining(detail(world.ownerA(), complex), true, 0, 0);
        assertThat(VisitLogs.list(mvc, world.memberA().cookie(), first)).as("다시 추가하면 기록이 그대로").isEqualTo(firstLogs);
        assertThat(VisitLogs.list(mvc, world.memberA().cookie(), second)).isEqualTo(secondLogs);
    }

    @Test
    @DisplayName("007/FR-018 007/US4-4: 기록이 없는 매물 하나가 있는 단지를 빼면 남은 매물 수는 1이고 남은 기록 수는 0이다")
    void removedComplexWithoutVisitLogs() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        ListingWrite.register(mvc, world.ownerA().cookie(), complex, "예시동 1-1");

        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);

        assertRemaining(detail(world.ownerA(), complex), false, 1, 0);
    }

    private static void assertRemaining(JsonNode body, boolean interest, int listingCount, int visitLogCount) {
        assertThat(body.path("interest").booleanValue()).isEqualTo(interest);
        assertThat(body.path("remainingListingCount").intValue()).isEqualTo(listingCount);
        assertThat(body.path("remainingVisitLogCount").isIntegralNumber()).as("remainingVisitLogCount가 정수").isTrue();
        assertThat(body.path("remainingVisitLogCount").intValue()).isEqualTo(visitLogCount);
    }

    private static void assertNotInterest(JsonNode body) {
        assertThat(body.get("interest").isBoolean()).isTrue();
        assertThat(body.get("interest").booleanValue()).isFalse();
        assertThat(body.has("listings")).isTrue();
        assertThat(body.get("listings").isNull()).isTrue();
    }

    private static void assertInterestWithoutListings(JsonNode body) {
        assertThat(body.get("interest").isBoolean()).isTrue();
        assertThat(body.get("interest").booleanValue()).isTrue();
        assertThat(body.get("listings").isArray()).isTrue();
        assertThat(body.get("listings").size()).isZero();
        assertThat(body.get("remainingListingCount").isIntegralNumber()).isTrue();
        assertThat(body.get("remainingListingCount").intValue()).isZero();
    }

    /** 면적은 59.98 단지의 거래다. 항목의 전용면적은 둘째 자리로 반올림한 값이 59.98이면 된다. */
    private static void assertTrade(JsonNode item, LocalDate dealDate, int floor, long amount, boolean canceled,
            int sameKeyCount) {
        assertThat(item.propertyNames()).contains("tradeId", "dealDate", "floor", "exclusiveArea", "amount", "canceled",
                "sameKeyCount");
        assertThat(item.get("dealDate").stringValue()).isEqualTo(dealDate.toString());
        assertThat(item.get("floor").isIntegralNumber()).isTrue();
        assertThat(item.get("floor").intValue()).isEqualTo(floor);
        assertThat(item.get("exclusiveArea").isNumber()).isTrue();
        assertThat(item.get("exclusiveArea").decimalValue().setScale(2, RoundingMode.HALF_UP))
                .isEqualByComparingTo("59.98");
        assertThat(item.get("amount").isIntegralNumber()).isTrue();
        assertThat(item.get("amount").longValue()).isEqualTo(amount);
        assertThat(item.get("canceled").isBoolean()).isTrue();
        assertThat(item.get("canceled").booleanValue()).isEqualTo(canceled);
        assertThat(item.get("sameKeyCount").isIntegralNumber()).isTrue();
        assertThat(item.get("sameKeyCount").intValue()).isEqualTo(sameKeyCount);
    }

    /** 면적 구분을 응답 순서대로, 뒤쪽 0을 없앤 글자로. */
    private static List<String> areas(JsonNode body) {
        List<String> areas = new ArrayList<>();
        for (JsonNode area : body.get("areas")) {
            assertThat(area.isNumber()).isTrue();
            BigDecimal value = area.decimalValue().stripTrailingZeros();
            areas.add(value.toPlainString());
        }
        return areas;
    }

    private static List<Long> tradeIds(JsonNode page) {
        List<Long> ids = new ArrayList<>();
        page.get("items").forEach(item -> ids.add(item.get("tradeId").longValue()));
        return ids;
    }

    private JsonNode detail(Person person, long complexId) throws Exception {
        MvcResult result = mvc.perform(secure(get("/api/v1/complexes/" + complexId), person)).andReturn();
        assertThat(result.getResponse().getStatus()).as("단지 상세").isEqualTo(200);
        return json(result);
    }

    /** limit은 보내지 않는다(없으면 20). */
    private JsonNode trades(Person person, long complexId, String area, String cursor) throws Exception {
        MockHttpServletRequestBuilder builder = secure(get("/api/v1/complexes/" + complexId + "/trades"), person)
                .param("area", area);
        if (cursor != null) {
            builder.param("cursor", cursor);
        }
        MvcResult result = mvc.perform(builder).andReturn();
        assertThat(result.getResponse().getStatus()).as("실거래 목록 area=%s", area).isEqualTo(200);
        return json(result);
    }

    private JsonNode trend(Person person, long complexId, String area) throws Exception {
        MvcResult result = mvc.perform(secure(get("/api/v1/complexes/" + complexId + "/trade-trend"), person).param("area", area))
                .andReturn();
        assertThat(result.getResponse().getStatus()).as("실거래 추이 area=%s", area).isEqualTo(200);
        return json(result);
    }

    /** 추이의 거래를 응답 순서대로 "계약일 금액 건수"로. 필드는 계약의 셋뿐이다(번호와 해제 여부가 없다). */
    private static List<String> trendItems(JsonNode body) {
        List<String> items = new ArrayList<>();
        assertThat(body.get("items").isArray()).isTrue();
        for (JsonNode item : body.get("items")) {
            assertThat(item.propertyNames()).containsExactlyInAnyOrder("dealDate", "amount", "sameKeyCount");
            assertThat(item.get("amount").isIntegralNumber()).isTrue();
            assertThat(item.get("sameKeyCount").isIntegralNumber()).isTrue();
            items.add(item.get("dealDate").stringValue() + " " + item.get("amount").longValue() + " "
                    + item.get("sameKeyCount").intValue());
        }
        return items;
    }

    private LocalDate dealDate(long tradeId) {
        return jdbc.sql("select deal_date from trade where id = :id").param("id", tradeId).query(LocalDate.class).single();
    }

    private int add(Person person, long complexId) throws Exception {
        return status(put("/api/v1/household/interest-complexes/" + complexId), person);
    }

    private int remove(Person person, long complexId) throws Exception {
        return status(delete("/api/v1/household/interest-complexes/" + complexId), person);
    }

    private int status(MockHttpServletRequestBuilder builder, Person person) throws Exception {
        return mvc.perform(write(builder, person)).andReturn().getResponse().getStatus();
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    /** 매물 하나와 호가 하나. 빼기가 지우지 않는지만 보므로 동과 주소는 가짜 바이트다. */
    private long listingWithPrice(long householdId, long complexId) {
        long id = jdbc.sql("select nextval('listing_id_seq')").query(Long.class).single();
        jdbc.sql("""
                insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status)
                values (:id, :h, :c, :dong, 84.97, :address, '검토 중')""")
                .param("id", id).param("h", householdId).param("c", complexId).param("dong", new byte[] {1, 2, 3})
                .param("address", new byte[] {4, 5, 6}).update();
        jdbc.sql("""
                insert into asking_price (id, listing_id, amount, source, checked_on)
                values (nextval('asking_price_id_seq'), :id, 92000, '기타', date '2026-11-30')""")
                .param("id", id).update();
        return id;
    }

    private long count(String table, String column, long id) {
        return jdbc.sql("select count(*) from " + table + " where " + column + " = :id").param("id", id)
                .query(Long.class).single();
    }
}
