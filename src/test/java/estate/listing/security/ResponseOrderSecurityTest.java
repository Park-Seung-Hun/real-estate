package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;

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

import estate.support.Households;
import estate.support.Households.Person;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * B3 응답 순서(FR-023, research R3). 오류 본문은 계약 예시와 키까지 같고, MockMvc와 실제 서버(RANDOM_PORT)가 같은 본문이다.
 * T017(US1 몫): 관심 단지 목록과 단지 추가 시트의 단지 목록. 로그인 없음 401, 가구 없음 403 NO_HOUSEHOLD(US1-12).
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

    /** MockMvc 응답의 상태 코드, application/problem+json, 본문 JSON이 계약 예시와 키까지 같다. */
    private static void expectExactProblem(MvcResult result, int status, String expectedJson) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(status);
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .as("Content-Type이 application/problem+json").isTrue();
        assertThat(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))).isEqualTo(JSON.readTree(expectedJson));
    }

    /** 실제 서버 응답의 상태 코드, application/problem+json, 본문 JSON이 계약 예시와 키까지 같다. 본문 JSON을 준다. */
    private static JsonNode expectExactProblem(HttpResponse<String> response, int status, String expectedJson) {
        assertThat(response.statusCode()).isEqualTo(status);
        assertThat(MediaType.parseMediaType(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as("Content-Type이 application/problem+json").isTrue();
        JsonNode body = JSON.readTree(response.body());
        assertThat(body).isEqualTo(JSON.readTree(expectedJson));
        return body;
    }

    private static MockHttpServletRequestBuilder https(MockHttpServletRequestBuilder builder) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        });
    }
}
