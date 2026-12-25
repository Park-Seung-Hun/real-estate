package estate.listing;

import static estate.support.Https.https;
import static estate.support.ProblemExpectations.expectUnauthenticated;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * T054 US4 매물 수정, 상태 변경, 삭제 시나리오(FR-016~FR-021, SC-005). 매물은 모두 API로 만든다.
 * 입력 경계, 잠금 순서, 다른 가구의 요청은 listing/security의 테스트가 본다. 단지, 동, 호, 주소는 모두 가짜 값이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class ListingUpdateTest {

    private static final ObjectMapper JSON = new ObjectMapper();

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    World world;
    long complex;
    long id;

    /** 가구 A의 관심 단지에 매물 하나(방문 일시 있음). */
    @BeforeEach
    void setUp() throws Exception {
        world = new Households(mvc, jdbc, sessions).world();
        complex = new Complexes(jdbc).complex("예시마을 1단지");
        id = register();
    }

    @Test
    @DisplayName("004/US4-1 004/FR-016 006/FR-005 006/FR-008: 매물 조회는 단지 이름, 동, 호, 전용면적, 방문 일시, 상태, 주소, 버전, 첫 호가, 그 호가 하나의 호가 이력과, 거래가 없는 단지라 빈 recentTrades를 준다")
    void readsListing() throws Exception {
        long priceId = jdbc.sql("select id from asking_price where listing_id = :id").param("id", id).query(Long.class).single();

        JsonNode listing = read(world.memberA());

        assertThat(listing).isEqualTo(JSON.readTree("""
                {"listingId": %d, "complexId": %d, "complexName": "예시마을 1단지", "dong": "101동", "ho": "1203호",
                 "exclusiveArea": 84.97, "address": "예시동 123-4", "visitAt": "2026-12-06T14:30", "status": "검토 중",
                 "version": 0, "askingPrice": {"amount": 92000, "source": "네이버 부동산", "checkedOn": "2026-11-30"},
                 "askingPrices": [{"askingPriceId": %d, "amount": 92000, "source": "네이버 부동산", "checkedOn": "2026-11-30"}],
                 "recentTrades": []}"""
                .formatted(id, complex, priceId)));
    }

    @Test
    @DisplayName("004/US4-2 004/FR-017: 상태를 바꾸면 두 구성원의 조회에 보이고, 목록 밖 값은 400이며 행이 그대로다")
    void changesStatus() throws Exception {
        assertThat(status(world.memberA(), "보류")).isEqualTo(204);

        for (Person person : List.of(world.ownerA(), world.memberA())) {
            assertThat(read(person).get("status").stringValue()).isEqualTo("보류");
        }
        List<String> rows = ListingWrite.rows(jdbc);

        MvcResult rejected = write(ListingWrite.STATUS, world.ownerA(), "{\"status\": \"예시 상태\"}");

        assertProblem(rejected, 400, "VALIDATION_FAILED");
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);
    }

    @Test
    @DisplayName("004/US4-3 004/US4-4 004/FR-018: 수정하면 204이고 다섯 값과 버전이 바뀌며, 호와 방문 일시는 비울 수 있고 호가 기록은 그대로다")
    void updatesValuesButNotPrices() throws Exception {
        List<String> prices = prices();

        MvcResult updated = write(ListingWrite.UPDATE, world.memberA(), ListingWrite.UPDATE.validBody(0));

        assertThat(updated.getResponse().getStatus()).isEqualTo(204);
        assertThat(updated.getResponse().getContentAsByteArray()).isEmpty();
        JsonNode listing = read(world.ownerA());
        assertThat(listing.get("dong").stringValue()).isEqualTo("고친동WR11");
        assertThat(listing.get("ho").stringValue()).isEqualTo("고친호WR22");
        assertThat(listing.get("exclusiveArea").decimalValue()).isEqualByComparingTo("59.98");
        assertThat(listing.get("address").stringValue()).isEqualTo("예시동 고친WR 7-7");
        assertThat(listing.get("visitAt").stringValue()).isEqualTo("2026-12-20T10:00");
        assertThat(listing.get("version").intValue()).isOne();
        assertThat(listing.get("askingPrice").get("amount").longValue()).isEqualTo(92000);

        assertThat(update(world.ownerA(), 1, null, null)).isEqualTo(204);

        JsonNode emptied = read(world.ownerA());
        assertThat(emptied.get("ho").isNull()).isTrue();
        assertThat(emptied.get("visitAt").isNull()).isTrue();
        assertThat(emptied.get("version").intValue()).isEqualTo(2);
        assertThat(prices()).isEqualTo(prices);
    }

    @Test
    @DisplayName("004/US4-5 004/FR-019 004/SC-005: 먼저 저장한 값이 남고 옛 버전의 저장은 409이며, 다시 읽은 새 버전으로는 저장된다")
    void rejectsStaleUpdate() throws Exception {
        int opened = read(world.ownerA()).get("version").intValue();
        assertThat(update(world.memberA(), opened, "1203호", "2026-12-24T11:00")).isEqualTo(204);
        List<String> rows = ListingWrite.rows(jdbc);

        MvcResult stale = write(ListingWrite.UPDATE, world.ownerA(), body(opened, "1204호", "2026-12-06T14:30"));

        assertProblem(stale, 409, "LISTING_MODIFIED");
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);
        JsonNode reread = read(world.ownerA());
        assertThat(reread.get("visitAt").stringValue()).isEqualTo("2026-12-24T11:00");
        assertThat(reread.get("version").intValue()).isEqualTo(opened + 1);
        assertThat(update(world.ownerA(), opened + 1, "1204호", "2026-12-24T11:00")).isEqualTo(204);
    }

    @Test
    @DisplayName("004/US4-6 004/FR-017 004/FR-019: 상태를 바꾼 뒤 옛 버전의 수정은 409이고, 상태는 충돌 확인 없이 마지막 값이 남는다")
    void statusChangeConflictsWithOpenEdit() throws Exception {
        assertThat(status(world.memberA(), "포기")).isEqualTo(204);

        assertProblem(write(ListingWrite.UPDATE, world.ownerA(), ListingWrite.UPDATE.validBody(0)), 409,
                "LISTING_MODIFIED");
        assertThat(status(world.ownerA(), "계약")).isEqualTo(204);

        JsonNode listing = read(world.ownerA());
        assertThat(listing.get("status").stringValue()).isEqualTo("계약");
        assertThat(listing.get("version").intValue()).isEqualTo(2);
        assertThat(listing.get("dong").stringValue()).isEqualTo("101동");
    }

    @Test
    @DisplayName("004/US4-7 004/US4-8 004/FR-020 004/FR-021 006/US1-10: 재인증 없이 삭제하면 그 매물과 호가만 없고 관심 단지는 남으며, 이어진 다섯 요청은 404다")
    void deletesThenNotFound() throws Exception {
        long other = register();
        // 재인증이 필요한 요청이면 거절될 만큼 로그인 뒤 시간을 보낸다
        clock.advance(Duration.ofMinutes(10));

        assertThat(write(ListingWrite.DELETE, world.memberA(), null).getResponse().getStatus()).isEqualTo(204);

        assertThat(jdbc.sql("select id from listing").query(Long.class).list()).containsExactly(other);
        assertThat(jdbc.sql("select listing_id from asking_price").query(Long.class).list()).containsExactly(other);
        assertThat(jdbc.sql("select complex_id from interest_complex where household_id = :h")
                .param("h", world.householdA()).query(Long.class).list()).containsExactly(complex);
        assertProblem(mvc.perform(https(get(ListingWrite.LISTINGS + id)).cookie(world.ownerA().cookie())).andReturn(),
                404, "NOT_FOUND");
        for (ListingWrite op : ListingWrite.values()) {
            assertProblem(write(op, world.ownerA(), op.validBody(0)), 404, "NOT_FOUND");
        }
    }

    @Test
    @DisplayName("004/US4-8 004/FR-021: 조회가 매물을 읽은 뒤 호가가 삭제된 상태이면 404다")
    void missingPriceIsNotFound() throws Exception {
        // 호가 없는 매물은 API로 만들 수 없다. 조회 도중 삭제가 커밋된 때를 호가만 지워 흉내 낸다
        jdbc.sql("delete from asking_price where listing_id = :id").param("id", id).update();

        assertProblem(mvc.perform(https(get(ListingWrite.LISTINGS + id)).cookie(world.ownerA().cookie())).andReturn(),
                404, "NOT_FOUND");
    }

    @Test
    @DisplayName("004/US4-11 006/US1-11: 로그인 없는 조회, 수정, 상태 변경, 호가 추가, 삭제는 401이고 행이 그대로다")
    void requiresLogin() throws Exception {
        List<String> rows = ListingWrite.rows(jdbc);

        expectUnauthenticated(mvc.perform(https(get(ListingWrite.LISTINGS + id))));
        for (ListingWrite op : ListingWrite.values()) {
            expectUnauthenticated(mvc.perform(op.mock(Long.toString(id), op.validBody(0))));
        }
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);
    }

    private long register() throws Exception {
        Map<String, Object> body = ListingWrite.createBody(complex);
        body.put("visitAt", "2026-12-06T14:30");
        MvcResult result = mvc.perform(https(post("/api/v1/household/listings")).cookie(world.ownerA().cookie())
                .header(HttpHeaders.ORIGIN, RealServerClient.ORIGIN).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(body))).andReturn();
        assertThat(result.getResponse().getStatus()).isEqualTo(201);
        return json(result).get("listingId").longValue();
    }

    private JsonNode read(Person person) throws Exception {
        return ListingWrite.read(mvc, person.cookie(), id);
    }

    private MvcResult write(ListingWrite op, Person person, String body) throws Exception {
        return mvc.perform(op.mock(Long.toString(id), body).cookie(person.cookie())).andReturn();
    }

    private int status(Person person, String status) throws Exception {
        return write(ListingWrite.STATUS, person, "{\"status\": \"" + status + "\"}").getResponse().getStatus();
    }

    private int update(Person person, int version, String ho, String visitAt) throws Exception {
        return write(ListingWrite.UPDATE, person, body(version, ho, visitAt)).getResponse().getStatus();
    }

    /** 등록한 값에서 호와 방문 일시만 정한 수정 본문. null은 비운다. */
    private static String body(int version, String ho, String visitAt) {
        Map<String, Object> body = ListingWrite.createBody(0);
        body.keySet().retainAll(List.of("dong", "exclusiveArea", "address"));
        body.put("ho", ho);
        body.put("visitAt", visitAt);
        body.put("version", version);
        return JSON.writeValueAsString(body);
    }

    private List<String> prices() {
        return jdbc.sql("select row_to_json(t)::text from asking_price t order by id").query(String.class).list();
    }

    private static void assertProblem(MvcResult result, int status, String code) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(json(result).path("code").stringValue()).isEqualTo(code);
    }

    private static JsonNode json(MvcResult result) throws Exception {
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
