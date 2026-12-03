package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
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
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * B8(조회 몫, FR-011, FR-012, SC-006, research R3): 관심 단지에서 뺀 단지의 매물은 조회가 409 COMPLEX_NOT_INTEREST이고,
 * 관심 단지 목록의 매물 수와 단지 상세의 매물 목록에서 빠지며 남은 매물 수만 보인다. 다른 가구 사람은 같은 매물에 404다.
 * T049(수정, 상태 변경, 삭제 몫): 그 매물의 세 요청도 409 COMPLEX_NOT_INTEREST이고 매물과 호가가 바뀌지 않으며, 다시 추가하면 added_at은 새 시각이다.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class RemovedComplexSecurityTest {

    static final String LISTINGS = "/api/v1/household/listings";
    static final String INTEREST = "/api/v1/household/interest-complexes/";
    static final String ORIGIN = RealServerClient.ORIGIN;
    private static final ObjectMapper JSON = new ObjectMapper();

    // contracts/openapi.yaml components.responses의 ListingConflict complexNotInterest 예시(ComplexNotInterest 예시와 같음)
    static final String COMPLEX_NOT_INTEREST = """
            {"type": "https://example.com/problems/complex-not-interest", "title": "관심 단지가 아닌 단지의 매물입니다", "status": 409,
             "detail": "임장 후보로 다시 추가하면 볼 수 있습니다.", "code": "COMPLEX_NOT_INTEREST"}""";

    /** 뺀 단지의 매물 두 건의 가짜 동, 호, 주소. */
    static final List<String> PLAIN_1 = List.of("뺀단지동RV17", "뺀단지호RV28", "예시동 뺀단지RV 4-12");
    static final List<String> PLAIN_2 = List.of("뺀단지동RV39", "뺀단지호RV40", "예시동 뺀단지RV 6-31");
    static final List<String> PLAIN_ALL = List.of(PLAIN_1.get(0), PLAIN_1.get(1), PLAIN_1.get(2), PLAIN_2.get(0), PLAIN_2.get(1),
            PLAIN_2.get(2));

    @LocalServerPort
    int port;
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    private World world;
    private long removed;
    private long kept;

    @BeforeEach
    void setUp() throws Exception {
        world = new Households(mvc, jdbc, sessions).world();
        Complexes complexes = new Complexes(jdbc);
        removed = complexes.complex("예시마을 1단지");
        kept = complexes.complex("예시마을 2단지");
    }

    @Test
    @DisplayName("T049 B8 FR-011 FR-012 SC-006: 관심 단지를 빼면 그 매물 조회가 계약 예시와 같은 409 COMPLEX_NOT_INTEREST이고 매물 값이 없으며, 목록의 매물 수와 단지 상세의 매물 목록에서 빠지고 남은 매물 수만 보이고, 다른 가구는 404, 다시 추가하면 값과 호가가 그대로 200(MockMvc)")
    void removedComplexListingIsConflictOnMockMvc() throws Exception {
        Cookie owner = world.ownerA().cookie();
        long first = register(owner, removed, PLAIN_1, "92000");
        long second = register(owner, removed, PLAIN_2, "93000");
        register(owner, kept, List.of("남은단지동RV51", "남은단지호RV62", "예시동 남은단지RV 8-1"), "81000");

        // 빼기 전: 조회 200, 목록 매물 수 2, 단지 상세 매물 목록 두 건(나중 것부터)
        MvcResult before = read(owner, first);
        assertThat(before.getResponse().getStatus()).isEqualTo(200);
        assertThat(listingCounts(owner)).containsExactlyInAnyOrder(removed + "=2", kept + "=1");
        JsonNode detail = detail(owner, removed);
        assertThat(detail.path("interest").asBoolean()).isTrue();
        assertThat(ids(detail.path("listings"))).containsExactly(second, first);
        List<String> rows = listingAndPriceRows();

        // member가 뺀다
        assertThat(mvc.perform(https(delete(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(world.memberA().cookie()))
                .andReturn().getResponse().getStatus()).isEqualTo(204);

        for (Cookie cookie : List.of(owner, world.memberA().cookie())) {
            for (long id : List.of(first, second)) {
                MvcResult r = read(cookie, id);
                expectProblem(r.getResponse().getStatus(), r.getResponse().getContentType(), text(r), 409, COMPLEX_NOT_INTEREST, "뺀 단지 매물 " + id);
            }
        }

        // 다른 가구 사람은 같은 매물에 404(그 가구가 그 단지를 관심 단지로 두지 않았을 때와 두었을 때)
        MvcResult other = read(world.ownerB().cookie(), first);
        expectProblem(other.getResponse().getStatus(), other.getResponse().getContentType(), text(other), 404,
                ResponseOrderSecurityTest.NOT_FOUND, "다른 가구, 관심 단지 아님");
        assertThat(mvc.perform(https(put(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(world.ownerB().cookie()))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        other = read(world.ownerB().cookie(), first);
        expectProblem(other.getResponse().getStatus(), other.getResponse().getContentType(), text(other), 404,
                ResponseOrderSecurityTest.NOT_FOUND, "다른 가구, 관심 단지 같음");

        // 목록과 단지 상세: 뺀 단지는 목록에 없고, 단지 상세는 매물 목록 없이 남은 매물 수만, 시트도 남은 매물 수
        assertThat(listingCounts(owner)).containsExactly(kept + "=1");
        detail = detail(owner, removed);
        assertThat(detail.path("interest").asBoolean()).isFalse();
        assertThat(detail.path("listings").isNull()).as("뺀 단지의 매물 목록은 null").isTrue();
        assertThat(detail.path("remainingListingCount").intValue()).isEqualTo(2);
        for (String plain : PLAIN_ALL) {
            assertThat(detail.toString()).as("단지 상세에 뺀 단지 매물 값").doesNotContain(plain);
        }
        assertThat(remainingInSheet(owner)).containsEntry(removed, 2).doesNotContainKey(kept);
        assertThat(listingAndPriceRows()).as("매물과 호가가 바뀌지 않는다").isEqualTo(rows);

        // 다시 추가하면 값과 호가가 그대로
        assertThat(mvc.perform(https(put(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(owner))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        MvcResult after = read(owner, first);
        assertThat(after.getResponse().getStatus()).isEqualTo(200);
        assertThat(JSON.readTree(text(after))).as("다시 추가한 뒤 조회가 빼기 전과 같다").isEqualTo(JSON.readTree(text(before)));
        assertThat(ids(detail(owner, removed).path("listings"))).containsExactly(second, first);
        assertThat(listingCounts(owner)).containsExactlyInAnyOrder(removed + "=2", kept + "=1");
        assertThat(listingAndPriceRows()).isEqualTo(rows);
    }

    @Test
    @DisplayName("T049 B8 FR-012 실서버: 뺀 단지의 매물 조회는 계약 예시와 같은 409 problem+json이고 매물 값이 없으며 MockMvc 본문과 같고, 다른 가구 세션은 404, 다시 추가하면 200")
    void removedComplexListingIsConflictOnRealServer() throws Exception {
        Cookie owner = world.ownerA().cookie();
        long first = register(owner, removed, PLAIN_1, "92000");
        RealServerClient server = new RealServerClient(port);
        String ownerCookie = LoginClient.SESSION_COOKIE + "=" + owner.getValue();
        assertThat(realGet(server, ownerCookie, first).statusCode()).as("빼기 전 실서버 조회").isEqualTo(200);

        assertThat(mvc.perform(https(delete(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(owner))
                .andReturn().getResponse().getStatus()).isEqualTo(204);

        HttpResponse<String> real = realGet(server, ownerCookie, first);
        expectProblem(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body(), 409,
                COMPLEX_NOT_INTEREST, "실서버 뺀 단지 매물");
        MvcResult mock = read(owner, first);
        assertThat(mock.getResponse().getStatus()).isEqualTo(409);
        assertThat(JSON.readTree(text(mock))).as("MockMvc 본문과 같다").isEqualTo(JSON.readTree(real.body()));

        String session = server.login();
        String otherCookie = LoginClient.SESSION_COOKIE + "=" + session;
        assertThat(server.send(HttpRequest.newBuilder(server.url("/api/v1/household")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Cookie", otherCookie)).statusCode()).isEqualTo(201);
        HttpResponse<String> other = realGet(server, otherCookie, first);
        expectProblem(other.statusCode(), other.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), other.body(), 404,
                ResponseOrderSecurityTest.NOT_FOUND, "실서버 다른 가구");

        assertThat(mvc.perform(https(put(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(owner))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(realGet(server, ownerCookie, first).statusCode()).as("다시 추가한 뒤 실서버 조회").isEqualTo(200);
    }

    @Test
    @DisplayName("T049 B8 004/FR-011 004/FR-012 004/SC-006: 관심 단지를 빼면 그 매물의 수정, 상태 변경, 삭제가 owner와 member 모두 계약 예시와 같은 409 COMPLEX_NOT_INTEREST이고 매물과 호가가 바뀌지 않으며, 다른 가구는 관심 단지 여부와 상관없이 404, 다시 추가하면 added_at은 다시 추가한 시각이고 매물과 호가는 그대로이며 세 요청이 204(MockMvc)")
    void removedComplexWritesAreConflictOnMockMvc() throws Exception {
        // 서버 Clock으로 기록하는지 갈리게 지금과 떨어진 시각에 멈춘다(로그인 뒤 앞으로만 옮긴다)
        Instant firstAt = clock.instant().truncatedTo(ChronoUnit.SECONDS).plus(Duration.ofMinutes(3));
        clock.freezeAt(firstAt);
        Cookie owner = world.ownerA().cookie();
        String first = String.valueOf(register(owner, removed, PLAIN_1, "92000"));
        assertThat(addedAt(world.householdA())).as("등록으로 생긴 관심 단지의 시각").isEqualTo(firstAt);
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("매물 행과 호가 행").hasSize(2).anyMatch(row -> row.startsWith(first + "|"));

        assertThat(mvc.perform(https(delete(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(world.memberA().cookie()))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(interestCount(world.householdA())).as("관심 단지 행이 빠졌다").isZero();

        for (Cookie cookie : List.of(owner, world.memberA().cookie())) {
            for (ListingWrite op : ListingWrite.values()) {
                MvcResult r = mvc.perform(op.mock(first, op.validBody(0)).cookie(cookie)).andReturn();
                expectProblem(r.getResponse().getStatus(), r.getResponse().getContentType(), text(r), 409, COMPLEX_NOT_INTEREST, "뺀 단지 매물 " + op);
            }
        }
        assertThat(ListingWrite.rows(jdbc)).as("409 뒤 매물과 호가가 바뀌지 않는다").isEqualTo(rows);

        // 다른 가구 사람은 같은 매물에 404(그 가구가 그 단지를 관심 단지로 두지 않았을 때와 두었을 때)
        for (boolean withInterest : new boolean[] {false, true}) {
            if (withInterest) {
                assertThat(mvc.perform(https(put(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(world.ownerB().cookie()))
                        .andReturn().getResponse().getStatus()).isEqualTo(204);
            }
            for (ListingWrite op : ListingWrite.values()) {
                MvcResult r = mvc.perform(op.mock(first, op.validBody(0)).cookie(world.ownerB().cookie())).andReturn();
                expectProblem(r.getResponse().getStatus(), r.getResponse().getContentType(), text(r), 404, ResponseOrderSecurityTest.NOT_FOUND,
                        (withInterest ? "다른 가구, 관심 단지 같음 " : "다른 가구, 관심 단지 아님 ") + op);
            }
        }
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);

        // 다시 추가: added_at은 새 시각, 매물과 호가는 그대로
        Instant againAt = firstAt.plus(Duration.ofHours(1));
        clock.freezeAt(againAt);
        assertThat(mvc.perform(https(put(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(owner))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        assertThat(addedAt(world.householdA())).as("다시 추가한 시각").isEqualTo(againAt);
        assertThat(ListingWrite.rows(jdbc)).as("다시 추가한 뒤 매물과 호가가 그대로").isEqualTo(rows);

        // 짝: 다시 추가하면 같은 세 요청이 차례로 204다(409가 경로 전체를 막은 것이 아니다)
        for (ListingWrite op : ListingWrite.values()) {
            assertThat(mvc.perform(op.mock(first, op.validBody(0)).cookie(owner)).andReturn().getResponse().getStatus()).as(op.toString())
                    .isEqualTo(204);
        }
        assertThat(ListingWrite.rows(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("T049 B8 004/FR-012 실서버: 뺀 단지 매물의 수정, 상태 변경, 삭제는 계약 예시와 같은 409 COMPLEX_NOT_INTEREST problem+json이고 매물 값이 없으며 MockMvc 본문과 같고 매물과 호가가 바뀌지 않으며, 다시 추가하면 실서버에서 204")
    void removedComplexWritesAreConflictOnRealServer() throws Exception {
        Cookie owner = world.ownerA().cookie();
        String first = String.valueOf(register(owner, removed, PLAIN_1, "92000"));
        RealServerClient server = new RealServerClient(port);
        String ownerCookie = LoginClient.SESSION_COOKIE + "=" + owner.getValue();
        assertThat(mvc.perform(https(delete(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(owner))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("매물 행과 호가 행").hasSize(2);

        for (ListingWrite op : ListingWrite.values()) {
            HttpResponse<String> real = server.send(op.real(server, first, op.validBody(0)).header("Cookie", ownerCookie));
            expectProblem(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body(), 409,
                    COMPLEX_NOT_INTEREST, "실서버 뺀 단지 매물 " + op);
            MvcResult mock = mvc.perform(op.mock(first, op.validBody(0)).cookie(owner)).andReturn();
            assertThat(mock.getResponse().getStatus()).as(op.toString()).isEqualTo(409);
            assertThat(JSON.readTree(text(mock))).as(op + " MockMvc 본문과 같다").isEqualTo(JSON.readTree(real.body()));
        }
        assertThat(ListingWrite.rows(jdbc)).as("409 뒤 매물과 호가가 바뀌지 않는다").isEqualTo(rows);

        assertThat(mvc.perform(https(put(INTEREST + removed)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(owner))
                .andReturn().getResponse().getStatus()).isEqualTo(204);
        for (ListingWrite op : ListingWrite.values()) {
            assertThat(server.send(op.real(server, first, op.validBody(0)).header("Cookie", ownerCookie)).statusCode())
                    .as("다시 추가한 뒤 실서버 " + op).isEqualTo(204);
        }
    }

    private Instant addedAt(long householdId) {
        return jdbc.sql("select added_at from interest_complex where household_id = :h and complex_id = :c")
                .param("h", householdId).param("c", removed).query(Timestamp.class).single().toInstant();
    }

    private long interestCount(long householdId) {
        return jdbc.sql("select count(*) from interest_complex where household_id = :h and complex_id = :c")
                .param("h", householdId).param("c", removed).query(Long.class).single();
    }

    /** 상태 코드, problem+json, 본문이 기대 JSON과 키까지 같고 매물 값이 없다. */
    private static void expectProblem(int status, String contentType, String body, int expectedStatus, String expectedJson, String label) {
        assertThat(status).as(label + " 상태").isEqualTo(expectedStatus);
        assertThat(contentType).as(label).isNotNull();
        assertThat(MediaType.parseMediaType(contentType).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as(label).isTrue();
        assertThat(JSON.readTree(body)).as(label + " 본문").isEqualTo(JSON.readTree(expectedJson));
        for (String plain : PLAIN_ALL) {
            assertThat(body).as(label + " 응답에 매물 값").doesNotContain(plain);
        }
    }

    /** 관심 단지 목록의 "단지 번호=매물 수". */
    private List<String> listingCounts(Cookie cookie) throws Exception {
        List<String> counts = new ArrayList<>();
        for (JsonNode item : getJson(cookie, "/api/v1/household/interest-complexes").path("interestComplexes")) {
            counts.add(item.path("complexId").longValue() + "=" + item.path("listingCount").intValue());
        }
        return counts;
    }

    /** 단지 추가 시트의 단지 번호별 남은 매물 수. */
    private Map<Long, Integer> remainingInSheet(Cookie cookie) throws Exception {
        Map<Long, Integer> remaining = new LinkedHashMap<>();
        for (JsonNode item : getJson(cookie, "/api/v1/complexes").path("complexes")) {
            remaining.put(item.path("complexId").longValue(), item.path("remainingListingCount").intValue());
        }
        return remaining;
    }

    private JsonNode detail(Cookie cookie, long complexId) throws Exception {
        return getJson(cookie, "/api/v1/complexes/" + complexId);
    }

    private JsonNode getJson(Cookie cookie, String path) throws Exception {
        MvcResult r = mvc.perform(https(get(path)).cookie(cookie)).andReturn();
        assertThat(r.getResponse().getStatus()).as(path).isEqualTo(200);
        return JSON.readTree(text(r));
    }

    private static List<Long> ids(JsonNode listings) {
        List<Long> ids = new ArrayList<>();
        listings.forEach(item -> ids.add(item.path("listingId").longValue()));
        return ids;
    }

    /** 매물과 호가 행 전체(암호문은 16진수). */
    private List<String> listingAndPriceRows() {
        List<String> rows = new ArrayList<>(jdbc.sql("""
                select concat_ws('|', id, household_id, complex_id, encode(dong, 'hex'), encode(ho, 'hex'), exclusive_area,
                                 encode(address, 'hex'), visit_at, status, version)
                from listing order by id""").query(String.class).list());
        rows.addAll(jdbc.sql("select concat_ws('|', id, listing_id, amount, source, checked_on) from asking_price order by id")
                .query(String.class).list());
        return rows;
    }

    private long register(Cookie cookie, long complexId, List<String> plain, String askingPrice) throws Exception {
        String body = """
                {"complexId": %d, "dong": %s, "ho": %s, "exclusiveArea": 84.97, "address": %s, "visitAt": "2026-12-06T14:30",
                 "askingPrice": %s, "priceSource": "직방", "checkedOn": "%s"}""".formatted(complexId, q(plain.get(0)), q(plain.get(1)),
                q(plain.get(2)), askingPrice, LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1));
        MvcResult r = mvc.perform(https(post(LISTINGS)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(cookie)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
        assertThat(r.getResponse().getStatus()).as("등록").isEqualTo(201);
        return JSON.readTree(text(r)).path("listingId").longValue();
    }

    private MvcResult read(Cookie cookie, long id) throws Exception {
        return mvc.perform(https(get(LISTINGS + "/" + id)).cookie(cookie)).andReturn();
    }

    private static HttpResponse<String> realGet(RealServerClient server, String cookie, long id) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url(LISTINGS + "/" + id)).GET().header("Cookie", cookie));
    }

    private static String q(String text) {
        return JSON.writeValueAsString(text);
    }

    private static String text(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    private static MockHttpServletRequestBuilder https(MockHttpServletRequestBuilder builder) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        });
    }
}
