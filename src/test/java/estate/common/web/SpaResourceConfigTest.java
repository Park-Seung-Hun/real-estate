package estate.common.web;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import estate.support.GoogleAccount;
import estate.support.Https;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * T017: 화면 경로를 index.html 로 돌리는 해석기(research R2). 화면 경로와 정적 파일은 로그인 없이 요청한다.
 * index.html 과 정적 파일은 클래스패스 static/(Gradle이 web/dist에서 복사)에 있어야 한다.
 * 011 B7: /assets/ 의 파일만 보관하고 그 응답은 로그인과 관계없이 같으며 쿠키가 없다. 화면 문서와 개인 자료와 없는 파일은 보관하지 않는다(011 research R4).
 * 쿠키와 주소의 해석은 실행 환경과 같게 실제 서버로 본다.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
class SpaResourceConfigTest {

    private static final String KEPT_FOR_A_YEAR = "max-age=31536000, public, immutable";
    private static final String NOT_KEPT = "no-cache, no-store, max-age=0, must-revalidate";

    @LocalServerPort
    int port;
    @Autowired
    MockMvc mvc;
    @Autowired
    SessionRows sessions;
    LoginClient login;

    @BeforeEach
    void setUp() {
        login = new LoginClient(mvc);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"/no-household", "/withdraw"})
    @DisplayName("T017 research R2: 화면 경로는 로그인 없이 index.html")
    void screenPathServesIndexHtml(String path) throws Exception {
        MvcResult result = mvc.perform(https(get(path)).accept(MediaType.TEXT_HTML)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(isIndexHtml(result)).as("index.html 이어야 한다").isTrue();
    }

    @Test
    @DisplayName("T017 research R2: 있는 정적 파일은 그 파일 그대로 온다")
    void existingStaticFileIsServedAsIs() throws Exception {
        Resource script = builtScript();

        MvcResult result = mvc.perform(https(get("/assets/" + script.getFilename()))).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(result.getResponse().getContentAsByteArray()).isEqualTo(script.getContentAsByteArray());
        assertThat(isIndexHtml(result)).isFalse();
    }

    @Test
    @DisplayName("T017 research R2: 로그인한 상태의 /api/v1/없는경로 는 index.html 이 아니라 404 Problem Details")
    void unknownApiPathIs404Problem() throws Exception {
        String id = UUID.randomUUID().toString();
        Cookie cookie = login.login(GoogleAccount.of("spa-" + id, "spa-" + id + "@example.com")).sessionCookie();
        assertThat(cookie).as("로그인 콜백이 세션 쿠키를 발급해야 한다").isNotNull();

        MvcResult result = mvc.perform(https(get("/api/v1/no-such-path")).accept(MediaType.TEXT_HTML, MediaType.ALL).cookie(cookie))
                .andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        assertThat(result.getResponse().getContentType()).isNotNull();
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .as("content type은 application/problem+json").isTrue();
        assertThat(isIndexHtml(result)).isFalse();
    }

    @Test
    @DisplayName("T017 FR-020 API 공통 규칙: 로그인한 상태의 404 본문에 요청 경로가 없다(instance 포함)")
    void unknownApiPathBodyDoesNotEchoPath() throws Exception {
        Cookie cookie = loggedIn();
        String segment = "no-such-path-" + UUID.randomUUID();
        String path = "/api/v1/" + segment;

        MvcResult result = mvc.perform(https(get(path)).cookie(cookie)).andReturn();

        assertThat(result.getResponse().getStatus()).isEqualTo(404);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(body).as("404 본문이 있어야 비반사 검사가 의미 있다").isNotBlank();
        assertThat(body).doesNotContain(segment).doesNotContain(path);
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"/api", "/oauth2"})
    @DisplayName("T017 research R2: 로그인한 상태에서 슬래시 없는 /api, /oauth2 도 index.html 이 아니다")
    void barePrefixesDoNotFallBackToIndex(String path) throws Exception {
        Cookie cookie = loggedIn();

        MvcResult result = mvc.perform(https(get(path)).accept(MediaType.TEXT_HTML).cookie(cookie)).andReturn();

        assertThat(isIndexHtml(result)).as(path + " 응답이 index.html 이면 안 된다").isFalse();
    }

    private Cookie loggedIn() throws Exception {
        String id = UUID.randomUUID().toString();
        Cookie cookie = login.login(GoogleAccount.of("spa-" + id, "spa-" + id + "@example.com")).sessionCookie();
        assertThat(cookie).as("로그인 콜백이 세션 쿠키를 발급해야 한다").isNotNull();
        return cookie;
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {"/oauth2/no-such-path", "/login/oauth2/no-such-path"})
    @DisplayName("T017 research R2: /oauth2/ 와 /login/oauth2/ 로 시작하는 경로는 index.html 로 가지 않는다")
    void oauthPathsDoNotFallBackToIndex(String path) throws Exception {
        MvcResult result = mvc.perform(https(get(path)).accept(MediaType.TEXT_HTML)).andReturn();

        assertThat(isIndexHtml(result)).as(path + " 응답이 index.html 이면 안 된다").isFalse();
    }

    @Test
    @DisplayName("011/US4-2 011/US4-4 011/FR-019 011/FR-021 실서버: 있는 화면 파일은 로그인 없음, 로그인, 모르는 세션 쿠키, 30일이 지난 세션 쿠키에서 내용이 같고 1년 보관이며 Set-Cookie가 없다")
    void assetIsKeptAndSameForEveryLoginState() throws Exception {
        Resource script = builtScript();
        String expired = expiredSession();
        Map<String, String> sessionByState = new LinkedHashMap<>();
        sessionByState.put("로그인 없음", null);
        sessionByState.put("로그인", loggedIn().getValue());
        sessionByState.put("모르는 세션 쿠키", "unknown-" + UUID.randomUUID());
        sessionByState.put("30일이 지난 세션 쿠키", expired);

        for (Map.Entry<String, String> state : sessionByState.entrySet()) {
            expectKeptAsset(state.getKey(), request("/assets/" + script.getFilename(), state.getValue()), script);
        }

        assertThat(sessions.exists(SessionRows.idOfCookie(expired))).as("화면 파일의 요청은 세션을 정리하지 않는다").isTrue();
    }

    @Test
    @DisplayName("011/US4-4 011/FR-021 실서버: 30일이 지난 세션으로 인코딩한 주소(/%61ssets/)의 화면 파일을 요청해도 200, 1년 보관이고 Set-Cookie가 없다")
    void encodedAssetPathIsKeptWithoutCookie() throws Exception {
        Resource script = builtScript();
        String expired = expiredSession();

        expectKeptAsset("인코딩한 주소", request("/%61ssets/" + script.getFilename(), expired), script);

        assertThat(sessions.exists(SessionRows.idOfCookie(expired))).as("화면 파일의 요청은 세션을 정리하지 않는다").isTrue();
    }

    @Test
    @DisplayName("011/US4-4 011/FR-021 실서버: 30일이 지난 세션으로 /assets/../api/v1/me 를 요청하면 200이 아니고 이메일과 표시 이름이 없으며 세션이 정리된다")
    void assetPrefixDoesNotBypassExpiry() throws Exception {
        String id = UUID.randomUUID().toString();
        GoogleAccount account = GoogleAccount.of("spa-" + id, "spa-" + id + "@example.com");
        String session = login.login(account).requireSessionCookie().getValue();
        HttpResponse<String> before = request("/api/v1/me", session);
        assertThat(before.statusCode()).as("전제: 만료 전에는 내 정보가 온다").isEqualTo(200);
        assertThat(before.body()).contains(account.email(), account.name());

        expire(session);
        HttpResponse<String> response = request("/assets/../api/v1/me", session);

        assertThat(response.statusCode()).isNotEqualTo(200);
        assertThat(response.body()).doesNotContain(account.email(), account.name());
        // 방화벽이 이 주소를 거절하므로 위의 단언은 필터가 건너뛰어도 참이다. 필터가 본 것은 세션의 삭제로만 드러난다
        assertThat(sessions.exists(SessionRows.idOfCookie(session))).as("화면 파일이 아닌 요청은 만료된 세션을 정리한다").isFalse();
    }

    @Test
    @DisplayName("011/US4-4 011/FR-021 실서버: 30일이 지난 세션으로 화면 문서(/withdraw)를 열면 200의 index.html 이 오고 세션이 정리된다")
    void screenDocumentCleansUpExpiredSession() throws Exception {
        String index = new ClassPathResource("static/index.html").getContentAsString(StandardCharsets.UTF_8);
        String expired = expiredSession();

        HttpResponse<String> response = request("/withdraw", expired);

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo(index);
        assertThat(sessions.exists(SessionRows.idOfCookie(expired))).as("화면 문서의 요청은 만료된 세션을 정리한다").isFalse();
    }

    @Test
    @DisplayName("011/US4-5 011/FR-022: 없는 화면 파일은 로그인과 관계없이 index.html 이 아니라 404 Problem이고 보관하지 않는다")
    void missingAssetIs404AndNotKept() throws Exception {
        for (MockHttpServletRequestBuilder request : List.of(get("/assets/none.js"), get("/assets/none.js").cookie(loggedIn()))) {
            MvcResult result = mvc.perform(Https.https(request)).andReturn();

            assertThat(isIndexHtml(result)).isFalse();
            assertThat(result.getResponse().getStatus()).isEqualTo(404);
            assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                    .as("content type은 application/problem+json").isTrue();
            assertThat(result.getResponse().getHeaders(HttpHeaders.CACHE_CONTROL)).containsExactly(NOT_KEPT);
        }
    }

    @Test
    @DisplayName("011/US4-3 011/US4-5 011/FR-020 011/FR-021 실서버: 화면 문서(/, /withdraw)와 로그인한 내 정보는 200이고 보관하지 않는다")
    void screenDocumentAndPersonalDataAreNotKept() throws Exception {
        String index = new ClassPathResource("static/index.html").getContentAsString(StandardCharsets.UTF_8);
        for (String path : List.of("/", "/withdraw")) {
            HttpResponse<String> document = request(path, null);
            assertThat(document.statusCode()).as(path).isEqualTo(200);
            assertThat(document.body()).as(path).isEqualTo(index);
            assertThat(document.headers().allValues(HttpHeaders.CACHE_CONTROL)).as(path).containsExactly(NOT_KEPT);
        }

        HttpResponse<String> me = request("/api/v1/me", loggedIn().getValue());
        assertThat(me.statusCode()).isEqualTo(200);
        assertThat(me.headers().allValues(HttpHeaders.CACHE_CONTROL)).containsExactly(NOT_KEPT);
    }

    @Test
    @DisplayName("011/US4-2 011/FR-019 011/FR-020: index.html 이 가리키는 /assets/ 파일이 모두 있고 이름에 해시가 있다")
    void indexPointsToExistingHashedAssets() throws Exception {
        String index = new ClassPathResource("static/index.html").getContentAsString(StandardCharsets.UTF_8);
        List<String> names = Pattern.compile("\"/assets/([^\"]+)\"").matcher(index).results().map(match -> match.group(1)).toList();

        assertThat(names).isNotEmpty().allSatisfy(name -> {
            assertThat(new ClassPathResource("static/assets/" + name).exists()).as(name).isTrue();
            // Vite의 해시는 base64url 8자라 - 와 _ 도 들어간다
            assertThat(name).matches(".+-[A-Za-z0-9_-]{8}\\.[a-z0-9]+");
        });
    }

    private static void expectKeptAsset(String state, HttpResponse<String> response, Resource file) throws Exception {
        assertThat(response.statusCode()).as(state).isEqualTo(200);
        assertThat(response.body()).as(state).isEqualTo(file.getContentAsString(StandardCharsets.UTF_8));
        assertThat(response.headers().allValues(HttpHeaders.CACHE_CONTROL)).as(state).containsExactly(KEPT_FOR_A_YEAR);
        assertThat(response.headers().allValues(HttpHeaders.SET_COOKIE)).as(state).isEmpty();
    }

    private static Resource builtScript() throws Exception {
        Resource[] scripts = new PathMatchingResourcePatternResolver().getResources("classpath:static/assets/*.js");
        assertThat(scripts).as("static/assets 아래 빌드한 스크립트가 있어야 한다(web/dist 빌드 필요)").isNotEmpty();
        return scripts[0];
    }

    /** 실제 서버로 경로를 정규화하거나 디코딩하지 않고 보낸다. session이 null이면 쿠키 없이 보낸다. */
    private HttpResponse<String> request(String path, String session) throws Exception {
        RealServerClient server = new RealServerClient(port);
        HttpRequest.Builder request = HttpRequest.newBuilder(server.url(path)).GET();
        if (session != null) {
            request.header("Cookie", LoginClient.SESSION_COOKIE + "=" + session);
        }
        return server.send(request);
    }

    private String expiredSession() throws Exception {
        String session = loggedIn().getValue();
        expire(session);
        return session;
    }

    /** 로그인한 지 31일로 옮긴다. 마지막 사용은 하루만 옮겨 유휴 만료가 아니라 절대 만료에 걸리게 한다. */
    private void expire(String session) {
        String id = SessionRows.idOfCookie(session);
        sessions.shiftBackBySessionId(id, Duration.ofDays(31), Duration.ofDays(1), Duration.ofDays(1));
        assertThat(sessions.exists(id)).isTrue();
    }

    /** 본문이 index.html 파일과 같거나 forward 대상이 index.html 이면 참. */
    private static boolean isIndexHtml(MvcResult result) throws Exception {
        ClassPathResource index = new ClassPathResource("static/index.html");
        assertThat(index.exists()).as("static/index.html 이 클래스패스에 있어야 한다(web/dist 빌드 필요)").isTrue();
        String forwarded = result.getResponse().getForwardedUrl();
        if (forwarded != null && forwarded.endsWith("index.html")) {
            return true;
        }
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8).equals(index.getContentAsString(StandardCharsets.UTF_8));
    }

    private static MockHttpServletRequestBuilder https(MockHttpServletRequestBuilder builder) {
        return builder.secure(true).with(request -> {
            request.setScheme("https");
            request.setServerPort(443);
            return request;
        });
    }
}
