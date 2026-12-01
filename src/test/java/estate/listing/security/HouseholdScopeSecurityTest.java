package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.LoginIntegrationTest;
import estate.support.SessionRows;

/**
 * B2 세션 가구 기준(FR-025, SC-004, research R15). 관심 단지 여부와 매물 수는 요청 값이 아니라 로그인한 사람의 가구를 기준으로 정한다.
 * T016(US1 몫): 관심 단지 목록과 단지 추가 시트의 단지 목록. 관심 단지와 매물 행은 SQL로 넣는다. T026(US2 몫): 단지 상세.
 * 늘 빈 목록이나 0을 주는 구현이 통과하지 않게 가구 A 쪽에서 같은 단지와 매물 수가 보이는 것을 먼저 확인하고,
 * 가구를 가리지 않고 더하거나 첫 행만 내는 구현이 통과하지 않게 가구 B에도 자기 관심 단지와 매물을 둔다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class HouseholdScopeSecurityTest {

    static final String INTEREST_LIST = "/api/v1/household/interest-complexes";
    static final String SHEET = "/api/v1/complexes";
    static final String DETAIL = "/api/v1/complexes/";
    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String[] STATUSES = {"검토 중", "보류", "포기", "계약"};

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;

    Households households;
    Complexes complexes;

    @BeforeEach
    void setUp() {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
    }

    /** 단지 셋과 두 가구의 관심 단지, 매물. */
    record Arranged(World world, long shared, long ownB, long neither) {
        Set<Long> ids() {
            return Set.of(shared, ownB, neither);
        }
    }

    /**
     * 예시마을 1단지(shared): 가구 A만 관심 단지, 가구 A의 매물 2건.
     * 예시마을 2단지(ownB): 가구 B만 관심 단지, 가구 B의 매물 1건.
     * 예시마을 3단지(neither): 두 가구 모두 관심 단지가 아니고, 가구 A의 매물 3건과 가구 B의 매물 1건이 남아 있다.
     */
    private Arranged arrange() throws Exception {
        World world = households.world();
        long shared = complexes.complex("예시마을 1단지");
        long ownB = complexes.complex("예시마을 2단지");
        long neither = complexes.complex("예시마을 3단지");
        interest(world.householdA(), shared);
        interest(world.householdB(), ownB);
        listings(world.householdA(), shared, 2);
        listings(world.householdB(), ownB, 1);
        listings(world.householdA(), neither, 3);
        listings(world.householdB(), neither, 1);
        return new Arranged(world, shared, ownB, neither);
    }

    @Test
    @DisplayName("T016 B2 FR-025 SC-004: 가구 A만 관심 단지로 두고 매물을 넣은 단지가 가구 B의 관심 단지 목록에 없고, 가구 B의 시트에 남은 매물 0으로 나온다(가구 A에서는 목록에 매물 2건으로 보인다)")
    void otherHouseholdInterestIsHidden() throws Exception {
        Arranged a = arrange();
        World w = a.world();

        // 대조: 가구 A에서는 그 단지가 관심 단지 목록에 매물 2건으로 보이고, 시트에는 나오지 않는다
        assertThat(interestRows(w.ownerA(), "")).containsExactly(row(a.shared(), "예시마을 1단지", 2));
        assertThat(sheetRows(w.ownerA(), "", a.ids()))
                .containsExactly(row(a.ownB(), "예시마을 2단지", 0), row(a.neither(), "예시마을 3단지", 3));

        assertThat(interestRows(w.ownerB(), "")).as("가구 B의 관심 단지 목록은 가구 B의 관심 단지와 가구 B의 매물 수만")
                .containsExactly(row(a.ownB(), "예시마을 2단지", 1));
        assertThat(sheetRows(w.ownerB(), "", a.ids())).as("가구 B의 시트에는 가구 A의 관심 단지가 나오고 남은 매물 수는 가구 B 기준")
                .containsExactly(row(a.shared(), "예시마을 1단지", 0), row(a.neither(), "예시마을 3단지", 1));
    }

    @Test
    @DisplayName("T016 B2 FR-025 SC-004: 가구 A의 관심 단지에 가구 B의 매물이 남아 있으면 가구 B의 시트에 그 단지가 가구 B의 남은 매물 수로 나오고 관심 단지 목록에는 없다")
    void otherInterestKeepsOwnRemaining() throws Exception {
        Arranged a = arrange();
        World w = a.world();
        // 예시마을 4단지: 가구 A만 관심 단지이고 가구 A의 매물 1건, 가구 B의 매물 2건이 있다
        long fourth = complexes.complex("예시마을 4단지");
        interest(w.householdA(), fourth);
        listings(w.householdA(), fourth, 1);
        listings(w.householdB(), fourth, 2);
        Set<Long> ids = Set.of(a.shared(), a.ownB(), a.neither(), fourth);

        // 대조: 가구 A에서는 그 단지가 관심 단지로 보이고 매물 수는 가구 A의 1건이며, 시트에는 나오지 않는다
        assertThat(interestRows(w.ownerA(), ""))
                .containsExactly(row(a.shared(), "예시마을 1단지", 2), row(fourth, "예시마을 4단지", 1));
        assertThat(sheetRows(w.ownerA(), "", ids))
                .containsExactly(row(a.ownB(), "예시마을 2단지", 0), row(a.neither(), "예시마을 3단지", 3));

        assertThat(interestRows(w.ownerB(), "")).as("가구 A의 관심 단지는 가구 B의 관심 단지 목록에 없다")
                .containsExactly(row(a.ownB(), "예시마을 2단지", 1));
        assertThat(sheetRows(w.ownerB(), "", ids)).as("가구 A가 관심 단지로 두어도 가구 B의 남은 매물 수는 가구 B의 2건")
                .containsExactly(row(a.shared(), "예시마을 1단지", 0), row(a.neither(), "예시마을 3단지", 1),
                        row(fourth, "예시마을 4단지", 2));
    }

    @Test
    @DisplayName("T016 B2 FR-025: 가구 B가 질의 값 householdId에 가구 A 번호를 넣어도 관심 단지 목록과 시트의 응답이 넣지 않을 때와 같다")
    void householdIdQueryIsIgnored() throws Exception {
        Arranged a = arrange();
        World w = a.world();
        String query = "?householdId=" + w.householdA();

        for (String path : new String[] {INTEREST_LIST, SHEET}) {
            assertThat(body(w.ownerB(), path + query)).as(path).isEqualTo(body(w.ownerB(), path));
        }
        assertThat(interestRows(w.ownerB(), query)).containsExactly(row(a.ownB(), "예시마을 2단지", 1));
        assertThat(sheetRows(w.ownerB(), query, a.ids()))
                .containsExactly(row(a.shared(), "예시마을 1단지", 0), row(a.neither(), "예시마을 3단지", 1));
    }

    @Test
    @DisplayName("T026 B2 US2-12 FR-025: 가구 A만 관심 단지로 두고 매물 2건을 넣은 단지의 가구 B 단지 상세는 interest false, listings null, remainingListingCount 0이고, householdId 질의 값을 넣어도 같다")
    void otherInterestHiddenInDetail() throws Exception {
        World w = households.world();
        long shared = complexes.complex("예시마을 1단지");
        long ownB = complexes.complex("예시마을 2단지");
        long neither = complexes.complex("예시마을 3단지");
        interest(w.householdA(), shared);
        listings(w.householdA(), shared, 2);
        interest(w.householdB(), ownB);
        listings(w.householdA(), neither, 3);
        listings(w.householdB(), neither, 1);
        // 매물이 있는 관심 단지의 상세는 매물 요약(동과 호 복호화, T042)을 담아 가짜 바이트로 넣은 매물에서 실패하므로 부르지 않는다.
        // 대조: 그 단지가 가구 A의 관심 단지이고 매물 2건이 있음은 관심 단지 목록으로 확인한다
        assertThat(interestRows(w.ownerA(), "")).containsExactly(row(shared, "예시마을 1단지", 2));

        String path = DETAIL + shared;
        assertThat(detail(w.ownerB(), path)).as("가구 B의 단지 상세").isEqualTo("false|null|0");
        assertThat(body(w.ownerB(), path + "?householdId=" + w.householdA())).as("질의 값 householdId는 무시한다")
                .isEqualTo(body(w.ownerB(), path));

        // 대조: 같은 필드가 가구 B 자신의 자료로는 바뀐다(늘 false, null, 0을 주거나 가구를 가리지 않고 세는 구현이 통과하지 않게)
        assertThat(detail(w.ownerB(), DETAIL + ownB)).as("가구 B의 관심 단지(매물 없음)").isEqualTo("true|[]|0");
        assertThat(detail(w.ownerB(), DETAIL + neither)).as("가구 B의 남은 매물 1건(가구 A의 3건은 세지 않음)").isEqualTo("false|null|1");
        assertThat(detail(w.ownerA(), DETAIL + neither)).as("가구 A의 남은 매물 3건").isEqualTo("false|null|3");
        assertThat(detail(w.ownerA(), DETAIL + ownB)).as("가구 B의 관심 단지는 가구 A에게 관심 단지가 아니다").isEqualTo("false|null|0");
    }

    /** 단지 상세의 "interest|listings|remainingListingCount". listings는 null이면 null, 배열이면 그 JSON. 세 필드는 늘 있어야 한다. */
    private String detail(Person person, String path) throws Exception {
        JsonNode body = body(person, path);
        for (String field : new String[] {"interest", "listings", "remainingListingCount"}) {
            assertThat(body.has(field)).as("%s의 %s", path, field).isTrue();
        }
        assertThat(body.path("interest").isBoolean()).isTrue();
        assertThat(body.path("remainingListingCount").isIntegralNumber()).isTrue();
        JsonNode listings = body.path("listings");
        assertThat(listings.isNull() || listings.isArray()).as("%s의 listings", path).isTrue();
        return body.path("interest").booleanValue() + "|" + (listings.isNull() ? "null" : listings.toString()) + "|"
                + body.path("remainingListingCount").intValue();
    }

    /** 관심 단지 목록의 항목을 "단지 번호|이름|매물 수"로, 응답 순서대로. */
    private List<String> interestRows(Person person, String query) throws Exception {
        List<String> rows = new ArrayList<>();
        for (JsonNode item : body(person, INTEREST_LIST + query).path("interestComplexes")) {
            rows.add(row(item.path("complexId").longValue(), item.path("name").stringValue(), item.path("listingCount").intValue()));
        }
        return rows;
    }

    /** 시트의 항목 가운데 이 테스트가 넣은 단지만 "단지 번호|이름|남은 매물 수"로, 응답 순서대로. 다른 테스트가 남긴 단지는 보지 않는다. */
    private List<String> sheetRows(Person person, String query, Set<Long> ids) throws Exception {
        List<String> rows = new ArrayList<>();
        for (JsonNode item : body(person, SHEET + query).path("complexes")) {
            long id = item.path("complexId").longValue();
            if (ids.contains(id)) {
                rows.add(row(id, item.path("name").stringValue(), item.path("remainingListingCount").intValue()));
            }
        }
        return rows;
    }

    private static String row(long complexId, String name, int count) {
        return complexId + "|" + name + "|" + count;
    }

    private JsonNode body(Person person, String pathAndQuery) throws Exception {
        MvcResult result = mvc.perform(https(get(pathAndQuery)).cookie(person.cookie())).andReturn();
        assertThat(result.getResponse().getStatus()).as(pathAndQuery).isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }

    private void interest(long householdId, long complexId) {
        jdbc.sql("insert into interest_complex (household_id, complex_id, added_at) values (:h, :c, now())")
                .param("h", householdId).param("c", complexId).update();
    }

    /** 매물 n건. 상태를 돌려 가며 넣는다(매물 수는 상태와 관계없다). 동과 주소는 이 경로가 복호화하지 않으므로 가짜 바이트다. */
    private void listings(long householdId, long complexId, int n) {
        for (int i = 0; i < n; i++) {
            jdbc.sql("""
                    insert into listing (id, household_id, complex_id, dong, exclusive_area, address, status)
                    values (nextval('listing_id_seq'), :h, :c, :dong, 84.97, :address, :status)""")
                    .param("h", householdId).param("c", complexId).param("dong", new byte[] {1, 2, 3})
                    .param("address", new byte[] {4, 5, 6}).param("status", STATUSES[i % STATUSES.length]).update();
        }
    }

    private static MockHttpServletRequestBuilder https(MockHttpServletRequestBuilder builder) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        });
    }
}
