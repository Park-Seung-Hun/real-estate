package estate.listing.security;

import static estate.support.Https.https;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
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
import estate.support.ListingWrite;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * B3 응답 순서(FR-023, research R3). 오류 본문은 계약 예시와 키까지 같고, MockMvc와 실제 서버(RANDOM_PORT)가 같은 본문이다.
 * T017(US1 몫): 관심 단지 목록과 단지 추가 시트의 단지 목록. 로그인 없음 401, 가구 없음 403 NO_HOUSEHOLD(US1-12).
 * T027(US2 몫): 단지 상세, 실거래 목록, 관심 단지 추가와 빼기의 없는 단지 404(US2-13)와 그보다 먼저인 401, 403.
 * T039(US3 몫): 매물 등록은 본문이 틀려도 로그인 없음 401, 가구 없음 403 NO_HOUSEHOLD가 먼저이고 그다음 400이다.
 * T050(US4 몫): 매물 수정과 상태 변경은 본문이 틀려도 401, 403, 다른 가구 매물 404가 먼저이고, 자기 매물은 400, 그다음 409다.
 * 006 B3(호가 추가 몫): 호가 추가도 T050과 같은 순서이고, 다른 Origin의 403 ORIGIN_REJECTED는 로그인 다음, 가구 확인보다 먼저다.
 * 006 B3(추이 몫): 실거래 추이는 area가 없거나 틀려도 401, 403, 없는 단지 404가 먼저이고 그다음 400이다.
 * 오류가 경로 전체를 막아서 나온 것이 아님을 보려고, 같은 경로가 로그인하고 가구가 있으면 200인 짝을 함께 확인한다.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class ResponseOrderSecurityTest {

    static final String[] LIST_PATHS = {"/api/v1/household/interest-complexes", "/api/v1/complexes"};
    static final String ORIGIN = RealServerClient.ORIGIN;
    private static final ObjectMapper JSON = new ObjectMapper();

    // contracts/openapi.yaml components.responses의 Unauthenticated, NoHousehold 예시
    static final String UNAUTHENTICATED = """
            {"type": "https://example.com/problems/unauthenticated", "title": "로그인이 필요합니다", "status": 401,
             "detail": "다시 로그인해 주세요.", "code": "UNAUTHENTICATED"}""";
    static final String NO_HOUSEHOLD = """
            {"type": "https://example.com/problems/no-household", "title": "가구가 없습니다", "status": 403,
             "detail": "가구를 만들거나 초대 링크로 들어온 뒤 다시 시도해 주세요.", "code": "NO_HOUSEHOLD"}""";

    @LocalServerPort
    int port;
    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;

    private RealServerClient server;
    private Households households;

    @BeforeEach
    void setUp() {
        server = new RealServerClient(port);
        households = new Households(mvc, jdbc, sessions);
    }

    @Test
    @DisplayName("T017 B3 FR-023: 로그인 없는 관심 단지 목록과 시트 목록은 MockMvc에서 401 UNAUTHENTICATED이고, 로그인하고 가구가 있으면 200")
    void listsWithoutLoginOnMockMvc() throws Exception {
        for (String path : LIST_PATHS) {
            expectExactProblem(mvc.perform(https(get(path))).andReturn(), 401, UNAUTHENTICATED);
        }

        Person person = households.newPerson();
        households.createHousehold(person);
        for (String path : LIST_PATHS) {
            expectOk(mvc.perform(https(get(path)).cookie(person.cookie())).andReturn(), path);
        }
    }

    @Test
    @DisplayName("T017 B3 FR-023 US1-12: 가구 없는 사람의 관심 단지 목록과 시트 목록은 MockMvc에서 403 NO_HOUSEHOLD이고, 가구를 만든 뒤에는 200")
    void listsWithoutHouseholdOnMockMvc() throws Exception {
        Person person = households.newPerson();
        for (String path : LIST_PATHS) {
            expectExactProblem(mvc.perform(https(get(path)).cookie(person.cookie())).andReturn(), 403, NO_HOUSEHOLD);
        }

        households.createHousehold(person);
        for (String path : LIST_PATHS) {
            expectOk(mvc.perform(https(get(path)).cookie(person.cookie())).andReturn(), path);
        }
    }

    @Test
    @DisplayName("T017 B3 FR-023 실서버: 로그인 없는 관심 단지 목록과 시트 목록은 401 UNAUTHENTICATED problem+json이고 계약 예시, MockMvc 본문과 같으며, 로그인하고 가구가 있으면 200")
    void listsWithoutLoginOnRealServer() throws Exception {
        for (String path : LIST_PATHS) {
            JsonNode real = expectExactProblem(server.send(HttpRequest.newBuilder(server.url(path)).GET()), 401, UNAUTHENTICATED);
            MvcResult mock = mvc.perform(https(get(path))).andReturn();
            assertThat(mock.getResponse().getStatus()).as(path).isEqualTo(401);
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("MockMvc 본문과 같다").isEqualTo(real);
        }

        String session = server.login();
        assertThat(create(session).statusCode()).isEqualTo(201);
        for (String path : LIST_PATHS) {
            assertThat(realGet(session, path).statusCode()).as(path).isEqualTo(200);
        }
    }

    @Test
    @DisplayName("T017 B3 FR-023 US1-12 실서버: 가구 없는 사람의 관심 단지 목록과 시트 목록은 403 NO_HOUSEHOLD problem+json이고 계약 예시, MockMvc 본문과 같으며, 가구를 만든 뒤에는 200")
    void listsWithoutHouseholdOnRealServer() throws Exception {
        String session = server.login();
        for (String path : LIST_PATHS) {
            JsonNode real = expectExactProblem(realGet(session, path), 403, NO_HOUSEHOLD);
            MvcResult mock = mvc.perform(https(get(path)).cookie(new Cookie(LoginClient.SESSION_COOKIE, session))).andReturn();
            assertThat(mock.getResponse().getStatus()).as(path).isEqualTo(403);
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("MockMvc 본문과 같다").isEqualTo(real);
        }

        assertThat(create(session).statusCode()).isEqualTo(201);
        for (String path : LIST_PATHS) {
            assertThat(realGet(session, path).statusCode()).as(path).isEqualTo(200);
        }
    }

    /** T027의 단지 경로 하나. path는 단지 번호 자리를 %s로 둔다. */
    record ComplexOp(String method, String path, int success) {
        String at(String id) {
            return path.formatted(id);
        }

        MockHttpServletRequestBuilder mock(String id) {
            MockHttpServletRequestBuilder builder = https(request(HttpMethod.valueOf(method), at(id)));
            return method.equals("GET") ? builder : builder.header(HttpHeaders.ORIGIN, ORIGIN);
        }

        HttpRequest.Builder real(RealServerClient server, String id) {
            HttpRequest.Builder builder = HttpRequest.newBuilder(server.url(at(id))).method(method, HttpRequest.BodyPublishers.noBody());
            return method.equals("GET") ? builder : builder.header("Origin", ORIGIN);
        }
    }

    // contracts/openapi.yaml components.responses의 NotFound 예시
    static final String NOT_FOUND = """
            {"type": "https://example.com/problems/not-found", "title": "찾을 수 없습니다", "status": 404,
             "detail": "주소를 확인해 주세요.", "code": "NOT_FOUND"}""";

    // 실거래 목록은 올바른 area를 붙여 입력 검증이 아니라 경로의 단지로 갈리게 한다
    static final List<ComplexOp> COMPLEX_OPS = List.of(
            new ComplexOp("GET", "/api/v1/complexes/%s", 200),
            new ComplexOp("GET", "/api/v1/complexes/%s/trades?area=84.97&limit=20", 200),
            new ComplexOp("PUT", "/api/v1/household/interest-complexes/%s", 204),
            new ComplexOp("DELETE", "/api/v1/household/interest-complexes/%s", 204));

    /** 없는 단지 번호(시퀀스가 지금까지 준 값보다 큼), 숫자가 아닌 값, long 범위를 넘는 값. */
    private List<String> missingComplexIds() {
        long unused = jdbc.sql("select last_value from complex_id_seq").query(Long.class).single() + 1000;
        return List.of(String.valueOf(unused), "abc", "9223372036854775808");
    }

    @Test
    @DisplayName("T027 B3 US2-13 FR-023: 없는 단지 번호, abc, long 범위를 넘는 번호의 단지 상세, 실거래 목록, 관심 단지 추가와 빼기는 MockMvc에서 계약 예시와 같은 404 본문이고, 있는 단지는 200과 204")
    void missingComplexOnMockMvc() throws Exception {
        Person person = households.newPerson();
        long household = households.createHousehold(person);
        long complex = new Complexes(jdbc).complex("예시마을 1단지");

        for (ComplexOp op : COMPLEX_OPS) {
            List<String> bodies = new ArrayList<>();
            for (String id : missingComplexIds()) {
                MvcResult result = mvc.perform(op.mock(id).cookie(person.cookie())).andReturn();
                expectExactProblem(result, 404, NOT_FOUND);
                bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
            }
            assertThat(bodies).as("%s %s의 세 404 본문이 글자까지 같다", op.method(), op.path()).containsOnly(bodies.getFirst());
        }
        assertThat(interestRows(household)).as("없는 단지의 추가가 행을 남기지 않는다").isZero();

        // 짝: 있는 단지에서는 같은 경로가 성공한다(404가 경로 전체를 막은 것이 아니다)
        for (ComplexOp op : COMPLEX_OPS) {
            MvcResult result = mvc.perform(op.mock(String.valueOf(complex)).cookie(person.cookie())).andReturn();
            assertThat(result.getResponse().getStatus()).as("%s %s", op.method(), op.path()).isEqualTo(op.success());
        }
    }

    @Test
    @DisplayName("T027 B3 R3: 없는 단지의 실거래 목록은 area가 없거나 틀려도 400보다 404가 먼저이고, 있는 단지에서는 같은 질의 값이 400이다")
    void missingComplexBeforeValidation() throws Exception {
        Person person = households.newPerson();
        households.createHousehold(person);
        long complex = new Complexes(jdbc).complex("예시마을 1단지");

        for (String query : new String[] {"", "?area=abc", "?area=84.97&limit=0"}) {
            for (String id : missingComplexIds()) {
                expectExactProblem(mvc.perform(https(get("/api/v1/complexes/" + id + "/trades" + query)).cookie(person.cookie()))
                        .andReturn(), 404, NOT_FOUND);
            }
            MvcResult existing = mvc.perform(https(get("/api/v1/complexes/" + complex + "/trades" + query)).cookie(person.cookie()))
                    .andReturn();
            assertThat(existing.getResponse().getStatus()).as("있는 단지의 trades%s", query).isEqualTo(400);
        }
    }

    @Test
    @DisplayName("T027 B3 FR-023: 단지 경로 넷은 로그인 없으면 단지가 있든 없든 401 UNAUTHENTICATED이고, 가구가 없으면 403 NO_HOUSEHOLD로 404보다 먼저다(MockMvc)")
    void complexPathsCheckLoginAndHousehold() throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        List<String> ids = new ArrayList<>(missingComplexIds());
        ids.add(String.valueOf(complex));
        Person loner = households.newPerson();

        for (ComplexOp op : COMPLEX_OPS) {
            for (String id : ids) {
                expectExactProblem(mvc.perform(op.mock(id)).andReturn(), 401, UNAUTHENTICATED);
                expectExactProblem(mvc.perform(op.mock(id).cookie(loner.cookie())).andReturn(), 403, NO_HOUSEHOLD);
            }
        }
        assertThat(jdbc.sql("select count(*) from interest_complex").query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("T027 B3 US2-13 FR-023 실서버: 단지 경로 넷의 없는 단지, abc, long 범위를 넘는 번호는 계약 예시, MockMvc와 같은 404 본문이고, 그 전에 로그인 없음 401과 가구 없음 403이 먼저다")
    void missingComplexOnRealServer() throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        String session = server.login();
        String cookie = LoginClient.SESSION_COOKIE + "=" + session;
        List<String> missing = missingComplexIds();

        for (ComplexOp op : COMPLEX_OPS) {
            for (String id : missing) {
                expectExactProblem(server.send(op.real(server, id)), 401, UNAUTHENTICATED);
                expectExactProblem(server.send(op.real(server, id).header("Cookie", cookie)), 403, NO_HOUSEHOLD);
            }
        }

        assertThat(create(session).statusCode()).isEqualTo(201);
        for (ComplexOp op : COMPLEX_OPS) {
            for (String id : missing) {
                JsonNode real = expectExactProblem(server.send(op.real(server, id).header("Cookie", cookie)), 404, NOT_FOUND);
                MvcResult mock = mvc.perform(op.mock(id).cookie(new Cookie(LoginClient.SESSION_COOKIE, session))).andReturn();
                assertThat(mock.getResponse().getStatus()).as("%s %s", op.method(), op.at(id)).isEqualTo(404);
                assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("MockMvc 본문과 같다")
                        .isEqualTo(real);
            }
        }
        for (ComplexOp op : COMPLEX_OPS) {
            assertThat(server.send(op.real(server, String.valueOf(complex)).header("Cookie", cookie)).statusCode())
                    .as("%s %s", op.method(), op.path()).isEqualTo(op.success());
        }
    }

    @Test
    @DisplayName("T025 B10 B6 R4 실서버: 실거래 목록의 area 누락과 틀린 형식, 범위 밖과 숫자 아닌 limit, 틀린 cursor는 400 Problem이고 pointer는 질의 값 이름이며 보낸 값을 되돌려 주지 않고 MockMvc 본문과 같다")
    void tradeQueryErrorsOnRealServer() throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        String session = server.login();
        assertThat(create(session).statusCode()).isEqualTo(201);
        String path = "/api/v1/complexes/" + complex + "/trades";

        // 짝: 올바른 값은 실서버에서 200이다
        for (String query : new String[] {"?area=84.97&limit=20", "?area=59.98&limit=1", "?area=84.97&limit=50"}) {
            assertThat(realGet(session, path + query).statusCode()).as(query).isEqualTo(200);
        }

        // 보낸 값이 본문에 되돌아오는지 보려고 다른 글자와 겹치지 않는 특이한 가짜 값을 쓴다
        String[][] cases = {
                {"?limit=20", "area", null},
                {"?area=qzxv9137&limit=20", "area", "qzxv9137"},
                {"?area=61.937&limit=20", "area", "61.937"},
                {"?area=84.97&limit=987654", "limit", "987654"},
                {"?area=84.97&limit=zqvx4826", "limit", "zqvx4826"},
                {"?area=84.97&limit=20&cursor=Zq9xVw7Kp3", "cursor", "Zq9xVw7Kp3"},
        };
        for (String[] c : cases) {
            String query = c[0];
            HttpResponse<String> real = realGet(session, path + query);
            assertThat(real.statusCode()).as(query).isEqualTo(400);
            assertThat(MediaType.parseMediaType(real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow())
                    .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as("%s의 Content-Type", query).isTrue();
            JsonNode body = JSON.readTree(real.body());
            // contracts/openapi.yaml의 ValidationFailed: type, title, status, code는 이 오류에서 늘 같다. detail 문구는 비교하지 않는다
            assertThat(body.path("type").asString()).as(query).isEqualTo("https://example.com/problems/validation-failed");
            assertThat(body.path("title").asString()).as(query).isEqualTo("입력값이 올바르지 않습니다");
            assertThat(body.path("status").isIntegralNumber()).as(query).isTrue();
            assertThat(body.path("status").intValue()).as(query).isEqualTo(400);
            assertThat(body.path("code").asString()).as(query).isEqualTo("VALIDATION_FAILED");
            assertThat(body.path("errors").isArray()).as(query).isTrue();
            assertThat(body.path("errors")).as(query).hasSize(1);
            assertThat(body.path("errors").get(0).path("pointer").asString()).as(query).isEqualTo(c[1]);
            assertThat(body.path("errors").get(0).path("detail").isString()).as(query).isTrue();
            if (c[2] != null) {
                assertThat(real.body()).as("%s의 본문에 보낸 값이 없다", query).doesNotContain(c[2]);
            }

            MvcResult mock = mvc.perform(https(get(path + query)).cookie(new Cookie(LoginClient.SESSION_COOKIE, session))).andReturn();
            assertThat(mock.getResponse().getStatus()).as(query).isEqualTo(400);
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("%s의 MockMvc 본문과 같다", query)
                    .isEqualTo(body);
        }
    }

    private static MockHttpServletRequestBuilder trend(String id, String query) {
        return https(get("/api/v1/complexes/" + id + "/trade-trend" + query));
    }

    @Test
    @DisplayName("006/FR-015 006/US3-9: area가 없거나 틀린 실거래 추이는 로그인 없으면 401, 가구가 없으면 403 NO_HOUSEHOLD, 없는 단지와 abc와 long 범위를 넘는 번호면 404가 먼저이고, 있는 단지에서만 pointer가 area인 400이며 보낸 값을 되돌려 주지 않고, 올바른 area는 있는 단지면 200이고 없는 단지면 404(MockMvc)")
    void trendOrderOnMockMvc() throws Exception {
        String complex = String.valueOf(new Complexes(jdbc).complex("예시마을 1단지"));
        List<String> missing = missingComplexIds();
        List<String> ids = new ArrayList<>(missing);
        ids.add(complex);
        Person loner = households.newPerson();
        Person person = households.newPerson();
        households.createHousehold(person);

        for (String query : new String[] {"", "?area=qzxv9137"}) {
            for (String id : ids) {
                expectExactProblem(mvc.perform(trend(id, query)).andReturn(), 401, UNAUTHENTICATED);
                expectExactProblem(mvc.perform(trend(id, query).cookie(loner.cookie())).andReturn(), 403, NO_HOUSEHOLD);
            }
            for (String id : missing) {
                expectExactProblem(mvc.perform(trend(id, query).cookie(person.cookie())).andReturn(), 404, NOT_FOUND);
            }
            MvcResult existing = mvc.perform(trend(complex, query).cookie(person.cookie())).andReturn();
            String body = existing.getResponse().getContentAsString(StandardCharsets.UTF_8);
            expectValidationPointer(existing.getResponse().getStatus(), existing.getResponse().getContentType(), body, "area");
            assertThat(body).as("보낸 값이 본문에 없다").doesNotContain("qzxv9137");
        }

        // 짝: 올바른 area는 200이다(위 거절이 경로 전체를 막은 것이 아니다)
        expectOk(mvc.perform(trend(complex, "?area=84.97").cookie(person.cookie())).andReturn(), "trade-trend");
        for (String id : missing) {
            expectExactProblem(mvc.perform(trend(id, "?area=84.97").cookie(person.cookie())).andReturn(), 404, NOT_FOUND);
        }
    }

    static final String LISTINGS = "/api/v1/household/listings";

    /** T039 매물 등록 본문. 호가 확인 날짜는 한국 시간 어제다. */
    private static String listingBody(long complex, String dong, String askingPrice) {
        return """
                {"complexId": %d, "dong": %s, "exclusiveArea": 84.97, "address": "예시동 123-4", "askingPrice": %s,
                 "priceSource": "직방", "checkedOn": "%s"}""".formatted(complex, dong, askingPrice,
                LocalDate.now(ZoneId.of("Asia/Seoul")).minusDays(1));
    }

    /** T039 가구가 있으면 400이 되는 등록 본문과 그 pointer. complexId는 있는 단지다. */
    private static List<String[]> invalidListingBodies(long complex) {
        String valid = listingBody(complex, "\"검증동\"", "92000");
        return List.of(
                new String[] {listingBody(complex, "\"" + "가".repeat(21) + "\"", "92000"), "#/dong"},
                new String[] {listingBody(complex, "\"검증동\"", "\"92000\""), "#/askingPrice"},
                new String[] {valid.substring(0, valid.length() - 1) + ", \"memo\": 1}", "#"},
                new String[] {valid.substring(0, valid.length() - 1), "#"},
                new String[] {"", "#"});
    }

    private static MockHttpServletRequestBuilder registerListing(String body) {
        return https(post(LISTINGS)).header(HttpHeaders.ORIGIN, ORIGIN).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private HttpRequest.Builder realRegisterListing(String body) {
        return HttpRequest.newBuilder(server.url(LISTINGS)).POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .header("Origin", ORIGIN).header("Content-Type", MediaType.APPLICATION_JSON_VALUE);
    }

    @Test
    @DisplayName("T039 B3 FR-023: 틀린 본문의 매물 등록은 로그인 없으면 401 UNAUTHENTICATED, 가구가 없으면 403 NO_HOUSEHOLD이고, 가구를 만든 뒤에야 400 VALIDATION_FAILED이며 올바른 본문은 201(MockMvc)")
    void listingRegisterOrderOnMockMvc() throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        Person person = households.newPerson();
        List<String[]> invalid = invalidListingBodies(complex);

        for (String[] c : invalid) {
            expectExactProblem(mvc.perform(registerListing(c[0])).andReturn(), 401, UNAUTHENTICATED);
            expectExactProblem(mvc.perform(registerListing(c[0]).cookie(person.cookie())).andReturn(), 403, NO_HOUSEHOLD);
        }
        assertThat(listingRows()).isEqualTo(List.of(0L, 0L, 0L));

        households.createHousehold(person);
        for (String[] c : invalid) {
            MvcResult result = mvc.perform(registerListing(c[0]).cookie(person.cookie())).andReturn();
            expectValidationPointer(result.getResponse().getStatus(), result.getResponse().getContentType(),
                    result.getResponse().getContentAsString(StandardCharsets.UTF_8), c[1]);
        }
        assertThat(listingRows()).isEqualTo(List.of(0L, 0L, 0L));

        // 짝: 올바른 본문은 201이다(위 400이 경로 전체를 막은 것이 아니다)
        assertThat(mvc.perform(registerListing(listingBody(complex, "\"검증동\"", "92000")).cookie(person.cookie())).andReturn()
                .getResponse().getStatus()).isEqualTo(201);
        assertThat(listingRows()).isEqualTo(List.of(1L, 1L, 1L));
    }

    @Test
    @DisplayName("T039 B3 FR-023 실서버: 틀린 본문의 매물 등록은 로그인 없으면 401, 가구가 없으면 403 NO_HOUSEHOLD로 계약 예시, MockMvc 본문과 같고, 가구를 만든 뒤에야 400이며 MockMvc 본문과 같고 올바른 본문은 201")
    void listingRegisterOrderOnRealServer() throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        String session = server.login();
        String cookie = LoginClient.SESSION_COOKIE + "=" + session;
        Cookie mockCookie = new Cookie(LoginClient.SESSION_COOKIE, session);
        List<String[]> invalid = invalidListingBodies(complex);

        for (String[] c : invalid) {
            JsonNode real = expectExactProblem(server.send(realRegisterListing(c[0])), 401, UNAUTHENTICATED);
            MvcResult mock = mvc.perform(registerListing(c[0])).andReturn();
            assertThat(mock.getResponse().getStatus()).isEqualTo(401);
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("MockMvc 본문과 같다").isEqualTo(real);

            real = expectExactProblem(server.send(realRegisterListing(c[0]).header("Cookie", cookie)), 403, NO_HOUSEHOLD);
            mock = mvc.perform(registerListing(c[0]).cookie(mockCookie)).andReturn();
            assertThat(mock.getResponse().getStatus()).isEqualTo(403);
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("MockMvc 본문과 같다").isEqualTo(real);
        }
        assertThat(listingRows()).isEqualTo(List.of(0L, 0L, 0L));

        assertThat(create(session).statusCode()).isEqualTo(201);
        for (String[] c : invalid) {
            HttpResponse<String> real = server.send(realRegisterListing(c[0]).header("Cookie", cookie));
            expectValidationPointer(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body(), c[1]);
            MvcResult mock = mvc.perform(registerListing(c[0]).cookie(mockCookie)).andReturn();
            assertThat(mock.getResponse().getStatus()).isEqualTo(400);
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as("MockMvc 본문과 같다")
                    .isEqualTo(JSON.readTree(real.body()));
        }
        assertThat(listingRows()).isEqualTo(List.of(0L, 0L, 0L));

        assertThat(server.send(realRegisterListing(listingBody(complex, "\"검증동\"", "92000")).header("Cookie", cookie)).statusCode())
                .isEqualTo(201);
        assertThat(listingRows()).isEqualTo(List.of(1L, 1L, 1L));
    }

    // contracts/openapi.yaml components.responses의 ListingConflict listingModified 예시
    static final String LISTING_MODIFIED = """
            {"type": "https://example.com/problems/listing-modified", "title": "다른 구성원이 먼저 수정했습니다", "status": 409,
             "detail": "매물을 다시 불러온 뒤 수정해 주세요.", "code": "LISTING_MODIFIED"}""";

    /** T050 수정 본문. version이 null이면 넣지 않는다. */
    private static String updateBody(String dong, String version) {
        return """
                {"dong": %s, "exclusiveArea": 84.97, "address": "예시동 123-4"%s}""".formatted(dong,
                version == null ? "" : ", \"version\": " + version);
    }

    /** T050 자기 매물이면 400이 되는 본문과 그 pointer. 수정 본문의 version은 낡은 값 7이라 400이 아니면 409가 된다. */
    private static List<String[]> invalidWriteBodies(ListingWrite op) {
        if (op == ListingWrite.UPDATE) {
            String stale = updateBody("\"순서동\"", "7");
            return List.of(
                    new String[] {updateBody("\"" + "가".repeat(21) + "\"", "7"), "#/dong"},
                    new String[] {updateBody("\"순서동\"", "\"0\""), "#/version"},
                    new String[] {updateBody("\"순서동\"", null), "#/version"},
                    new String[] {stale.substring(0, stale.length() - 1) + ", \"memo\": 1}", "#"},
                    new String[] {stale.substring(0, stale.length() - 1), "#"},
                    new String[] {"", "#"});
        }
        if (op == ListingWrite.ADD_PRICE) {
            String valid = op.validBody(0);
            String open = valid.substring(0, valid.length() - 1);
            return List.of(
                    new String[] {valid.replace("95000", "0"), "#/askingPrice"},
                    new String[] {"{}", "#/askingPrice"},
                    new String[] {open + ", \"memo\": 1}", "#"},
                    new String[] {open, "#"},
                    new String[] {"", "#"});
        }
        return List.of(
                new String[] {"{\"status\": \"완료\"}", "#/status"},
                new String[] {"{}", "#/status"},
                new String[] {"{\"status\": \"보류\", \"memo\": 1}", "#"},
                new String[] {"{\"status\": ", "#"},
                new String[] {"", "#"});
    }

    /** T050 매물 등록(201). 응답의 listingId를 준다. */
    private String registerOwn(Cookie cookie, long complex) throws Exception {
        MvcResult result = mvc.perform(registerListing(listingBody(complex, "\"순서동\"", "92000")).cookie(cookie)).andReturn();
        assertThat(result.getResponse().getStatus()).as("매물 등록").isEqualTo(201);
        return String.valueOf(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("listingId").longValue());
    }

    private int status(MockHttpServletRequestBuilder request) throws Exception {
        return mvc.perform(request).andReturn().getResponse().getStatus();
    }

    @Test
    @DisplayName("T050 B3 004/FR-023 R3 R5 006/FR-015 006/US1-11: 매물 수정, 상태 변경, 호가 추가는 틀린 본문이어도 로그인 없으면 401, 가구가 없으면 403 NO_HOUSEHOLD, 다른 가구 매물이면 404이고, 자기 매물은 뺀 단지에 낡은 version이어도 400이 먼저이며, 올바른 본문이면 COMPLEX_NOT_INTEREST가 version 비교보다 먼저인 409, 다시 추가하면 낡은 version은 409 LISTING_MODIFIED, 맞는 version은 204, 호가 추가는 201(MockMvc)")
    void listingWriteOrderOnMockMvc() throws Exception {
        World w = households.world();
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        String id = registerOwn(w.ownerA().cookie(), complex);
        // 400이 두 409보다 먼저인지 보려고 뺀 단지와 낡은 version을 함께 만든다
        assertThat(status(https(delete("/api/v1/household/interest-complexes/" + complex)).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(w.ownerA().cookie()))).isEqualTo(204);
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("매물 행과 호가 행").hasSize(2);

        for (ListingWrite op : List.of(ListingWrite.UPDATE, ListingWrite.STATUS, ListingWrite.ADD_PRICE)) {
            for (String[] c : invalidWriteBodies(op)) {
                expectExactProblem(mvc.perform(op.mock(id, c[0])).andReturn(), 401, UNAUTHENTICATED);
                expectExactProblem(mvc.perform(op.mock(id, c[0]).cookie(w.loner().cookie())).andReturn(), 403, NO_HOUSEHOLD);
                expectExactProblem(mvc.perform(op.mock(id, c[0]).cookie(w.ownerB().cookie())).andReturn(), 404, NOT_FOUND);
                MvcResult own = mvc.perform(op.mock(id, c[0]).cookie(w.ownerA().cookie())).andReturn();
                expectValidationPointer(own.getResponse().getStatus(), own.getResponse().getContentType(),
                        own.getResponse().getContentAsString(StandardCharsets.UTF_8), c[1]);
            }
        }
        assertThat(ListingWrite.rows(jdbc)).as("거절된 요청 뒤 매물과 호가가 그대로").isEqualTo(rows);

        // 올바른 본문: 뺀 단지면 version이 맞든 낡았든 COMPLEX_NOT_INTEREST
        for (int version : new int[] {0, 7}) {
            expectExactProblem(mvc.perform(ListingWrite.UPDATE.mock(id, ListingWrite.UPDATE.validBody(version)).cookie(w.ownerA().cookie()))
                    .andReturn(), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        }
        for (ListingWrite op : List.of(ListingWrite.STATUS, ListingWrite.ADD_PRICE)) {
            expectExactProblem(mvc.perform(op.mock(id, op.validBody(0)).cookie(w.ownerA().cookie())).andReturn(), 409,
                    RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        }
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);

        assertThat(status(https(put("/api/v1/household/interest-complexes/" + complex)).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(w.ownerA().cookie()))).isEqualTo(204);
        expectExactProblem(mvc.perform(ListingWrite.UPDATE.mock(id, ListingWrite.UPDATE.validBody(7)).cookie(w.ownerA().cookie()))
                .andReturn(), 409, LISTING_MODIFIED);
        assertThat(ListingWrite.rows(jdbc)).as("LISTING_MODIFIED 뒤 매물과 호가가 그대로").isEqualTo(rows);

        // 짝: 맞는 version의 수정과 상태 변경은 204다
        assertThat(status(ListingWrite.UPDATE.mock(id, ListingWrite.UPDATE.validBody(0)).cookie(w.ownerA().cookie()))).isEqualTo(204);
        assertThat(status(ListingWrite.STATUS.mock(id, ListingWrite.STATUS.validBody(0)).cookie(w.ownerA().cookie()))).isEqualTo(204);
        assertThat(ListingWrite.rows(jdbc)).as("호가 추가 전 매물 행과 호가 행").hasSize(2);
        assertThat(status(ListingWrite.ADD_PRICE.mock(id, ListingWrite.ADD_PRICE.validBody(0)).cookie(w.ownerA().cookie()))).isEqualTo(201);
        assertThat(ListingWrite.rows(jdbc)).as("호가 행이 하나 늘어난다").hasSize(3);
    }

    @Test
    @DisplayName("006/FR-015 006/US1-11: 다른 Origin을 붙인 틀린 본문의 호가 추가는 로그인 없으면 401, 가구 없는 사람과 자기 가구 사람은 403 ORIGIN_REJECTED이고 매물과 호가가 그대로다(MockMvc)")
    void addPriceFromOtherOriginIsRejected() throws Exception {
        World w = households.world();
        String id = registerOwn(w.ownerA().cookie(), new Complexes(jdbc).complex("예시마을 1단지"));
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("매물 행과 호가 행").hasSize(2);

        // 짝: 맞는 Origin이면 같은 틀린 본문이 403 NO_HOUSEHOLD와 400인 것은 listingWriteOrderOnMockMvc가 본다
        expectExactProblem(mvc.perform(addPriceFromOtherOrigin(id)).andReturn(), 401, UNAUTHENTICATED);
        for (Person person : List.of(w.loner(), w.ownerA())) {
            expectExactProblem(mvc.perform(addPriceFromOtherOrigin(id).cookie(person.cookie())).andReturn(), 403,
                    ListingLocationSecurityTest.ORIGIN_REJECTED);
        }
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);
    }

    private static MockHttpServletRequestBuilder addPriceFromOtherOrigin(String id) {
        return https(post(ListingWrite.ADD_PRICE.path(id))).header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .contentType(MediaType.APPLICATION_JSON).content("{}");
    }

    @Test
    @DisplayName("T050 B3 004/FR-023 004/FR-019 실서버: 깨진 JSON의 매물 수정은 다른 가구 매물이면 계약 예시와 같은 404, 자기 매물이면 400이고, 낡은 version은 계약 예시와 같은 409 LISTING_MODIFIED이며 셋 다 MockMvc 본문과 같고, 맞는 version은 204")
    void listingUpdateOrderOnRealServer() throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        String sessionA = server.login();
        assertThat(create(sessionA).statusCode()).isEqualTo(201);
        String sessionB = server.login();
        assertThat(create(sessionB).statusCode()).isEqualTo(201);
        Cookie mockA = new Cookie(LoginClient.SESSION_COOKIE, sessionA);
        String id = registerOwn(mockA, complex);
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).hasSize(2);
        ListingWrite op = ListingWrite.UPDATE;

        String[][] cases = {{sessionB, op.brokenBody()}, {sessionA, op.brokenBody()}, {sessionA, op.validBody(7)}};
        for (String[] c : cases) {
            HttpResponse<String> real = server.send(op.real(server, id, c[1]).header("Cookie", LoginClient.SESSION_COOKIE + "=" + c[0]));
            String label = (c[0].equals(sessionB) ? "다른 가구 " : "자기 매물 ") + c[1];
            if (c[0].equals(sessionB)) {
                expectExactProblem(real, 404, NOT_FOUND);
            } else if (c[1].equals(op.brokenBody())) {
                expectValidationPointer(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body(), "#");
            } else {
                expectExactProblem(real, 409, LISTING_MODIFIED);
            }
            MvcResult mock = mvc.perform(op.mock(id, c[1]).cookie(new Cookie(LoginClient.SESSION_COOKIE, c[0]))).andReturn();
            assertThat(mock.getResponse().getStatus()).as(label).isEqualTo(real.statusCode());
            assertThat(JSON.readTree(mock.getResponse().getContentAsString(StandardCharsets.UTF_8))).as(label + " MockMvc 본문과 같다")
                    .isEqualTo(JSON.readTree(real.body()));
        }
        assertThat(ListingWrite.rows(jdbc)).as("거절된 요청 뒤 매물과 호가가 그대로").isEqualTo(rows);

        assertThat(server.send(op.real(server, id, op.validBody(0)).header("Cookie", LoginClient.SESSION_COOKIE + "=" + sessionA))
                .statusCode()).isEqualTo(204);
    }

    /** 400 problem+json, code VALIDATION_FAILED, 오류 하나와 그 pointer. 문구는 T035가 본다. */
    private static void expectValidationPointer(int status, String contentType, String body, String pointer) {
        assertThat(status).as(pointer).isEqualTo(400);
        assertThat(contentType).isNotNull();
        assertThat(MediaType.parseMediaType(contentType).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).isTrue();
        JsonNode problem = JSON.readTree(body);
        assertThat(problem.path("code").asString()).isEqualTo("VALIDATION_FAILED");
        assertThat(problem.path("errors")).hasSize(1);
        assertThat(problem.path("errors").get(0).path("pointer").asString()).isEqualTo(pointer);
    }

    private List<Long> listingRows() {
        return List.of("listing", "asking_price", "interest_complex").stream()
                .map(table -> jdbc.sql("select count(*) from " + table).query(Long.class).single()).toList();
    }

    private long interestRows(long householdId) {
        return jdbc.sql("select count(*) from interest_complex where household_id = :h").param("h", householdId)
                .query(Long.class).single();
    }

    private HttpResponse<String> realGet(String session, String path) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url(path)).GET().header("Cookie", LoginClient.SESSION_COOKIE + "=" + session));
    }

    private HttpResponse<String> create(String session) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url("/api/v1/household")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Cookie", LoginClient.SESSION_COOKIE + "=" + session));
    }

    private static void expectOk(MvcResult result, String path) throws Exception {
        assertThat(result.getResponse().getStatus()).as(path).isEqualTo(200);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_JSON)).isTrue();
    }
}
