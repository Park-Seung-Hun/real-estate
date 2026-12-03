package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;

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
 * T037 B4(research R7, data-model.md 삭제와 보존, FR-022): owner가 가구를 삭제하면 그 가구의 interest_complex, listing, asking_price 행이 없어지고
 * 같은 단지를 관심 단지로 둔 다른 가구의 행과 complex, trade 행은 값까지 그대로다. 관심 단지와 매물은 API로 만든다.
 * 가구 삭제는 재인증 대상이라 로그인 직후(5분 안)에 보내고 시계를 옮기지 않는다(002 HouseholdDeletionCascadeSecurityTest와 같음).
 * T047 B4(FR-020): 매물 삭제는 그 매물과 그 호가 행만 지우고 관심 단지와 다른 매물은 남긴다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class DeleteCascadeSecurityTest {

    static final String ORIGIN = "https://localhost";
    static final String INTEREST = "/api/v1/household/interest-complexes/";
    static final String LISTINGS = "/api/v1/household/listings";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    World w;
    Complexes complexes;

    @BeforeEach
    void setUp() throws Exception {
        w = new Households(mvc, jdbc, sessions).world();
        complexes = new Complexes(jdbc);
    }

    @Test
    @DisplayName("T037 B4 R7 FR-022: 가구 A와 B가 같은 단지를 관심 단지로 두고 매물을 등록했을 때 가구 A를 삭제하면 A의 관심 단지, 매물, 호가 행만 없어지고 B의 행과 단지, 실거래 행은 값까지 그대로다")
    void deleteRemovesOnlyThatHouseholdsListingRows() throws Exception {
        long shared = complexes.complex("예시마을 1단지");
        long onlyA = complexes.complex("예시마을 2단지");
        complexes.trade(shared, LocalDate.of(2025, 3, 2), 7, "84.97", 90000, false, 1);
        complexes.trade(onlyA, LocalDate.of(2025, 4, 3), 8, "59.98", 70000, true, 1);
        addInterest(w.ownerA(), shared);
        addInterest(w.ownerA(), onlyA);
        addInterest(w.ownerB(), shared);
        // 가구 A에는 매물이 둘이라 여러 매물 행을 잠그고 지우는 경로를 지난다
        long a1 = register(w.ownerA(), shared, "가짜동A101", "가짜호A1203", "가짜주소A 1-1", 92000);
        long a2 = register(w.memberA(), onlyA, "가짜동A202", null, "가짜주소A 2-2", 81000);
        long b1 = register(w.ownerB(), shared, "가짜동B303", "가짜호B0405", "가짜주소B 3-3", 93000);

        Snapshot before = snapshot(List.of(shared, onlyA));
        String a = Long.toString(w.householdA());
        assertThat(before.interests()).as("가구 A의 관심 단지 행이 있었다")
                .filteredOn(row -> row.get("household_id").toString().equals(a))
                .extracting(row -> row.get("complex_id")).containsExactlyInAnyOrder(shared, onlyA);
        assertThat(before.listings()).as("가구 A의 매물 행이 있었다")
                .filteredOn(row -> row.get("household_id").toString().equals(a))
                .extracting(row -> row.get("id")).containsExactlyInAnyOrder(a1, a2);
        assertThat(before.prices()).as("가구 A의 매물마다 호가 행이 있었다")
                .extracting(row -> row.get("listing_id")).containsExactlyInAnyOrder(a1, a2, b1);

        deleteHousehold(w.ownerA());

        Snapshot after = snapshot(List.of(shared, onlyA));
        assertThat(after.interests()).as("가구 A의 관심 단지 행만 없어지고 가구 B의 행은 added_at까지 그대로")
                .isEqualTo(before.interests().stream().filter(row -> !row.get("household_id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.listings()).as("가구 A의 매물 행만 없어지고 가구 B의 매물은 암호문까지 그대로")
                .isEqualTo(before.listings().stream().filter(row -> !row.get("household_id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.prices()).as("가구 A 매물의 호가 행만 없어지고 가구 B 매물의 호가는 그대로")
                .isEqualTo(before.prices().stream().filter(row -> ((Number) row.get("listing_id")).longValue() == b1).toList())
                .isNotEmpty();
        assertThat(after.complexes()).as("단지 행이 그대로(가구 A만의 관심 단지 포함)").isEqualTo(before.complexes()).hasSize(2);
        assertThat(after.trades()).as("실거래 행이 그대로").isEqualTo(before.trades()).hasSize(2);
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T037 B4 R7 FR-022: 매물 없이 관심 단지만 있는 가구 A를 삭제하면 204이고 A의 관심 단지 행이 없어지며 같은 단지를 둔 가구 B의 행은 그대로다")
    void deleteRemovesInterestOnlyHousehold() throws Exception {
        long complex = complexes.complex("예시마을 1단지");
        addInterest(w.ownerA(), complex);
        addInterest(w.ownerB(), complex);
        List<Map<String, Object>> interests = interestRows();
        assertThat(interests).as("가구 A와 B의 관심 단지 행이 있었다")
                .extracting(row -> row.get("household_id")).containsExactlyInAnyOrder(w.householdA(), w.householdB());

        deleteHousehold(w.ownerA());

        assertThat(interestRows()).as("가구 A의 행만 없어지고 가구 B의 행은 added_at까지 그대로")
                .isEqualTo(interests.stream().filter(row -> ((Number) row.get("household_id")).longValue() == w.householdB()).toList())
                .hasSize(1);
        assertThat(householdCount(w.householdA())).isZero();
    }

    @Test
    @DisplayName("T047 B4 R7 004/FR-020: 매물 하나를 삭제하면 204이고 그 매물과 그 호가 행만 없어지며, 같은 단지의 같은 가구 다른 매물과 다른 가구 매물, 그 호가, 관심 단지 행(added_at 포함), 단지와 실거래 행은 값까지 그대로다")
    void deleteListingRemovesOnlyThatListingAndItsPrices() throws Exception {
        long shared = complexes.complex("예시마을 1단지");
        long onlyA = complexes.complex("예시마을 2단지");
        complexes.trade(shared, LocalDate.of(2025, 3, 2), 7, "84.97", 90000, false, 1);
        long target = register(w.ownerA(), shared, "가짜동A111", "가짜호A1111", "가짜주소A 1-1", 92000);
        long sameComplex = register(w.memberA(), shared, "가짜동A222", null, "가짜주소A 2-2", 81000);
        long otherComplex = register(w.ownerA(), onlyA, "가짜동A333", "가짜호A3333", "가짜주소A 3-3", 70000);
        long otherHousehold = register(w.ownerB(), shared, "가짜동B444", "가짜호B4444", "가짜주소B 4-4", 93000);
        // 매물마다 호가 행을 둘로 늘려, 대상 매물의 호가를 모두 지우는지와 다른 매물의 호가를 건드리지 않는지를 함께 본다
        jdbc.sql("""
                insert into asking_price (id, listing_id, amount, source, checked_on)
                select nextval('asking_price_id_seq'), id, 50000, '기타', date '2026-11-01' from listing order by id""").update();

        Snapshot before = snapshot(List.of(shared, onlyA));
        assertThat(before.listings()).extracting(row -> row.get("id"))
                .containsExactlyInAnyOrder(target, sameComplex, otherComplex, otherHousehold);
        assertThat(before.prices()).as("매물마다 호가 행이 둘").hasSize(8)
                .filteredOn(row -> ((Number) row.get("listing_id")).longValue() == target).hasSize(2);
        assertThat(before.interests()).as("가구 A의 관심 단지 둘과 가구 B의 관심 단지 하나")
                .extracting(row -> row.get("household_id") + "/" + row.get("complex_id"))
                .containsExactlyInAnyOrder(w.householdA() + "/" + shared, w.householdA() + "/" + onlyA, w.householdB() + "/" + shared);

        assertThat(mvc.perform(write(delete(LISTINGS + "/" + target), w.memberA())).andReturn().getResponse().getStatus())
                .as("매물 삭제").isEqualTo(204);

        Snapshot after = snapshot(List.of(shared, onlyA));
        assertThat(after.listings()).as("대상 매물 행만 없어지고 나머지 매물은 암호문까지 그대로")
                .isEqualTo(before.listings().stream().filter(row -> ((Number) row.get("id")).longValue() != target).toList())
                .hasSize(3);
        assertThat(after.prices()).as("대상 매물의 호가 행만 없어지고 다른 매물의 호가는 그대로")
                .isEqualTo(before.prices().stream().filter(row -> ((Number) row.get("listing_id")).longValue() != target).toList())
                .hasSize(6);
        assertThat(after.interests()).as("관심 단지 행은 added_at까지 그대로").isEqualTo(before.interests());
        assertThat(after.complexes()).isEqualTo(before.complexes()).hasSize(2);
        assertThat(after.trades()).isEqualTo(before.trades()).hasSize(1);
    }

    private void deleteHousehold(Person owner) throws Exception {
        assertThat(mvc.perform(write(delete("/api/v1/household"), owner)).andReturn().getResponse().getStatus())
                .as("가구 삭제").isEqualTo(204);
    }

    private void addInterest(Person person, long complexId) throws Exception {
        assertThat(mvc.perform(write(put(INTEREST + complexId), person)).andReturn().getResponse().getStatus())
                .as("관심 단지 추가").isEqualTo(204);
    }

    /** 매물 등록(201). 응답의 listingId를 준다. */
    private long register(Person person, long complexId, String dong, String ho, String address, long askingPrice) throws Exception {
        var body = JSON.createObjectNode().put("complexId", complexId).put("dong", dong).put("ho", ho).put("exclusiveArea", 84.97)
                .put("address", address).put("askingPrice", askingPrice).put("priceSource", "중개사무소")
                .put("checkedOn", LocalDate.ofInstant(clock.instant(), SEOUL).toString());
        MvcResult result = mvc.perform(write(post(LISTINGS), person).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body))).andReturn();
        assertThat(result.getResponse().getStatus()).as("매물 등록").isEqualTo(201);
        JsonNode listingId = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("listingId");
        assertThat(listingId.isIntegralNumber()).as("등록 응답의 listingId").isTrue();
        return listingId.asLong();
    }

    private long householdCount(long householdId) {
        return jdbc.sql("select count(*) from household where id = :h").param("h", householdId).query(Long.class).single();
    }

    private List<Map<String, Object>> interestRows() {
        return jdbc.sql("select household_id, complex_id, added_at from interest_complex order by household_id, complex_id")
                .query().listOfRows();
    }

    private record Snapshot(List<Map<String, Object>> interests, List<Map<String, Object>> listings, List<Map<String, Object>> prices,
                            List<Map<String, Object>> complexes, List<Map<String, Object>> trades) {
    }

    /** 단지와 실거래는 이 테스트가 만든 단지의 것만 본다(다른 테스트가 남긴 수집 자료와 섞이지 않게). */
    private Snapshot snapshot(List<Long> complexIds) {
        return new Snapshot(
                interestRows(),
                jdbc.sql("""
                        select id, household_id, complex_id, encode(dong, 'hex') as dong, encode(ho, 'hex') as ho, exclusive_area,
                               encode(address, 'hex') as address, visit_at, status, version
                        from listing order by id""").query().listOfRows(),
                jdbc.sql("select id, listing_id, amount, source, checked_on from asking_price order by id").query().listOfRows(),
                jdbc.sql("select * from complex where id in (:ids) order by id").param("ids", complexIds).query().listOfRows(),
                jdbc.sql("select * from trade where complex_id in (:ids) order by id").param("ids", complexIds).query().listOfRows());
    }

    private static MockHttpServletRequestBuilder write(MockHttpServletRequestBuilder builder, Person person) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        }).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie());
    }
}
