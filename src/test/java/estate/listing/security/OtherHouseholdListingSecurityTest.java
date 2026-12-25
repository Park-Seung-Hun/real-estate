package estate.listing.security;

import static estate.support.Https.https;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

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
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * B1(FR-024, SC-004): 다른 가구 매물의 조회, 수정, 상태 변경, 삭제는 없는 매물과 같은 404다. 조회 몫은 US3 단계, 나머지 세 경로는 T047에서 더했다.
 * 006 B1(006/FR-016): 호가 추가도 같은 404이고, 다른 가구의 호가는 호가 이력에 섞이지 않는다.
 * 관심 단지 확인만으로 걸러지는 구현을 잡으려고, 조회하는 가구도 같은 단지를 관심 단지로 둔 장면을 넣는다.
 * 현재 호가 규칙(FR-016, 데이터 모델 asking_price)도 조회 결과라 여기 둔다.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class OtherHouseholdListingSecurityTest {

    static final String LISTINGS = "/api/v1/household/listings";
    static final String INTEREST = "/api/v1/household/interest-complexes/";
    static final String ORIGIN = RealServerClient.ORIGIN;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 가구 A 매물의 가짜 동, 호, 주소. 다른 가구의 응답에 나오면 안 된다. */
    static final List<String> PLAIN_A = List.of("타가구동QM83", "타가구호QM27", "예시동 타가구QM 5-16");

    @LocalServerPort
    int port;
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;

    private World world;
    private long complex;
    private LocalDate today;

    @BeforeEach
    void setUp() throws Exception {
        world = new Households(mvc, jdbc, sessions).world();
        complex = new Complexes(jdbc).complex("예시마을 1단지");
        today = LocalDate.now(ZoneId.of("Asia/Seoul"));
    }

    @Test
    @DisplayName("T047 B1 FR-024 SC-004: 다른 가구의 매물 조회는 조회하는 가구가 그 단지를 관심 단지로 두었든 아니든 409가 아니라 404이고, 없는 번호, 숫자가 아닌 값, long 범위를 넘는 값의 404와 글자까지 같으며 가짜 동, 호, 주소가 없다(MockMvc)")
    void otherHouseholdListingIsNotFoundOnMockMvc() throws Exception {
        long listingA = register(world.ownerA().cookie(), PLAIN_A, "92000");

        // 짝: 같은 가구의 member는 owner가 등록한 매물을 본다
        MvcResult member = read(world.memberA().cookie(), String.valueOf(listingA));
        assertThat(member.getResponse().getStatus()).isEqualTo(200);
        assertThat(JSON.readTree(text(member)).path("dong").asString()).isEqualTo(PLAIN_A.get(0));

        List<String> bodies = new ArrayList<>();
        for (String id : missingListingIds()) {
            MvcResult missing = read(world.ownerB().cookie(), id);
            expectNotFound(missing.getResponse().getStatus(), missing.getResponse().getContentType(), text(missing), "없는 번호 " + id);
            bodies.add(text(missing));
        }

        // 가구 B가 그 단지를 관심 단지로 두지 않음: 409가 아니라 404
        MvcResult notInterest = read(world.ownerB().cookie(), String.valueOf(listingA));
        expectNotFound(notInterest.getResponse().getStatus(), notInterest.getResponse().getContentType(), text(notInterest), "관심 단지 아님");
        bodies.add(text(notInterest));

        // 가구 B도 같은 단지를 관심 단지로 둠(자기 매물 등록으로 관심 단지가 생김): 그래도 404
        long listingB = register(world.ownerB().cookie(), List.of("우리가구동QM41", "우리가구호QM90", "예시동 우리가구QM 2-8"), "88000");
        assertThat(interestRows(world.householdB())).as("가구 B의 관심 단지").isEqualTo(1);
        assertThat(read(world.ownerB().cookie(), String.valueOf(listingB)).getResponse().getStatus()).as("짝: 가구 B는 자기 매물을 본다")
                .isEqualTo(200);
        MvcResult interest = read(world.ownerB().cookie(), String.valueOf(listingA));
        expectNotFound(interest.getResponse().getStatus(), interest.getResponse().getContentType(), text(interest), "관심 단지 같음");
        bodies.add(text(interest));

        assertThat(bodies).as("모든 404 본문이 글자까지 같다").containsOnly(bodies.getFirst());
    }

    @Test
    @DisplayName("T047 B1 FR-024 실서버: 다른 가구의 매물 조회는 관심 단지 여부와 상관없이 계약 예시와 같은 404이고 없는 번호들의 404, MockMvc 본문과 같으며 가짜 동, 호, 주소가 없고, 자기 매물은 200")
    void otherHouseholdListingIsNotFoundOnRealServer() throws Exception {
        long listingA = register(world.ownerA().cookie(), PLAIN_A, "92000");
        RealServerClient server = new RealServerClient(port);
        String session = server.login();
        String cookie = LoginClient.SESSION_COOKIE + "=" + session;
        Cookie mockCookie = new Cookie(LoginClient.SESSION_COOKIE, session);
        assertThat(server.send(HttpRequest.newBuilder(server.url("/api/v1/household")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Cookie", cookie)).statusCode()).isEqualTo(201);

        List<String> ids = new ArrayList<>(missingListingIds());
        ids.add(String.valueOf(listingA));
        List<String> bodies = new ArrayList<>();
        for (boolean withInterest : new boolean[] {false, true}) {
            if (withInterest) {
                assertThat(server.send(HttpRequest.newBuilder(server.url(INTEREST + complex)).PUT(HttpRequest.BodyPublishers.noBody())
                        .header("Origin", ORIGIN).header("Cookie", cookie)).statusCode()).as("관심 단지 추가").isEqualTo(204);
            }
            for (String id : ids) {
                String label = (withInterest ? "관심 단지 같음 " : "관심 단지 아님 ") + id;
                HttpResponse<String> real = server.send(HttpRequest.newBuilder(server.url(LISTINGS + "/" + id)).GET().header("Cookie", cookie));
                expectNotFound(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body(), label);
                MvcResult mock = read(mockCookie, id);
                assertThat(mock.getResponse().getStatus()).as(label).isEqualTo(404);
                assertThat(JSON.readTree(text(mock))).as(label + " MockMvc 본문과 같다").isEqualTo(JSON.readTree(real.body()));
                bodies.add(real.body());
            }
        }
        assertThat(bodies).as("실서버의 모든 404 본문이 글자까지 같다").containsOnly(bodies.getFirst());

        // 짝: 같은 세션이 자기 가구 매물을 등록하면 실서버에서 200이다
        long own = register(mockCookie, List.of("실서버동QM12", "실서버호QM34", "예시동 실서버QM 1-2"), "70000");
        assertThat(server.send(HttpRequest.newBuilder(server.url(LISTINGS + "/" + own)).GET().header("Cookie", cookie)).statusCode())
                .isEqualTo(200);
    }

    @Test
    @DisplayName("T047 B1 004/FR-016 006/FR-001 006/FR-016 데이터 모델 asking_price: 조회의 현재 호가는 확인 날짜가 가장 늦은 것, 같은 날이면 번호가 큰 것이고, 호가 이력은 그 순서로 모두 담으며, 다른 가구 매물의 호가는 섞이지 않는다")
    void currentAskingPriceIsLatestCheckedOnThenId() throws Exception {
        long listingA = register(world.ownerA().cookie(), PLAIN_A, "92000"); // 첫 호가: today - 10일
        // 번호 순서와 날짜 순서를 어긋나게 넣는다. 번호만 보면 마지막 행(today - 7일), 날짜만 보면 같은 날의 두 행 중 어느 것이든 나온다
        insertPrice(listingA, 93000, "호갱노노", today.minusDays(3));
        insertPrice(listingA, 94000, "KB부동산", today.minusDays(5));
        insertPrice(listingA, 95000, "중개사무소", today.minusDays(3));
        insertPrice(listingA, 96000, "기타", today.minusDays(7));
        // 다른 가구 매물에 더 늦은 날짜와 더 큰 번호의 호가
        long listingB = register(world.ownerB().cookie(), List.of("옆가구동QM55", "옆가구호QM66", "예시동 옆가구QM 3-3"), "80000");
        insertPrice(listingB, 99000, "직방", today);

        MvcResult read = read(world.ownerA().cookie(), String.valueOf(listingA));
        assertThat(read.getResponse().getStatus()).isEqualTo(200);
        JsonNode listing = JSON.readTree(text(read));
        JsonNode price = listing.path("askingPrice");
        assertThat(price.path("amount").longValue()).isEqualTo(95000);
        assertThat(price.path("source").asString()).isEqualTo("중개사무소");
        assertThat(price.path("checkedOn").asString()).isEqualTo(today.minusDays(3).toString());
        assertThat(listing.path("askingPrices")).as("가구 A의 호가만 순서대로").extracting(p -> p.path("amount").longValue())
                .containsExactly(95000L, 93000L, 94000L, 96000L, 92000L);

        // 짝: 가구 B 매물의 현재 호가는 B의 가장 늦은 행이고 B의 이력에는 그 호가가 있다
        JsonNode listingOfB = JSON.readTree(text(read(world.ownerB().cookie(), String.valueOf(listingB))));
        assertThat(listingOfB.path("askingPrice").path("amount").longValue()).isEqualTo(99000);
        assertThat(listingOfB.path("askingPrices")).extracting(p -> p.path("amount").longValue()).containsExactly(99000L, 80000L);
    }

    @Test
    @DisplayName("T047 B1 004/FR-023 004/FR-024 004/SC-004 006/FR-016 006/SC-004 006/US1-8: 다른 가구 매물의 수정, 상태 변경, 호가 추가, 삭제는 받아들일 본문이든 깨진 JSON이든, 그 가구가 그 단지를 관심 단지로 두었든 아니든 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값과 글자까지 같은 404이고 매물과 호가가 바뀌지 않으며, 같은 가구 member의 같은 요청은 호가 추가가 201, 나머지가 204(MockMvc)")
    void otherHouseholdWritesAreNotFoundOnMockMvc() throws Exception {
        long listingA = register(world.ownerA().cookie(), PLAIN_A, "92000");
        insertPrice(listingA, 93000, "호갱노노", today.minusDays(3));
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("가구 A의 매물 행 하나와 호가 행 둘").hasSize(3)
                .anyMatch(row -> row.startsWith(listingA + "|" + world.householdA() + "|"));

        List<String> ids = new ArrayList<>(missingListingIds());
        ids.add(String.valueOf(listingA));
        List<String> bodies = new ArrayList<>();
        for (boolean withInterest : new boolean[] {false, true}) {
            if (withInterest) {
                addInterest(world.ownerB().cookie());
                assertThat(interestRows(world.householdB())).as("가구 B의 관심 단지").isEqualTo(1);
            }
            for (ListingWrite op : ListingWrite.values()) {
                for (String body : bodiesOf(op)) {
                    for (String id : ids) {
                        String label = "%s %s %s 본문 %s".formatted(withInterest ? "관심 단지 같음" : "관심 단지 아님", op, id, body);
                        MvcResult r = mvc.perform(op.mock(id, body).cookie(world.ownerB().cookie())).andReturn();
                        expectNotFound(r.getResponse().getStatus(), r.getResponse().getContentType(), text(r), label);
                        bodies.add(text(r));
                    }
                }
            }
        }
        assertThat(bodies).as("모든 404 본문이 글자까지 같다").containsOnly(bodies.getFirst());
        assertThat(ListingWrite.rows(jdbc)).as("가구 B의 요청 뒤 가구 A의 매물과 호가가 그대로").isEqualTo(rows);

        // 짝: 같은 가구 member가 같은 본문으로 보내면 차례로 성공하고 마지막 삭제로 행이 없어진다
        for (ListingWrite op : ListingWrite.values()) {
            assertThat(mvc.perform(op.mock(String.valueOf(listingA), op.validBody(0)).cookie(world.memberA().cookie())).andReturn()
                    .getResponse().getStatus()).as("member의 " + op).isEqualTo(op.okStatus());
        }
        assertThat(ListingWrite.rows(jdbc)).isEmpty();
    }

    @Test
    @DisplayName("T047 B1 004/FR-024 006/FR-016 006/SC-004 실서버: 다른 가구 매물의 수정, 상태 변경, 호가 추가, 삭제는 받아들일 본문이든 깨진 JSON이든 관심 단지 여부와 상관없이 계약 예시와 같은 404이고 없는 번호들의 404, MockMvc 본문과 같으며 매물과 호가가 바뀌지 않고, 자기 매물은 호가 추가가 201, 나머지가 204")
    void otherHouseholdWritesAreNotFoundOnRealServer() throws Exception {
        long listingA = register(world.ownerA().cookie(), PLAIN_A, "92000");
        RealServerClient server = new RealServerClient(port);
        String session = server.login();
        String cookie = LoginClient.SESSION_COOKIE + "=" + session;
        Cookie mockCookie = new Cookie(LoginClient.SESSION_COOKIE, session);
        assertThat(server.send(HttpRequest.newBuilder(server.url("/api/v1/household")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Cookie", cookie)).statusCode()).isEqualTo(201);
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("가구 A의 매물 행과 호가 행").hasSize(2);

        List<String> ids = new ArrayList<>(missingListingIds());
        ids.add(String.valueOf(listingA));
        List<String> bodies = new ArrayList<>();
        for (boolean withInterest : new boolean[] {false, true}) {
            if (withInterest) {
                assertThat(server.send(HttpRequest.newBuilder(server.url(INTEREST + complex)).PUT(HttpRequest.BodyPublishers.noBody())
                        .header("Origin", ORIGIN).header("Cookie", cookie)).statusCode()).as("관심 단지 추가").isEqualTo(204);
            }
            for (ListingWrite op : ListingWrite.values()) {
                for (String body : bodiesOf(op)) {
                    for (String id : ids) {
                        String label = "%s %s %s 본문 %s".formatted(withInterest ? "관심 단지 같음" : "관심 단지 아님", op, id, body);
                        HttpResponse<String> real = server.send(op.real(server, id, body).header("Cookie", cookie));
                        expectNotFound(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body(), label);
                        MvcResult mock = mvc.perform(op.mock(id, body).cookie(mockCookie)).andReturn();
                        assertThat(mock.getResponse().getStatus()).as(label).isEqualTo(404);
                        assertThat(JSON.readTree(text(mock))).as(label + " MockMvc 본문과 같다").isEqualTo(JSON.readTree(real.body()));
                        bodies.add(real.body());
                    }
                }
            }
        }
        assertThat(bodies).as("실서버의 모든 404 본문이 글자까지 같다").containsOnly(bodies.getFirst());
        assertThat(ListingWrite.rows(jdbc)).as("다른 가구 세션의 요청 뒤 가구 A의 매물과 호가가 그대로").isEqualTo(rows);

        // 짝: 같은 세션이 자기 가구 매물을 등록하면 실서버에서 네 요청이 차례로 성공한다
        String own = String.valueOf(register(mockCookie, List.of("실서버동QM56", "실서버호QM78", "예시동 실서버QM 3-4"), "70000"));
        for (ListingWrite op : ListingWrite.values()) {
            assertThat(server.send(op.real(server, own, op.validBody(0)).header("Cookie", cookie)).statusCode()).as("자기 매물 " + op)
                    .isEqualTo(op.okStatus());
        }
    }

    /** 받아들일 본문과 깨진 JSON. 삭제는 본문 없음 하나다. */
    private static List<String> bodiesOf(ListingWrite op) {
        return Stream.of(op.validBody(0), op.brokenBody()).distinct().toList();
    }

    private void addInterest(Cookie cookie) throws Exception {
        assertThat(mvc.perform(https(put(INTEREST + complex)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(cookie)).andReturn()
                .getResponse().getStatus()).as("관심 단지 추가").isEqualTo(204);
    }

    private void insertPrice(long listingId, long amount, String source, LocalDate checkedOn) {
        jdbc.sql("insert into asking_price (id, listing_id, amount, source, checked_on)"
                        + " values (nextval('asking_price_id_seq'), :l, :a, :s, :d)")
                .param("l", listingId).param("a", amount).param("s", source).param("d", checkedOn).update();
    }

    /** 없는 번호(시퀀스가 준 값보다 큼), 0, 숫자가 아닌 값, long 범위를 넘는 값. */
    private List<String> missingListingIds() {
        long unused = jdbc.sql("select last_value from listing_id_seq").query(Long.class).single() + 1000;
        return List.of(String.valueOf(unused), "0", "abc", "9223372036854775808");
    }

    /** 계약 NotFound 예시와 같은 404 problem+json이고 가구 A 매물의 가짜 값이 없다. */
    private static void expectNotFound(int status, String contentType, String body, String label) {
        assertThat(status).as(label + " 상태").isEqualTo(404);
        assertThat(contentType).as(label).isNotNull();
        assertThat(MediaType.parseMediaType(contentType).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as(label).isTrue();
        assertThat(JSON.readTree(body)).as(label + " 본문").isEqualTo(JSON.readTree(ResponseOrderSecurityTest.NOT_FOUND));
        for (String plain : PLAIN_A) {
            assertThat(body).as(label + " 응답에 가구 A 매물 값").doesNotContain(plain);
        }
    }

    private long register(Cookie cookie, List<String> plain, String askingPrice) throws Exception {
        String body = """
                {"complexId": %d, "dong": %s, "ho": %s, "exclusiveArea": 84.97, "address": %s, "askingPrice": %s,
                 "priceSource": "직방", "checkedOn": "%s"}""".formatted(complex, q(plain.get(0)), q(plain.get(1)), q(plain.get(2)),
                askingPrice, today.minusDays(10));
        MvcResult r = mvc.perform(https(post(LISTINGS)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(cookie)
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
        assertThat(r.getResponse().getStatus()).as("등록").isEqualTo(201);
        return JSON.readTree(text(r)).path("listingId").longValue();
    }

    private MvcResult read(Cookie cookie, String id) throws Exception {
        return mvc.perform(https(get(LISTINGS + "/" + id)).cookie(cookie)).andReturn();
    }

    private long interestRows(long household) {
        return jdbc.sql("select count(*) from interest_complex where household_id = :h and complex_id = :c")
                .param("h", household).param("c", complex).query(Long.class).single();
    }

    private static String q(String text) {
        return JSON.writeValueAsString(text);
    }

    private static String text(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }
}
