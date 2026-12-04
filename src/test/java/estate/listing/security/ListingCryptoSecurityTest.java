package estate.listing.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowable;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import estate.support.Households.Person;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * T036 B7: 매물의 동, 호, 주소 암호화와 로그(research R9, 결정 기록 0012, FR-026, SC-008, US3-7).
 * 가짜 평문은 다른 값과 겹치지 않는 눈에 띄는 문자열이다. 매물 둘(A, B)의 값을 서로 다르게 두어 어느 쪽 평문이 새는지도 가린다.
 * T048 B7(수정 몫): 수정 뒤 열 바이트와 수정, 검증 실패, 버전 충돌 요청의 로그.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ListingCryptoSecurityTest {

    static final String PATH = "/api/v1/household/listings";
    static final String ORIGIN = RealServerClient.ORIGIN;
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 매물 A와 B의 가짜 동, 호, 주소. */
    record Plain(String dong, String ho, String address) {
        List<String> all() {
            return List.of(dong, ho, address);
        }
    }

    static final Plain A = new Plain("크립토동QZ71", "크립토호QZ52", "예시동 크립토QZ 9-41");
    static final Plain B = new Plain("비밀동WX38", "비밀호WX64", "예시동 비밀WX 7-23");
    static final List<String> ALL_PLAIN = List.of(A.dong(), A.ho(), A.address(), B.dong(), B.ho(), B.address());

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

    private Person person;
    private long complex;

    @BeforeEach
    void setUp() throws Exception {
        Households households = new Households(mvc, jdbc, sessions);
        person = households.newPerson();
        households.createHousehold(person);
        complex = new Complexes(jdbc).complex("예시마을 1단지");
    }

    @Test
    @DisplayName("T036 B7 FR-026 US3-7 research R9: 등록 뒤 listing의 dong, ho, address 바이트에 가짜 동, 호, 주소의 UTF-8 바이트가 없고, 조회 API는 원문을 돌려준다")
    void storedColumnsHaveNoPlaintext() throws Exception {
        long id = registered(A);

        record Cipher(byte[] dong, byte[] ho, byte[] address) {
        }
        Cipher cipher = jdbc.sql("select dong, ho, address from listing where id = :id").param("id", id)
                .query((rs, n) -> new Cipher(rs.getBytes(1), rs.getBytes(2), rs.getBytes(3))).single();
        for (byte[] column : List.of(cipher.dong(), cipher.ho(), cipher.address())) {
            assertThat(column).as("암호문 열").isNotNull();
            for (String plain : A.all()) {
                assertThat(containsBytes(column, plain.getBytes(StandardCharsets.UTF_8))).as("열 바이트에 %s의 UTF-8 바이트", plain).isFalse();
            }
        }

        // 짝: 저장한 값은 지워진 것이 아니라 복호화해 읽을 수 있다
        JsonNode read = readOk(id);
        assertThat(read.path("dong").asString()).isEqualTo(A.dong());
        assertThat(read.path("ho").asString()).isEqualTo(A.ho());
        assertThat(read.path("address").asString()).isEqualTo(A.address());
    }

    @Test
    @DisplayName("T036 B7 research R9: 매물 A의 dong 암호문을 SQL로 매물 B 행에 복사하면 B 조회가 실패하고(MockMvc는 예외) 예외의 메시지와 원인 사슬에 평문이 없으며, A 조회는 그대로 200이다(AAD에 행 번호)")
    void copiedCiphertextFailsOnMockMvc() throws Exception {
        long a = registered(A);
        long b = registered(B);
        assertThat(readOk(b).path("dong").asString()).as("복사 전 B 조회").isEqualTo(B.dong());

        copyDong(a, b);

        expectThrownWithoutPlaintext(catchThrowable(() -> mvc.perform(https(get(PATH + "/" + b)).cookie(person.cookie()))));
        assertThat(readOk(a).path("dong").asString()).as("원래 행의 암호문은 그대로 복호화된다").isEqualTo(A.dong());
    }

    @ParameterizedTest(name = "{0}:{1} -> {2}:{3}")
    @CsvSource({"a, ho, b, ho", "a, address, b, address", "b, address, b, ho", "b, ho, b, address"})
    @DisplayName("004/FR-026 research R9: ho, address 암호문을 다른 행의 같은 열이나 같은 행의 다른 열에 복사하면 조회가 실패하고(MockMvc는 예외) 평문이 없다(AAD에 열 이름과 행 번호)")
    void copiedHoAndAddressFail(String fromRow, String fromColumn, String toRow, String toColumn) throws Exception {
        long a = registered(A);
        long b = registered(B);
        assertThat(readOk(b).path(toColumn).asString()).as("복사 전 B 조회").isEqualTo(toColumn.equals("ho") ? B.ho() : B.address());

        copy(fromColumn, fromRow.equals("a") ? a : b, toColumn, b);

        expectThrownWithoutPlaintext(catchThrowable(() -> mvc.perform(https(get(PATH + "/" + b)).cookie(person.cookie()))));
        if (fromRow.equals("a")) {
            assertThat(readOk(a).path(fromColumn).asString()).as("원래 행의 암호문은 그대로 복호화된다")
                    .isEqualTo(fromColumn.equals("ho") ? A.ho() : A.address());
        }
    }

    @Test
    @DisplayName("T036 B7 research R9 실서버: 다른 행에서 복사한 dong 암호문의 매물 조회는 500 problem+json이고 응답에 평문이 없다")
    void copiedCiphertextFailsOnRealServer() throws Exception {
        RealServerClient server = new RealServerClient(port);
        String session = server.login();
        String cookie = LoginClient.SESSION_COOKIE + "=" + session;
        assertThat(server.send(HttpRequest.newBuilder(server.url("/api/v1/household")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Cookie", cookie)).statusCode()).isEqualTo(201);
        long a = realRegistered(server, cookie, A);
        long b = realRegistered(server, cookie, B);

        copyDong(a, b);

        HttpResponse<String> real = server.send(HttpRequest.newBuilder(server.url(PATH + "/" + b)).GET().header("Cookie", cookie));
        expectServerError(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body());
        assertThat(server.send(HttpRequest.newBuilder(server.url(PATH + "/" + a)).GET().header("Cookie", cookie)).statusCode())
                .as("A 조회는 그대로 200").isEqualTo(200);
    }

    @Test
    @DisplayName("T036 B7 FR-026 SC-008 US3-7: 등록, 검증 실패(동, 호, 주소가 든 본문), 복호화 실패 요청의 로그에 가짜 동, 호, 주소가 없고 오류 응답에도 없다")
    void noPlaintextInLogsOrErrors(CapturedOutput output) throws Exception {
        long a = registered(A);
        List<MvcResult> errors = new ArrayList<>();

        String valid = body(A, "92000");
        String[][] rejected = {
                {body(A, "0"), "#/askingPrice"},
                {body(new Plain(A.dong() + "가".repeat(20), A.ho(), A.address()), "92000"), "#/dong"},
                {body(new Plain(A.dong(), A.ho() + "가".repeat(20), A.address()), "92000"), "#/ho"},
                {body(new Plain(A.dong(), A.ho(), A.address() + "가".repeat(100)), "92000"), "#/address"},
                {valid.replace("\"dong\": " + q(A.dong()), "\"dong\": [" + q(A.dong()) + "]"), "#/dong"},
                {valid.substring(0, valid.length() - 1) + ", \"memo\": " + q(A.address()) + "}", "#"},
                {valid.substring(0, valid.length() - 1), "#"},
        };
        for (String[] c : rejected) {
            MvcResult r = register(c[0]);
            assertThat(r.getResponse().getStatus()).as(c[0]).isEqualTo(400);
            assertThat(JSON.readTree(text(r)).path("errors").path(0).path("pointer").asString()).as(c[0]).isEqualTo(c[1]);
            errors.add(r);
        }

        long b = registered(B);
        copyDong(a, b);
        expectThrownWithoutPlaintext(catchThrowable(() -> mvc.perform(https(get(PATH + "/" + b)).cookie(person.cookie()))));
        // 같은 세션으로 실서버에도 복호화 실패 요청을 보내 그 로그까지 붙잡는다
        RealServerClient server = new RealServerClient(port);
        HttpResponse<String> real = server.send(HttpRequest.newBuilder(server.url(PATH + "/" + b)).GET()
                .header("Cookie", LoginClient.SESSION_COOKIE + "=" + person.cookie().getValue()));
        expectServerError(real.statusCode(), real.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElse(null), real.body());

        String marker = "listing-crypto-marker-" + UUID.randomUUID();
        LoggerFactory.getLogger(ListingCryptoSecurityTest.class).warn(marker);
        String all = output.getAll();
        assertThat(all).as("로그 출력을 붙잡고 있다").contains(marker);
        for (String plain : ALL_PLAIN) {
            assertThat(all).as("로그 출력").doesNotContain(plain);
        }
        for (MvcResult r : errors) {
            for (String plain : ALL_PLAIN) {
                assertThat(text(r)).as("%s %s 응답", r.getRequest().getMethod(), r.getRequest().getRequestURI()).doesNotContain(plain);
            }
        }
    }

    @Test
    @DisplayName("T048 B7 004/FR-026 research R9: 매물 A를 B의 동, 호, 주소로 수정하면 204이고 listing의 dong, ho, address 바이트에 A와 B 평문의 UTF-8 바이트가 없으며 조회는 B의 원문이다")
    void updatedColumnsHaveNoPlaintext() throws Exception {
        long id = registered(A);

        assertThat(update(id, updateBody(B, "0")).getResponse().getStatus()).as("수정").isEqualTo(204);

        record Cipher(byte[] dong, byte[] ho, byte[] address) {
        }
        Cipher cipher = jdbc.sql("select dong, ho, address from listing where id = :id").param("id", id)
                .query((rs, n) -> new Cipher(rs.getBytes(1), rs.getBytes(2), rs.getBytes(3))).single();
        for (byte[] column : List.of(cipher.dong(), cipher.ho(), cipher.address())) {
            assertThat(column).as("암호문 열").isNotNull();
            for (String plain : ALL_PLAIN) {
                assertThat(containsBytes(column, plain.getBytes(StandardCharsets.UTF_8))).as("열 바이트에 %s의 UTF-8 바이트", plain).isFalse();
            }
        }

        // 짝: 새 값으로 다시 암호화되어 같은 행 번호로 복호화된다
        JsonNode read = readOk(id);
        assertThat(read.path("dong").asString()).isEqualTo(B.dong());
        assertThat(read.path("ho").asString()).isEqualTo(B.ho());
        assertThat(read.path("address").asString()).isEqualTo(B.address());
    }

    @Test
    @DisplayName("T048 B7 004/FR-026 SC-008 research R9: 수정(204), 검증 실패(400), 버전 충돌(409) 요청(MockMvc, 실제 서버)의 로그와 오류 응답에 가짜 동, 호, 주소가 없다")
    void noPlaintextInUpdateLogsOrErrors(CapturedOutput output) throws Exception {
        long id = registered(A);
        assertThat(update(id, updateBody(B, "0")).getResponse().getStatus()).as("수정").isEqualTo(204);
        List<String> errorBodies = new ArrayList<>();

        String valid = updateBody(B, "1");
        String[][] rejected = {
                {updateBody(new Plain(B.dong() + "가".repeat(20), B.ho(), B.address()), "1"), "#/dong"},
                {updateBody(new Plain(B.dong(), B.ho() + "가".repeat(20), B.address()), "1"), "#/ho"},
                {updateBody(new Plain(B.dong(), B.ho(), B.address() + "가".repeat(100)), "1"), "#/address"},
                {valid.replace("\"dong\": " + q(B.dong()), "\"dong\": [" + q(B.dong()) + "]"), "#/dong"},
                {updateBody(B, "\"1\""), "#/version"},
                {valid.substring(0, valid.length() - 1) + ", \"memo\": " + q(A.address()) + "}", "#"},
                {valid.substring(0, valid.length() - 1), "#"},
        };
        for (String[] c : rejected) {
            MvcResult r = update(id, c[0]);
            assertThat(r.getResponse().getStatus()).as(c[0]).isEqualTo(400);
            assertThat(JSON.readTree(text(r)).path("errors").path(0).path("pointer").asString()).as(c[0]).isEqualTo(c[1]);
            errorBodies.add(text(r));
        }
        MvcResult conflict = update(id, updateBody(A, "0"));
        assertThat(conflict.getResponse().getStatus()).as("지난 버전의 수정").isEqualTo(409);
        errorBodies.add(text(conflict));

        // 같은 세션으로 실서버에도 검증 실패와 충돌 요청을 보내 그 로그까지 붙잡는다
        RealServerClient server = new RealServerClient(port);
        for (String[] c : List.of(new String[] {rejected[0][0], "400"}, new String[] {rejected[6][0], "400"},
                new String[] {updateBody(A, "0"), "409"})) {
            HttpResponse<String> real = server.send(HttpRequest.newBuilder(server.url(PATH + "/" + id))
                    .PUT(HttpRequest.BodyPublishers.ofString(c[0], StandardCharsets.UTF_8))
                    .header("Origin", ORIGIN).header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                    .header("Cookie", LoginClient.SESSION_COOKIE + "=" + person.cookie().getValue()));
            assertThat(real.statusCode()).as("실서버 " + c[0]).isEqualTo(Integer.parseInt(c[1]));
            errorBodies.add(real.body());
        }
        assertThat(readOk(id).path("dong").asString()).as("거절한 요청 뒤 B의 값이 남는다").isEqualTo(B.dong());

        String marker = "listing-crypto-update-marker-" + UUID.randomUUID();
        LoggerFactory.getLogger(ListingCryptoSecurityTest.class).warn(marker);
        String all = output.getAll();
        assertThat(all).as("로그 출력을 붙잡고 있다").contains(marker);
        for (String plain : ALL_PLAIN) {
            assertThat(all).as("로그 출력").doesNotContain(plain);
        }
        for (String body : errorBodies) {
            for (String plain : ALL_PLAIN) {
                assertThat(body).as("오류 응답").doesNotContain(plain);
            }
        }
    }

    private MvcResult update(long id, String body) throws Exception {
        return mvc.perform(https(put(PATH + "/" + id)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    /** 올바른 수정 본문(version은 JSON 원문). */
    private static String updateBody(Plain plain, String version) {
        return """
                {"dong": %s, "ho": %s, "exclusiveArea": 59.98, "address": %s, "visitAt": "2026-12-20T09:15", "version": %s}""".formatted(
                q(plain.dong()), q(plain.ho()), q(plain.address()), version);
    }

    /** MockMvc는 error dispatch를 하지 않아 빠져나간 예외가 그대로 던져진다. 그 메시지와 원인 사슬(스택 추적 전체)에 가짜 평문이 없다. */
    private static void expectThrownWithoutPlaintext(Throwable thrown) {
        assertThat(thrown).as("복호화 실패 요청이 실패한다").isNotNull();
        StringWriter trace = new StringWriter();
        thrown.printStackTrace(new PrintWriter(trace));
        for (String plain : ALL_PLAIN) {
            assertThat(trace.toString()).as("예외 메시지와 원인 사슬").doesNotContain(plain);
        }
    }

    /** 500, application/problem+json, status 500, type과 title이 있고 code가 없으며(contracts 머리말) 가짜 평문이 없다. */
    private static void expectServerError(int status, String contentType, String body) {
        assertThat(status).isEqualTo(500);
        assertThat(contentType).as("Content-Type").isNotNull();
        assertThat(MediaType.parseMediaType(contentType).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as("500도 Problem 형식").isTrue();
        JsonNode problem = JSON.readTree(body);
        assertThat(problem.path("status").isIntegralNumber()).isTrue();
        assertThat(problem.path("status").intValue()).isEqualTo(500);
        assertThat(problem.path("type").isString()).as("type").isTrue();
        assertThat(problem.path("title").isString()).as("title").isTrue();
        assertThat(problem.has("code")).as("경로에 적지 않은 오류는 code가 없다").isFalse();
        for (String plain : ALL_PLAIN) {
            assertThat(body).as("500 응답에 평문").doesNotContain(plain);
        }
    }

    private void copyDong(long from, long to) {
        copy("dong", from, "dong", to);
    }

    /** 열 이름은 테스트가 정한 dong, ho, address 중 하나다. */
    private void copy(String fromColumn, long from, String toColumn, long to) {
        assertThat(jdbc.sql("update listing set %s = (select %s from listing where id = :from) where id = :to".formatted(toColumn, fromColumn))
                .param("from", from).param("to", to).update()).isEqualTo(1);
    }

    private long registered(Plain plain) throws Exception {
        MvcResult r = register(body(plain, "92000"));
        assertThat(r.getResponse().getStatus()).as("등록").isEqualTo(201);
        return JSON.readTree(text(r)).path("listingId").longValue();
    }

    private long realRegistered(RealServerClient server, String cookie, Plain plain) throws Exception {
        HttpResponse<String> r = server.send(HttpRequest.newBuilder(server.url(PATH))
                .POST(HttpRequest.BodyPublishers.ofString(body(plain, "92000"), StandardCharsets.UTF_8))
                .header("Origin", ORIGIN).header("Content-Type", MediaType.APPLICATION_JSON_VALUE).header("Cookie", cookie));
        assertThat(r.statusCode()).as("실서버 등록").isEqualTo(201);
        return JSON.readTree(r.body()).path("listingId").longValue();
    }

    private JsonNode readOk(long id) throws Exception {
        MvcResult r = mvc.perform(https(get(PATH + "/" + id)).cookie(person.cookie())).andReturn();
        assertThat(r.getResponse().getStatus()).as("조회").isEqualTo(200);
        return JSON.readTree(text(r));
    }

    private MvcResult register(String body) throws Exception {
        return mvc.perform(https(post(PATH)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    /** 올바른 등록 본문. 호가 확인 날짜는 한국 시간 어제다. */
    private String body(Plain plain, String askingPrice) {
        LocalDate yesterday = LocalDate.ofInstant(clock.instant(), ZoneId.of("Asia/Seoul")).minusDays(1);
        return """
                {"complexId": %d, "dong": %s, "ho": %s, "exclusiveArea": 84.97, "address": %s, "visitAt": "2026-12-06T14:30",
                 "askingPrice": %s, "priceSource": "직방", "checkedOn": "%s"}""".formatted(
                complex, q(plain.dong()), q(plain.ho()), q(plain.address()), askingPrice, yesterday);
    }

    private static String q(String text) {
        return JSON.writeValueAsString(text);
    }

    /** 바이트를 ISO-8859-1로 한 글자씩 옮기면 바이트 열 포함이 문자열 포함과 같다. */
    private static boolean containsBytes(byte[] haystack, byte[] needle) {
        return new String(haystack, StandardCharsets.ISO_8859_1).contains(new String(needle, StandardCharsets.ISO_8859_1));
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
