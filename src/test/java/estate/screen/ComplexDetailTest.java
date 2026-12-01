package estate.screen;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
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
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * T034 US2 단지 상세, 실거래 목록, 관심 단지 추가와 빼기(FR-005~FR-011, contracts/openapi.yaml).
 * 커서 경계와 질의 값 400은 TradeCursorSecurityTest, 잠금 순서와 404 응답 순서는 listing/security의 다른 테스트가 본다.
 * 매물이 있는 관심 단지의 상세는 부르지 않는다(매물 요약은 US3 몫).
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class ComplexDetailTest {

    private static final String ORIGIN = "https://localhost";
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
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
        LocalDate today = freezeToday();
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
        Standard s = complexes.standard(freezeToday());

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
        LocalDate today = freezeToday();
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
        LocalDate today = freezeToday();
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
        interest(world.householdA(), complex);

        assertInterestWithoutListings(detail(world.memberA(), complex));
        assertNotInterest(detail(world.ownerB(), complex));
    }

    @Test
    @DisplayName("US2-7 FR-010: 임장 후보로 추가하면 204이고 added_at은 그 시각이며 두 구성원의 상세가 관심 단지의 모습이다")
    void addMakesInterestComplex() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        assertNotInterest(detail(world.ownerA(), complex));
        Instant now = freezeLater(60);

        assertThat(add(world.ownerA(), complex)).isEqualTo(204);

        assertThat(addedAt(world.householdA(), complex)).containsExactly(now);
        assertInterestWithoutListings(detail(world.ownerA(), complex));
        assertInterestWithoutListings(detail(world.memberA(), complex));
        assertThat(addedAt(world.householdB(), complex)).isEmpty();
    }

    @Test
    @DisplayName("US2-9 FR-011: 빼면 204이고 우리 가구의 관심 단지 행만 사라지며 매물과 호가 행은 남고 상세는 관심 단지가 아닌 모습이다")
    void removeKeepsListings() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        interest(world.householdA(), complex);
        interest(world.householdB(), complex);
        long listing = listingWithPrice(world.householdA(), complex);

        assertThat(remove(world.memberA(), complex)).isEqualTo(204);

        assertThat(addedAt(world.householdA(), complex)).isEmpty();
        assertThat(addedAt(world.householdB(), complex)).hasSize(1);
        assertThat(count("listing", "id", listing)).isOne();
        assertThat(count("asking_price", "listing_id", listing)).isOne();
        assertNotInterest(detail(world.ownerA(), complex));
    }

    @Test
    @DisplayName("US2-11 FR-011: 관심 단지인 적 없는 단지와 이미 뺀 단지를 다시 빼도 204이고 빠진 상태다")
    void removeTwiceIsNoContent() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);

        interest(world.householdA(), complex);
        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);
        assertThat(remove(world.memberA(), complex)).isEqualTo(204);

        assertThat(addedAt(world.householdA(), complex)).isEmpty();
    }

    @Test
    @DisplayName("US2-11 FR-010: 같은 단지를 두 번 추가해도 둘 다 204이고 행은 하나이며 시각은 처음 값이다")
    void addTwiceKeepsFirstTime() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        Instant first = freezeLater(60);
        assertThat(add(world.ownerA(), complex)).isEqualTo(204);
        freezeLater(60);

        assertThat(add(world.memberA(), complex)).isEqualTo(204);

        assertThat(addedAt(world.householdA(), complex)).containsExactly(first);
    }

    @Test
    @DisplayName("FR-011: 뺐다가 다시 추가하면 added_at은 다시 추가한 시각이다")
    void readdUsesNewTime() throws Exception {
        long complex = complexes.complex("예시마을 4단지");
        freezeLater(60);
        assertThat(add(world.ownerA(), complex)).isEqualTo(204);
        assertThat(remove(world.ownerA(), complex)).isEqualTo(204);
        Instant again = freezeLater(60);

        assertThat(add(world.ownerA(), complex)).isEqualTo(204);

        assertThat(addedAt(world.householdA(), complex)).containsExactly(again);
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

    private LocalDate freezeToday() {
        Instant now = clock.instant();
        clock.freezeAt(now);
        return LocalDate.ofInstant(now, SEOUL);
    }

    /** 시계를 앞으로 옮겨 초 단위 시각에 멈춘다(세션 만료 계산 때문에 뒤로 옮기지 않는다). */
    private Instant freezeLater(long seconds) {
        Instant at = clock.instant().plusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS);
        clock.freezeAt(at);
        return at;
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

    private int add(Person person, long complexId) throws Exception {
        return status(put("/api/v1/household/interest-complexes/" + complexId), person);
    }

    private int remove(Person person, long complexId) throws Exception {
        return status(delete("/api/v1/household/interest-complexes/" + complexId), person);
    }

    private int status(MockHttpServletRequestBuilder builder, Person person) throws Exception {
        return mvc.perform(secure(builder, person).header(HttpHeaders.ORIGIN, ORIGIN)).andReturn().getResponse()
                .getStatus();
    }

    private static MockHttpServletRequestBuilder secure(MockHttpServletRequestBuilder builder, Person person) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        }).cookie(person.cookie());
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private void interest(long householdId, long complexId) {
        jdbc.sql("insert into interest_complex (household_id, complex_id, added_at) values (:h, :c, now())")
                .param("h", householdId).param("c", complexId).update();
    }

    private List<Instant> addedAt(long householdId, long complexId) {
        return jdbc.sql("select added_at from interest_complex where household_id = :h and complex_id = :c")
                .param("h", householdId).param("c", complexId).query(Timestamp.class).list().stream()
                .map(Timestamp::toInstant).toList();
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
