package estate.listing;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * T045 US3 매물 등록 시나리오와 앞에서 미룬 US1-7, US2-6, US2-8, US2-10(FR-013~FR-016, SC-003). 매물은 모두 API로 만든다.
 * 입력 경계 전체는 ListingBodySecurityTest(T035)가 본다. 단지, 동, 호, 주소는 모두 가짜 값이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class ListingRegisterTest {

    private static final String ORIGIN = "https://localhost";
    private static final String LISTINGS = "/api/v1/household/listings";
    private static final String BLOCK_MESSAGE = "test: asking_price insert blocked";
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

    /** 실패 주입 트리거는 테스트가 중간에 실패해도 남기지 않는다. */
    @AfterEach
    void unblockAskingPrice() {
        jdbc.sql("drop trigger if exists test_block_price_insert on asking_price").update();
        jdbc.sql("drop function if exists test_block_price_insert()").update();
    }

    @Test
    @DisplayName("US3-2 FR-015 FR-016: 등록하면 201이고 검토 중, 버전 0의 매물과 첫 호가 한 행이 저장되며 두 구성원의 조회가 입력한 값을 준다")
    void registerThenRead() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        add(world.ownerA(), complex);
        Map<String, Object> request = body(complex);
        request.put("visitAt", "2026-12-06T14:30");

        JsonNode created = register(world.ownerA(), request);

        assertThat(created.get("listingId").isIntegralNumber()).isTrue();
        long id = created.get("listingId").longValue();
        for (JsonNode listing : List.of(created, listing(world.ownerA(), id), listing(world.memberA(), id))) {
            assertThat(listing.get("listingId").longValue()).isEqualTo(id);
            assertThat(listing.get("complexId").longValue()).isEqualTo(complex);
            assertThat(listing.get("complexName").stringValue()).isEqualTo("예시마을 1단지");
            assertThat(listing.get("dong").stringValue()).isEqualTo("101동");
            assertThat(listing.get("ho").stringValue()).isEqualTo("1203호");
            assertThat(listing.get("exclusiveArea").decimalValue()).isEqualByComparingTo("84.97");
            assertThat(listing.get("address").stringValue()).isEqualTo("예시동 123-4");
            assertThat(listing.get("visitAt").stringValue()).isEqualTo("2026-12-06T14:30");
            assertThat(listing.get("status").stringValue()).isEqualTo("검토 중");
            assertThat(listing.get("version").intValue()).isZero();
            assertPrice(listing, 92000, "네이버 부동산", "2026-11-30");
        }
        assertThat(jdbc.sql("select household_id || '|' || complex_id || '|' || status || '|' || version from listing"
                + " where id = :id").param("id", id).query(String.class).single())
                .isEqualTo(world.householdA() + "|" + complex + "|검토 중|0");
        assertThat(jdbc.sql("select concat_ws('|', listing_id, amount, source, checked_on) from asking_price")
                .query(String.class).list()).containsExactly(id + "|92000|네이버 부동산|2026-11-30");
    }

    @Test
    @DisplayName("US3-3 FR-014: 범위를 벗어난 대표 값은 그 필드를 가리키는 400이고 매물, 호가, 관심 단지 행이 생기지 않는다")
    void rejectsOutOfRange() throws Exception {
        freezeLater(60);
        long complex = complexes.complex("예시마을 1단지");
        String tomorrow = LocalDate.ofInstant(clock.instant(), SEOUL).plusDays(1)
                .toString();
        List<Map.Entry<String, Object>> wrong = List.of(
                Map.entry("dong", "가".repeat(21)),
                Map.entry("ho", "가".repeat(21)),
                Map.entry("address", ""),
                Map.entry("address", "가".repeat(101)),
                Map.entry("askingPrice", 0),
                Map.entry("askingPrice", 10_000_000),
                Map.entry("askingPrice", new BigDecimal("92000.5")),
                Map.entry("exclusiveArea", new BigDecimal("0.9949")),
                Map.entry("exclusiveArea", new BigDecimal("999.995")),
                Map.entry("exclusiveArea", new BigDecimal("84.97001")),
                Map.entry("checkedOn", tomorrow),
                Map.entry("priceSource", "예시 출처"));

        for (Map.Entry<String, Object> field : wrong) {
            Map<String, Object> request = body(complex);
            request.put(field.getKey(), field.getValue());

            assertRejected(world.ownerA(), request, field.getKey());
        }
        assertRows(0, 0, 0);

        register(world.ownerA(), body(complex));
        assertRows(1, 1, 1);
    }

    @Test
    @DisplayName("US3-3 FR-014: 가장 큰 경계 값과 가장 작은 경계 값은 저장되고, 면적 59.9832는 59.98이 된다")
    void storesBoundaryValues() throws Exception {
        freezeLater(60);
        String today = LocalDate.ofInstant(clock.instant(), SEOUL).toString();
        long complex = complexes.complex("예시마을 1단지");

        Map<String, Object> largest = body(complex);
        largest.put("dong", "가".repeat(20));
        largest.put("ho", "나".repeat(20));
        largest.put("address", "다".repeat(100));
        largest.put("askingPrice", 9_999_999);
        largest.put("exclusiveArea", new BigDecimal("999.99"));
        largest.put("checkedOn", today);
        JsonNode max = listing(world.ownerA(), register(world.ownerA(), largest).get("listingId").longValue());

        assertThat(max.get("dong").stringValue()).isEqualTo("가".repeat(20));
        assertThat(max.get("ho").stringValue()).isEqualTo("나".repeat(20));
        assertThat(max.get("address").stringValue()).isEqualTo("다".repeat(100));
        assertThat(max.get("exclusiveArea").decimalValue()).isEqualByComparingTo("999.99");
        assertPrice(max, 9_999_999, "네이버 부동산", today);

        Map<String, Object> smallest = body(complex);
        smallest.put("ho", "");
        smallest.put("askingPrice", 1);
        smallest.put("exclusiveArea", new BigDecimal("1.00"));
        JsonNode min = listing(world.ownerA(), register(world.ownerA(), smallest).get("listingId").longValue());

        assertThat(min.has("ho")).isTrue();
        assertThat(min.get("ho").isNull()).isTrue();
        assertThat(min.get("exclusiveArea").decimalValue()).isEqualByComparingTo("1.00");
        assertPrice(min, 1, "네이버 부동산", "2026-11-30");

        Map<String, Object> picked = body(complex);
        picked.put("exclusiveArea", new BigDecimal("59.9832"));
        long id = register(world.ownerA(), picked).get("listingId").longValue();

        assertThat(listing(world.ownerA(), id).get("exclusiveArea").decimalValue()).isEqualByComparingTo("59.98");
        assertThat(jdbc.sql("select exclusive_area from listing where id = :id").param("id", id)
                .query(BigDecimal.class).single()).isEqualByComparingTo("59.98");
    }

    @Test
    @DisplayName("US3-4: 방문 일시는 보내지 않아도, null이어도 저장되고 응답의 visitAt은 null이다")
    void storesWithoutVisitAt() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        Map<String, Object> omitted = body(complex);
        assertThat(omitted).doesNotContainKey("visitAt");
        Map<String, Object> nulled = body(complex);
        nulled.put("visitAt", null);

        for (Map<String, Object> request : List.of(omitted, nulled)) {
            JsonNode created = register(world.ownerA(), request);
            long id = created.get("listingId").longValue();

            for (JsonNode listing : List.of(created, listing(world.ownerA(), id))) {
                assertThat(listing.has("visitAt")).isTrue();
                assertThat(listing.get("visitAt").isNull()).isTrue();
            }
            assertThat(jdbc.sql("select count(*) from listing where id = :id and visit_at is null").param("id", id)
                    .query(Long.class).single()).isOne();
        }
    }

    @Test
    @DisplayName("US3-4 R10: 지난 방문 일시는 한국 시간으로 해석해 분 단위로 저장하고 한국 시간으로 응답하며, 초가 있으면 400이다")
    void storesPastVisitAtInSeoulTime() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        Map<String, Object> request = body(complex);
        request.put("visitAt", "2026-03-05T08:30:15");
        assertRejected(world.ownerA(), request, "visitAt");
        assertRows(0, 0, 0);

        // 한국 시간 08:30은 UTC로 전날이라 시간대를 잘못 해석하면 날짜가 달라진다
        request.put("visitAt", "2026-03-05T08:30");
        JsonNode created = register(world.ownerA(), request);
        long id = created.get("listingId").longValue();

        assertThat(created.get("visitAt").stringValue()).isEqualTo("2026-03-05T08:30");
        assertThat(listing(world.memberA(), id).get("visitAt").stringValue()).isEqualTo("2026-03-05T08:30");
        assertThat(jdbc.sql("select visit_at from listing where id = :id").param("id", id).query(Timestamp.class)
                .single().toInstant()).isEqualTo(Instant.parse("2026-03-04T23:30:00Z"));
    }

    @Test
    @DisplayName("US3-5 FR-015 SC-003: 첫 호가 저장이 실패하면 매물, 호가, 관심 단지 행이 하나도 남지 않고, 실패 원인을 없애면 같은 본문이 201이다")
    void priceFailureLeavesNothing() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        Map<String, Object> request = body(complex);
        assertThat(detail(world.ownerA(), complex).get("interest").booleanValue()).isFalse();
        assertRows(0, 0, 0);
        blockAskingPrice();

        assertThatThrownBy(() -> submit(world.ownerA(), request)).hasStackTraceContaining(BLOCK_MESSAGE);

        assertRows(0, 0, 0);

        unblockAskingPrice();
        register(world.ownerA(), request);
        assertRows(1, 1, 1);
    }

    @Test
    @DisplayName("US3-6 FR-015: 등록 화면을 연 사이에 다른 구성원이 뺀 단지에 등록하면 매물과 첫 호가가 저장되고 그 시각의 관심 단지가 다시 생긴다")
    void registerRestoresInterest() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        freezeLater(60);
        add(world.ownerA(), complex);
        assertThat(detail(world.ownerA(), complex).get("interest").booleanValue()).isTrue();
        remove(world.memberA(), complex);
        assertThat(addedAt(world.householdA(), complex)).isEmpty();
        Instant registeredAt = freezeLater(60);

        long id = register(world.ownerA(), body(complex)).get("listingId").longValue();

        assertThat(addedAt(world.householdA(), complex)).containsExactly(registeredAt);
        assertRows(1, 1, 1);
        JsonNode detail = detail(world.memberA(), complex);
        assertThat(detail.get("interest").booleanValue()).isTrue();
        assertThat(listingIds(detail)).containsExactly(id);
        assertPrice(listing(world.memberA(), id), 92000, "네이버 부동산", "2026-11-30");
    }

    @Test
    @DisplayName("US2-6 FR-008: 매물 두 건이 남은 채 뺀 단지의 상세는 listings null에 남은 매물 수 2이고 다른 가구와 다른 단지의 매물은 세지 않는다")
    void removedDetailCountsRemaining() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long other = complexes.complex("예시마을 2단지");
        long first = register(world.ownerA(), body(complex)).get("listingId").longValue();
        long second = register(world.memberA(), body(complex)).get("listingId").longValue();
        register(world.ownerA(), body(other));
        register(world.ownerB(), body(complex));
        assertThat(listingIds(detail(world.ownerA(), complex))).containsExactly(second, first);

        remove(world.ownerA(), complex);

        for (Person person : List.of(world.ownerA(), world.memberA())) {
            JsonNode detail = detail(person, complex);
            assertThat(detail.get("interest").booleanValue()).isFalse();
            assertThat(detail.has("listings")).isTrue();
            assertThat(detail.get("listings").isNull()).isTrue();
            assertThat(detail.get("remainingListingCount").intValue()).isEqualTo(2);
        }
    }

    @Test
    @DisplayName("US2-8 FR-009: 상세의 매물 목록은 우리 가구의 그 단지 매물만 나중에 등록한 것부터이고 항목마다 번호, 동, 호, 전용면적, 상태를 담는다")
    void detailListsOwnListingsNewestFirst() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        long other = complexes.complex("예시마을 2단지");
        // 동의 순서가 등록 순서나 그 반대와 같으면 정렬 결함이 숨는다
        long first = register(world.ownerA(), unit(complex, "102동", "1203호", "84.97")).get("listingId").longValue();
        register(world.ownerB(), unit(complex, "901동", "901호", "114.50"));
        long second = register(world.memberA(), unit(complex, "103동", null, "59.9832")).get("listingId").longValue();
        register(world.ownerA(), unit(other, "201동", "202호", "74.10"));
        long third = register(world.ownerA(), unit(complex, "101동", "305호", "101.25")).get("listingId")
                .longValue();
        // 상태 변경 API는 US4 몫이라 값이 서로 다른 상태는 SQL로 만든다
        setStatus(first, "계약");
        setStatus(second, "보류");

        for (Person person : List.of(world.ownerA(), world.memberA())) {
            JsonNode detail = detail(person, complex);

            assertThat(listingIds(detail)).containsExactly(third, second, first);
            assertSummary(detail.get("listings").get(0), "101동", "305호", "101.25", "검토 중");
            assertSummary(detail.get("listings").get(1), "103동", null, "59.98", "보류");
            assertSummary(detail.get("listings").get(2), "102동", "1203호", "84.97", "계약");
        }
    }

    @Test
    @DisplayName("US2-10 FR-011 FR-012 SC-006: 빼고 다시 추가하면 매물과 호가 행과 조회 응답이 그대로이고 added_at은 다시 추가한 시각이다")
    void readdKeepsListings() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        Instant firstAdded = freezeLater(60);
        add(world.ownerA(), complex);
        Map<String, Object> visit = body(complex);
        visit.put("visitAt", "2026-12-06T14:30");
        long first = register(world.ownerA(), visit).get("listingId").longValue();
        long second = register(world.memberA(), unit(complex, "102동", null, "59.98")).get("listingId").longValue();
        assertThat(addedAt(world.householdA(), complex)).containsExactly(firstAdded);
        List<String> listingRows = rows("listing");
        List<String> priceRows = rows("asking_price");
        assertThat(listingRows).hasSize(2);
        assertThat(priceRows).hasSize(2);
        JsonNode listings = detail(world.ownerA(), complex).get("listings");
        JsonNode firstBody = listing(world.ownerA(), first);
        JsonNode secondBody = listing(world.ownerA(), second);

        remove(world.ownerA(), complex);
        assertThat(detail(world.ownerA(), complex).get("listings").isNull()).isTrue();
        Instant again = freezeLater(60);
        add(world.memberA(), complex);

        assertThat(addedAt(world.householdA(), complex)).containsExactly(again).doesNotContain(firstAdded);
        assertThat(rows("listing")).isEqualTo(listingRows);
        assertThat(rows("asking_price")).isEqualTo(priceRows);
        assertThat(detail(world.ownerA(), complex).get("listings")).isEqualTo(listings);
        assertThat(listing(world.ownerA(), first)).isEqualTo(firstBody);
        assertThat(listing(world.ownerA(), second)).isEqualTo(secondBody);
        JsonNode interests = read(world.ownerA(), "/api/v1/household/interest-complexes").get("interestComplexes");
        assertThat(interests.size()).isOne();
        assertThat(interests.get(0).get("complexId").longValue()).isEqualTo(complex);
        assertThat(interests.get(0).get("listingCount").intValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("US1-7 FR-004: API로 만든 매물 두 건이 남은 단지는 시트에서 남은 매물 수 2이고, 매물 없이 뺀 단지는 다른 가구의 매물이 있어도 0이다")
    void sheetMarksFormerInterest() throws Exception {
        long withListings = complexes.complex("예시마을 1단지");
        long empty = complexes.complex("예시마을 2단지");
        add(world.ownerA(), withListings);
        add(world.ownerA(), empty);
        register(world.ownerA(), body(withListings));
        register(world.memberA(), body(withListings));
        register(world.ownerB(), body(empty));
        register(world.ownerB(), body(withListings));
        assertThat(candidates(world.ownerA())).isEmpty();

        remove(world.ownerA(), withListings);
        remove(world.ownerA(), empty);

        assertThat(candidates(world.ownerA())).containsExactly(withListings + "|예시마을 1단지|2",
                empty + "|예시마을 2단지|0");
    }

    @Test
    @DisplayName("FR-022 엣지 케이스: 가구를 삭제하면 그 가구의 관심 단지, 매물, 호가 행이 없고 다른 가구의 행과 단지, 실거래는 그대로다")
    void householdDeletionRemovesRows() throws Exception {
        long kept = complexes.complex("예시마을 1단지");
        long removed = complexes.complex("예시마을 2단지");
        long trade = complexes.trade(kept, LocalDate.of(2026, 9, 12), 5, "84.97", 90000, false, 1);
        long listed = register(world.ownerA(), body(kept)).get("listingId").longValue();
        long hidden = register(world.memberA(), body(removed)).get("listingId").longValue();
        remove(world.ownerA(), removed);
        long others = register(world.ownerB(), body(kept)).get("listingId").longValue();
        List<Long> mine = List.of(listed, hidden);
        assertThat(countOfHousehold("interest_complex", world.householdA())).isOne();
        assertThat(countOfHousehold("listing", world.householdA())).isEqualTo(2);
        assertThat(pricesOf(mine)).isEqualTo(2);
        JsonNode othersBody = listing(world.ownerB(), others);
        List<Instant> othersAddedAt = addedAt(world.householdB(), kept);

        assertThat(status(delete("/api/v1/household"), world.ownerA())).isEqualTo(204);

        assertThat(countOfHousehold("interest_complex", world.householdA())).isZero();
        assertThat(countOfHousehold("listing", world.householdA())).isZero();
        assertThat(pricesOf(mine)).isZero();
        assertRows(1, 1, 1);
        assertThat(listing(world.ownerB(), others)).isEqualTo(othersBody);
        assertThat(addedAt(world.householdB(), kept)).isEqualTo(othersAddedAt).hasSize(1);
        assertThat(jdbc.sql("select count(*) from complex where id in (:ids)").param("ids", List.of(kept, removed))
                .query(Long.class).single()).isEqualTo(2);
        assertThat(jdbc.sql("select count(*) from trade where id = :id").param("id", trade).query(Long.class).single())
                .isOne();
    }

    @Test
    @DisplayName("R10 FR-014: 호가 확인 날짜 2026-12-02는 한국 시간 2026-12-01 23:59:59에는 400이고 2026-12-02 00:00:00에는 저장된다")
    void checkedOnUsesSeoulDate() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        Map<String, Object> request = body(complex);
        request.put("checkedOn", "2026-12-02");
        // 두 시각은 UTC로는 같은 날(12월 1일)이다
        clock.freezeAt(OffsetDateTime.parse("2026-12-01T23:59:59+09:00").toInstant());

        assertRejected(world.ownerA(), request, "checkedOn");
        assertRows(0, 0, 0);

        clock.freezeAt(OffsetDateTime.parse("2026-12-02T00:00:00+09:00").toInstant());
        JsonNode created = register(world.ownerA(), request);

        assertPrice(created, 92000, "네이버 부동산", "2026-12-02");
        assertRows(1, 1, 1);
    }

    /** 필수 값만 담은 올바른 등록 본문. 방문 일시는 없다. */
    private static Map<String, Object> body(long complexId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("complexId", complexId);
        body.put("dong", "101동");
        body.put("ho", "1203호");
        body.put("exclusiveArea", new BigDecimal("84.97"));
        body.put("address", "예시동 123-4");
        body.put("askingPrice", 92000);
        body.put("priceSource", "네이버 부동산");
        body.put("checkedOn", "2026-11-30");
        return body;
    }

    private static Map<String, Object> unit(long complexId, String dong, String ho, String area) {
        Map<String, Object> body = body(complexId);
        body.put("dong", dong);
        body.put("ho", ho);
        body.put("exclusiveArea", new BigDecimal(area));
        return body;
    }

    private MvcResult submit(Person person, Map<String, Object> body) throws Exception {
        return mvc.perform(secure(post(LISTINGS), person).header(HttpHeaders.ORIGIN, ORIGIN)
                .contentType(MediaType.APPLICATION_JSON).content(JSON.writeValueAsString(body))).andReturn();
    }

    private JsonNode register(Person person, Map<String, Object> body) throws Exception {
        MvcResult result = submit(person, body);
        assertThat(result.getResponse().getStatus()).as("매물 등록 %s", body).isEqualTo(201);
        return json(result);
    }

    private void assertRejected(Person person, Map<String, Object> body, String field) throws Exception {
        MvcResult result = submit(person, body);
        assertThat(result.getResponse().getStatus()).as("거절 %s=%s", field, body.get(field)).isEqualTo(400);
        JsonNode problem = json(result);
        assertThat(problem.path("code").stringValue()).isEqualTo("VALIDATION_FAILED");
        assertThat(problem.path("errors").path(0).path("pointer").stringValue()).isEqualTo("#/" + field);
    }

    private static void assertPrice(JsonNode listing, long amount, String source, String checkedOn) {
        JsonNode price = listing.path("askingPrice");
        assertThat(price.path("amount").isIntegralNumber()).isTrue();
        assertThat(price.path("amount").longValue()).isEqualTo(amount);
        assertThat(price.path("source").stringValue()).isEqualTo(source);
        assertThat(price.path("checkedOn").stringValue()).isEqualTo(checkedOn);
    }

    private static void assertSummary(JsonNode item, String dong, String ho, String area, String status) {
        assertThat(item.propertyNames()).contains("listingId", "dong", "ho", "exclusiveArea", "status");
        assertThat(item.get("dong").stringValue()).isEqualTo(dong);
        if (ho == null) {
            assertThat(item.get("ho").isNull()).isTrue();
        } else {
            assertThat(item.get("ho").stringValue()).isEqualTo(ho);
        }
        assertThat(item.get("exclusiveArea").isNumber()).isTrue();
        assertThat(item.get("exclusiveArea").decimalValue()).isEqualByComparingTo(area);
        assertThat(item.get("status").stringValue()).isEqualTo(status);
    }

    private void assertRows(int listings, int prices, int interests) {
        assertThat(List.of(rows("listing").size(), rows("asking_price").size(), rows("interest_complex").size()))
                .as("listing, asking_price, interest_complex 행 수")
                .containsExactly(listings, prices, interests);
    }

    /** 표의 모든 행을 모든 열이 담긴 글자로(암호문 열 포함). */
    private List<String> rows(String table) {
        return jdbc.sql("select row_to_json(t)::text from " + table + " t order by 1").query(String.class).list();
    }

    private long countOfHousehold(String table, long householdId) {
        return jdbc.sql("select count(*) from " + table + " where household_id = :h").param("h", householdId)
                .query(Long.class).single();
    }

    private long pricesOf(List<Long> listingIds) {
        return jdbc.sql("select count(*) from asking_price where listing_id in (:ids)").param("ids", listingIds)
                .query(Long.class).single();
    }

    private void blockAskingPrice() {
        jdbc.sql("""
                create function test_block_price_insert() returns trigger language plpgsql as $$
                begin
                    raise exception '%s';
                end $$""".formatted(BLOCK_MESSAGE)).update();
        jdbc.sql("create trigger test_block_price_insert before insert on asking_price for each row"
                + " execute function test_block_price_insert()").update();
    }

    private List<Instant> addedAt(long householdId, long complexId) {
        return jdbc.sql("select added_at from interest_complex where household_id = :h and complex_id = :c")
                .param("h", householdId).param("c", complexId).query(Timestamp.class).list().stream()
                .map(Timestamp::toInstant).toList();
    }

    /** 시계를 앞으로 옮겨 초 단위 시각에 멈춘다. */
    private Instant freezeLater(long seconds) {
        Instant at = clock.instant().plusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS);
        clock.freezeAt(at);
        return at;
    }

    private JsonNode listing(Person person, long listingId) throws Exception {
        return read(person, LISTINGS + "/" + listingId);
    }

    private JsonNode detail(Person person, long complexId) throws Exception {
        return read(person, "/api/v1/complexes/" + complexId);
    }

    private static List<Long> listingIds(JsonNode detail) {
        assertThat(detail.get("listings").isArray()).isTrue();
        List<Long> ids = new ArrayList<>();
        detail.get("listings").forEach(item -> ids.add(item.get("listingId").longValue()));
        return ids;
    }

    /** 단지 추가 시트의 항목을 응답 순서대로 "번호|이름|남은 매물 수"로. */
    private List<String> candidates(Person person) throws Exception {
        List<String> candidates = new ArrayList<>();
        read(person, "/api/v1/complexes").get("complexes")
                .forEach(item -> candidates.add(item.get("complexId").longValue() + "|"
                        + item.get("name").stringValue() + "|" + item.get("remainingListingCount").intValue()));
        return candidates;
    }

    private JsonNode read(Person person, String path) throws Exception {
        MvcResult result = mvc.perform(secure(get(path), person)).andReturn();
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        return json(result);
    }

    private void add(Person person, long complexId) throws Exception {
        assertThat(status(put("/api/v1/household/interest-complexes/" + complexId), person)).isEqualTo(204);
    }

    private void remove(Person person, long complexId) throws Exception {
        assertThat(status(delete("/api/v1/household/interest-complexes/" + complexId), person)).isEqualTo(204);
    }

    private void setStatus(long listingId, String status) {
        assertThat(jdbc.sql("update listing set status = :status where id = :id").param("status", status)
                .param("id", listingId).update()).isOne();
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
}
