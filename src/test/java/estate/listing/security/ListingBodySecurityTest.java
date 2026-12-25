package estate.listing.security;

import static estate.support.Https.https;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.servlet.http.Cookie;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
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
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import tools.jackson.databind.node.ObjectNode;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.ListingWrite;
import estate.support.LoginClient;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.RealServerClient;
import estate.support.SessionRows;

/**
 * T035 B6(등록 몫): 매물 등록 본문의 타입 제약(research R8 표와 문구, contracts CreateListing, FR-014, US3-3, US3-4).
 * 숫자 표기(92000.0, 84.970000, 1e400)가 직렬화 도구를 거치며 바뀌지 않게 본문은 JSON 문자열을 직접 쓴다.
 * 등록할 단지는 요청 전에 관심 단지가 아니다. 400 뒤 관심 단지 행이 없음이 뜻을 가지게, 같은 단지의 올바른 등록이 관심 단지 행을 만드는 것을 같은 테스트에서 확인한다.
 * 오늘은 주입한 Clock(테스트 시작 시각에 멈춤)을 Asia/Seoul로 바꾼 날짜다(research R10).
 * T048 B6(수정과 상태 변경 몫): contracts UpdateListing, UpdateStatus와 research R8 표. 거절 뒤에는 매물 행의 암호문 바이트까지 그대로인지 본다.
 * 006 B4(호가 추가 몫): 006 contracts AddAskingPrice. 문구는 등록의 첫 호가와 같고, 금액, 출처, 날짜의 다른 경계값은 등록 몫이 본다.
 */
@LoginIntegrationTest
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ListingBodySecurityTest {

    static final String PATH = "/api/v1/household/listings";
    static final String ORIGIN = RealServerClient.ORIGIN;
    static final String COMPLEX_NAME = "예시마을 1단지";
    static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");
    private static final ObjectMapper JSON = new ObjectMapper();

    /** 본문에서 그 필드를 뺀다는 표시. */
    static final String ABSENT = "<absent>";

    /** 결정 기록 0012: 키 버전 1바이트, nonce 12바이트, 암호문(평문과 같은 길이), 인증 태그 16바이트. */
    static final int CIPHER_OVERHEAD = 1 + 12 + 16;

    /** research R8의 입력란 아래 안내 문구와 001, 002의 본문 문구. */
    static final String RETRY = "잠시 후 다시 시도해 주세요.";
    static final String UNKNOWN_FIELD = "알 수 없는 필드가 있습니다.";
    static final String UNREADABLE_BODY = "요청 본문을 읽을 수 없습니다.";
    static final Map<String, String> FIELD_DETAILS = Map.ofEntries(
            Map.entry("#/complexId", RETRY),
            Map.entry("#/dong", "동은 1자 이상 20자 이하로 입력해 주세요."),
            Map.entry("#/ho", "호는 20자 이하로 입력해 주세요."),
            Map.entry("#/exclusiveArea", "전용면적은 1.00부터 999.99까지 입력해 주세요."),
            Map.entry("#/address", "주소는 1자 이상 100자 이하로 입력해 주세요."),
            Map.entry("#/visitAt", "방문 일시를 날짜와 시각으로 입력해 주세요."),
            Map.entry("#/askingPrice", "호가는 1만원부터 9,999,999만원까지 정수로 입력해 주세요."),
            Map.entry("#/priceSource", "호가 출처를 목록에서 골라 주세요."),
            Map.entry("#/checkedOn", "호가 확인 날짜는 오늘이나 그 이전 날짜로 입력해 주세요."),
            Map.entry("#/version", RETRY),
            Map.entry("#/status", RETRY));

    /** contracts ListingStatus의 enum. */
    static final List<String> STATUSES = List.of("검토 중", "보류", "포기", "계약");

    /** contracts PriceSource의 enum. */
    static final List<String> PRICE_SOURCES = List.of("네이버 부동산", "호갱노노", "KB부동산", "직방", "중개사무소", "기타");

    /** 거절되어야 하는 본문, pointer, 그 pointer의 detail. */
    record Reject(String label, String body, String pointer, String detail) {
    }

    /** 받아야 하는 본문과 저장될 전용면적. */
    record Accept(String label, Map<String, String> body, String storedArea) {
    }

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

    private RealServerClient server;
    private Person person;
    private long household;
    private long complex;
    private LocalDate today;

    @BeforeEach
    void setUp() throws Exception {
        clock.freezeAt(Instant.now());
        today = LocalDate.ofInstant(clock.instant(), SEOUL);
        server = new RealServerClient(port);
        Households households = new Households(mvc, jdbc, sessions);
        person = households.newPerson();
        household = households.createHousehold(person);
        complex = new Complexes(jdbc).complex(COMPLEX_NAME);
    }

    @Test
    @DisplayName("T035 B6 FR-014 US3-3 US3-4: 경계 안의 값(동 20자, 호 비움과 null과 20자, 주소 100자, 호가 1과 9,999,999, 면적 1.00, 999.99, 999.994, 59.9832, 오늘 날짜, 방문 일시 null과 지난 시각, 출처 여섯)은 201이고 앞뒤 공백을 뺀 값과 반올림한 면적으로 저장된다")
    void acceptsBoundaryValues() throws Exception {
        String dong20 = "가".repeat(19) + "동";
        String ho20 = "가".repeat(19) + "호";
        String address100 = "주".repeat(99) + "소";
        List<Accept> cases = new ArrayList<>(List.of(
                new Accept("기본", valid(), "84.97"),
                new Accept("동 20자와 앞뒤 공백", with(valid(), "dong", q("  " + dong20 + "  ")), "84.97"),
                new Accept("동 20 코드 포인트(UTF-16 40자)", with(valid(), "dong", q("𠀀".repeat(20))), "84.97"),
                new Accept("호 없음", with(valid(), "ho", ABSENT), "84.97"),
                new Accept("호 null", with(valid(), "ho", "null"), "84.97"),
                new Accept("호 빈 문자열", with(valid(), "ho", q("")), "84.97"),
                new Accept("호 공백만", with(valid(), "ho", q("   ")), "84.97"),
                new Accept("호 20자와 앞뒤 공백", with(valid(), "ho", q(" " + ho20 + " ")), "84.97"),
                new Accept("주소 100자와 앞뒤 공백", with(valid(), "address", q("  " + address100 + "  ")), "84.97"),
                new Accept("호가 1", with(valid(), "askingPrice", "1"), "84.97"),
                new Accept("호가 9,999,999", with(valid(), "askingPrice", "9999999"), "84.97"),
                new Accept("면적 1.00", with(valid(), "exclusiveArea", "1.00"), "1.00"),
                new Accept("면적 0.995는 1.00", with(valid(), "exclusiveArea", "0.995"), "1.00"),
                new Accept("면적 999.99", with(valid(), "exclusiveArea", "999.99"), "999.99"),
                new Accept("면적 999.994는 999.99", with(valid(), "exclusiveArea", "999.994"), "999.99"),
                new Accept("면적 59.9832는 59.98", with(valid(), "exclusiveArea", "59.9832"), "59.98"),
                new Accept("면적 뒤쪽 0만 많은 84.970000", with(valid(), "exclusiveArea", "84.970000"), "84.97"),
                new Accept("호가 확인 날짜 오늘", with(valid(), "checkedOn", q(today.toString())), "84.97"),
                new Accept("호가 확인 날짜 1년 전", with(valid(), "checkedOn", q(today.minusYears(1).toString())), "84.97"),
                new Accept("방문 일시 null", with(valid(), "visitAt", "null"), "84.97"),
                new Accept("방문 일시 없음", with(valid(), "visitAt", ABSENT), "84.97"),
                new Accept("방문 일시 지난 시각", with(valid(), "visitAt", q("2020-03-01T09:05")), "84.97")));
        for (String source : PRICE_SOURCES) {
            cases.add(new Accept("출처 " + source, with(valid(), "priceSource", q(source)), "84.97"));
        }

        assertThat(interestRows()).as("요청 전 관심 단지가 아니다").isZero();
        for (Accept c : cases) {
            expectStored(c.label(), c.body(), c.storedArea(), register(json(c.body())));
        }
        assertThat(count("listing")).isEqualTo(cases.size());
        assertThat(count("asking_price")).isEqualTo(cases.size());
        assertThat(interestRows()).as("관심 단지가 아니던 단지가 관심 단지가 된다(한 행)").isEqualTo(1);
    }

    @Test
    @DisplayName("T035 B6 FR-014 US3-3: 필드마다 경계 밖, 다른 JSON 타입, 필수 필드 없음은 400 VALIDATION_FAILED이고 그 필드의 pointer와 research R8 문구이며 매물, 호가, 관심 단지 행이 늘지 않고, 올바른 본문은 201")
    void rejectsEachField() throws Exception {
        List<Reject> cases = fieldRejections();
        assertThat(interestRows()).as("요청 전 관심 단지가 아니다").isZero();
        for (Reject c : cases) {
            expectRejected(c, register(c.body()));
        }

        // 짝: 같은 사람과 단지의 올바른 본문은 201이고 세 행이 생긴다(위 400이 입력 때문이다)
        assertThat(register(json(valid())).getResponse().getStatus()).isEqualTo(201);
        assertThat(rowCounts()).isEqualTo(List.of(1L, 1L, 1L));
        assertThat(interestRows()).isEqualTo(1);
    }

    @Test
    @DisplayName("T035 B6 research R8: 여러 필드가 틀리면 본문의 필드 순서와 상관없이 R8 표의 순서에서 처음 걸린 필드 하나만 errors에 담는다")
    void reportsFirstFieldInTableOrder() throws Exception {
        String bad21 = q("가".repeat(21));
        List<Reject> cases = List.of(
                multi("#/complexId", Map.of("complexId", q("1"), "dong", q(""), "checkedOn", q(today.plusDays(1).toString()))),
                multi("#/dong", Map.of("dong", q(""), "ho", bad21, "askingPrice", "0")),
                multi("#/ho", Map.of("ho", bad21, "exclusiveArea", "0", "address", q(""))),
                multi("#/exclusiveArea", Map.of("exclusiveArea", "0", "address", q(""), "checkedOn", "null")),
                multi("#/address", Map.of("address", q(""), "visitAt", q("2026-12-06"), "priceSource", q("부동산앱"))),
                multi("#/visitAt", Map.of("visitAt", q("2026-12-06"), "askingPrice", "0")),
                multi("#/askingPrice", Map.of("askingPrice", "0", "priceSource", q("부동산앱"), "checkedOn", ABSENT)),
                multi("#/priceSource", Map.of("priceSource", ABSENT, "checkedOn", q(today.plusDays(1).toString()))));
        for (Reject c : cases) {
            expectRejected(c, register(c.body()));
        }

        assertThat(register(reversedJson(valid())).getResponse().getStatus()).as("필드 순서를 뒤집은 올바른 본문").isEqualTo(201);
        assertThat(rowCounts()).isEqualTo(List.of(1L, 1L, 1L));
    }

    @Test
    @DisplayName("T035 B6 research R8: 지수 표기의 아주 큰 값과 아주 작은 값(1e400, 1e999999999, 1e-999999999)은 500이나 멈춤이 아니라 바로 400이고 그 필드의 pointer이며, 지수가 int 범위를 넘는 값(1e99999999999, 10e-2147483648)은 400 # 또는 그 필드이고 응답과 로그에 보낸 숫자가 없다")
    void rejectsHugeExponentsQuickly(CapturedOutput output) throws Exception {
        List<Reject> cases = new ArrayList<>();
        for (String value : List.of("1e400", "1e999999999", "-1e999999999", "1e-999999999")) {
            for (String field : List.of("complexId", "exclusiveArea", "askingPrice")) {
                cases.add(reject(field, value));
            }
        }
        cases.add(reject("exclusiveArea", "1e-400"));

        for (Reject c : cases) {
            MvcResult result = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> register(c.body()), c.label() + "이 30초 안에 끝난다");
            expectRejected(c, result);
        }

        // 지수가 int 범위를 넘으면 JSON 파서가 본문을 읽지 못하므로 pointer는 # 또는 그 필드를 허용한다
        Map<String, String> overflowDigits = Map.of("1e99999999999", "99999999999", "10e-2147483648", "2147483648");
        for (String value : overflowDigits.keySet()) {
            for (String field : List.of("complexId", "exclusiveArea", "askingPrice")) {
                String label = field + " " + value;
                MvcResult result = assertTimeoutPreemptively(Duration.ofSeconds(30), () -> register(json(with(valid(), field, value))),
                        label + "이 30초 안에 끝난다");
                assertThat(result.getResponse().getStatus()).as(label + " 상태").isEqualTo(400);
                assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                        .as(label + " Content-Type").isTrue();
                JsonNode problem = JSON.readTree(text(result));
                String pointer = problem.path("errors").path(0).path("pointer").asString();
                assertThat(pointer).as(label + " pointer").isIn("#", "#/" + field);
                String detail = pointer.equals("#") ? UNREADABLE_BODY : FIELD_DETAILS.get(pointer);
                assertThat(problem).as(label + " 본문").isEqualTo(JSON.readTree(validation(pointer, detail)));
                assertThat(text(result)).as(label + " 응답에 보낸 숫자").doesNotContain(overflowDigits.get(value));
                assertThat(rowCounts()).as(label + " 뒤 행 수").isEqualTo(List.of(0L, 0L, 0L));
            }
        }
        String marker = "listing-body-marker-" + UUID.randomUUID();
        LoggerFactory.getLogger(ListingBodySecurityTest.class).warn(marker);
        assertThat(output.getAll()).as("로그 출력을 붙잡고 있다").contains(marker);
        for (String digits : overflowDigits.values()) {
            assertThat(output.getAll()).as("로그에 보낸 숫자").doesNotContain(digits);
        }

        assertThat(register(json(valid())).getResponse().getStatus()).isEqualTo(201);
        assertThat(rowCounts()).isEqualTo(List.of(1L, 1L, 1L));
    }

    @Test
    @DisplayName("T035 B6 research R8: 알 수 없는 필드는 400 #와 알 수 없는 필드 문구이고, 깨진 JSON, 빈 본문, 객체가 아닌 본문은 400 #와 본문을 읽을 수 없다는 문구이며 행이 늘지 않는다")
    void rejectsBodyShape() throws Exception {
        String valid = json(valid());
        String withMemo = valid.substring(0, valid.length() - 1) + ", \"memoMarker\": \"x\"}";
        String withNull = valid.substring(0, valid.length() - 1) + ", \"brokerMarker\": null}";
        List<Reject> cases = List.of(
                new Reject("알 수 없는 필드", withMemo, "#", UNKNOWN_FIELD),
                new Reject("값이 null인 알 수 없는 필드", withNull, "#", UNKNOWN_FIELD),
                new Reject("깨진 JSON", valid.substring(0, valid.length() - 1), "#", UNREADABLE_BODY),
                new Reject("따옴표가 깨진 JSON", "{\"complexId\": " + complex + ", \"dong: }", "#", UNREADABLE_BODY),
                new Reject("빈 본문", "", "#", UNREADABLE_BODY),
                new Reject("배열 본문", "[" + valid + "]", "#", UNREADABLE_BODY),
                new Reject("빈 배열 본문", "[]", "#", UNREADABLE_BODY),
                new Reject("문자열 본문", q("textMarker"), "#", UNREADABLE_BODY),
                new Reject("숫자 본문", "92000", "#", UNREADABLE_BODY),
                new Reject("true 본문", "true", "#", UNREADABLE_BODY),
                new Reject("null 본문", "null", "#", UNREADABLE_BODY));
        assertThat(interestRows()).isZero();
        for (Reject c : cases) {
            MvcResult result = register(c.body());
            expectRejected(c, result);
            assertThat(text(result)).as(c.label() + " 응답에 보낸 이름과 값").doesNotContain("memoMarker").doesNotContain("brokerMarker")
                    .doesNotContain("textMarker");
        }

        assertThat(register(valid).getResponse().getStatus()).isEqualTo(201);
        assertThat(rowCounts()).isEqualTo(List.of(1L, 1L, 1L));
    }

    @Test
    @DisplayName("T035 B6 research R3: 없는 단지의 등록은 입력 검증 뒤 404 NOT_FOUND이고(틀린 동이 함께면 400 #/dong), 행이 늘지 않으며 있는 단지는 201")
    void missingComplexAfterValidation() throws Exception {
        String missing = String.valueOf(jdbc.sql("select last_value from complex_id_seq").query(Long.class).single() + 1000);

        expectProblem(register(json(with(valid(), "complexId", missing))), "없는 단지", 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(rowCounts()).isEqualTo(List.of(0L, 0L, 0L));
        String badDong = json(with(with(valid(), "complexId", missing), "dong", q("")));
        expectRejected(new Reject("없는 단지와 빈 동", badDong, "#/dong", FIELD_DETAILS.get("#/dong")), register(badDong));

        assertThat(register(json(valid())).getResponse().getStatus()).isEqualTo(201);
        assertThat(rowCounts()).isEqualTo(List.of(1L, 1L, 1L));
    }

    @Test
    @DisplayName("T035 B6 research R8 실서버: 대표 경우(동 21자, 문자열 호가, 다섯째 자리 면적, 1e999999999 면적, long 범위를 넘는 호가, 알 수 없는 필드, 깨진 JSON, 빈 본문)는 400 problem+json이고 R8 문구, MockMvc 본문과 같으며 보낸 값이 없고, 올바른 본문은 201")
    void rejectsOnRealServer() throws Exception {
        String session = server.login();
        assertThat(server.send(HttpRequest.newBuilder(server.url("/api/v1/household")).POST(HttpRequest.BodyPublishers.noBody())
                .header("Origin", ORIGIN).header("Cookie", LoginClient.SESSION_COOKIE + "=" + session)).statusCode()).isEqualTo(201);
        String valid = json(valid());
        List<Reject> cases = List.of(
                reject("dong", q("가".repeat(20) + "qzdongMarker")),
                reject("askingPrice", q("92000")),
                reject("exclusiveArea", "84.97501"),
                reject("exclusiveArea", "1e999999999"),
                reject("askingPrice", "9223372036854775808"),
                new Reject("알 수 없는 필드", valid.substring(0, valid.length() - 1) + ", \"memoMarker\": \"x\"}", "#", UNKNOWN_FIELD),
                new Reject("깨진 JSON", valid.substring(0, valid.length() - 1), "#", UNREADABLE_BODY),
                new Reject("빈 본문", "", "#", UNREADABLE_BODY));

        for (Reject c : cases) {
            HttpResponse<String> real = realRegister(session, c.body());
            // 본문이 기대 JSON과 키까지 같으므로 보낸 값이 들어갈 자리가 없다
            JsonNode body = expectProblem(real, c.label(), 400, validation(c.pointer(), c.detail()));
            MvcResult mock = mvc.perform(https(post(PATH)).header(HttpHeaders.ORIGIN, ORIGIN)
                    .cookie(new Cookie(LoginClient.SESSION_COOKIE, session)).contentType(MediaType.APPLICATION_JSON).content(c.body())).andReturn();
            assertThat(mock.getResponse().getStatus()).as(c.label()).isEqualTo(400);
            assertThat(JSON.readTree(text(mock))).as("%s의 MockMvc 본문과 같다", c.label()).isEqualTo(body);
        }
        assertThat(rowCounts()).isEqualTo(List.of(0L, 0L, 0L));

        assertThat(realRegister(session, valid).statusCode()).isEqualTo(201);
        assertThat(rowCounts()).isEqualTo(List.of(1L, 1L, 1L));
    }

    @Test
    @DisplayName("T048 B6 004/FR-018 US4-4: 수정의 경계 안의 값(버전 0, 동 20자, 호 비움과 null과 없음과 20자, 주소 100자, 면적 1.00, 999.99, 999.994, 59.9832, 방문 일시 null과 없음과 지난 시각)은 204이고 앞뒤 공백을 뺀 값과 반올림한 면적으로 저장되며 버전이 1이 되고 상태와 호가는 그대로다")
    void acceptsUpdateBoundaryValues() throws Exception {
        String dong20 = "가".repeat(19) + "동";
        String ho20 = "가".repeat(19) + "호";
        String address100 = "주".repeat(99) + "소";
        List<Accept> cases = List.of(
                new Accept("기본(버전 0)", validUpdate(0), "61.25"),
                new Accept("동 20자와 앞뒤 공백", with(validUpdate(0), "dong", q("  " + dong20 + "  ")), "61.25"),
                new Accept("동 20 코드 포인트(UTF-16 40자)", with(validUpdate(0), "dong", q("𠀀".repeat(20))), "61.25"),
                new Accept("호 없음", with(validUpdate(0), "ho", ABSENT), "61.25"),
                new Accept("호 null", with(validUpdate(0), "ho", "null"), "61.25"),
                new Accept("호 빈 문자열", with(validUpdate(0), "ho", q("")), "61.25"),
                new Accept("호 공백만", with(validUpdate(0), "ho", q("   ")), "61.25"),
                new Accept("호 20자와 앞뒤 공백", with(validUpdate(0), "ho", q(" " + ho20 + " ")), "61.25"),
                new Accept("주소 100자와 앞뒤 공백", with(validUpdate(0), "address", q("  " + address100 + "  ")), "61.25"),
                new Accept("면적 1.00", with(validUpdate(0), "exclusiveArea", "1.00"), "1.00"),
                new Accept("면적 0.995는 1.00", with(validUpdate(0), "exclusiveArea", "0.995"), "1.00"),
                new Accept("면적 999.99", with(validUpdate(0), "exclusiveArea", "999.99"), "999.99"),
                new Accept("면적 999.994는 999.99", with(validUpdate(0), "exclusiveArea", "999.994"), "999.99"),
                new Accept("면적 59.9832는 59.98", with(validUpdate(0), "exclusiveArea", "59.9832"), "59.98"),
                new Accept("면적 뒤쪽 0만 많은 61.250000", with(validUpdate(0), "exclusiveArea", "61.250000"), "61.25"),
                new Accept("방문 일시 null", with(validUpdate(0), "visitAt", "null"), "61.25"),
                new Accept("방문 일시 없음", with(validUpdate(0), "visitAt", ABSENT), "61.25"),
                new Accept("방문 일시 지난 시각", with(validUpdate(0), "visitAt", q("2020-03-01T09:05")), "61.25"));

        // 매번 새 매물(호와 방문 일시가 있고 면적 84.97, 버전 0)을 고쳐 비우기와 바뀐 값이 드러나게 한다
        for (Accept c : cases) {
            long id = registered();
            expectUpdated(c.label(), id, c.body(), c.storedArea(), update(id, json(c.body())));
        }
    }

    @Test
    @DisplayName("T048 B6 004/FR-018 research R8: 수정 본문의 필드마다 경계 밖, 다른 JSON 타입, 필수 필드 없음과 version 없음, -1, 문자열, 실수, long 범위 밖은 400 VALIDATION_FAILED이고 그 필드의 pointer와 R8 문구이며 매물과 호가가 바뀌지 않고, 올바른 본문은 204")
    void rejectsEachUpdateField() throws Exception {
        long id = registered();
        String before = snapshot(id);
        List<Reject> cases = new ArrayList<>();
        sharedFieldValues().forEach((field, values) -> values.forEach(v -> cases.add(reject(validUpdate(0), field, v))));
        for (String v : List.of(ABSENT, "-1", q("0"), "0.0", "1.5", "true", "null", "[0]", "{\"v\": 0}", "9223372036854775808")) {
            cases.add(reject(validUpdate(0), "version", v));
        }
        for (Reject c : cases) {
            expectUnchanged(c, update(id, c.body()), id, before);
        }

        // 짝: 같은 매물에 지금 버전의 올바른 본문은 204다(위 400이 입력 때문이다)
        assertThat(update(id, json(validUpdate(0))).getResponse().getStatus()).isEqualTo(204);
        assertThat(snapshot(id)).isNotEqualTo(before);
    }

    @Test
    @DisplayName("T048 B6 004/FR-014 research R8: 수정 본문의 여러 필드가 틀리면 본문의 필드 순서와 상관없이 R8 표의 순서(동, 호, 전용면적, 주소, 방문 일시, 버전)에서 처음 걸린 필드 하나만 errors에 담는다")
    void reportsFirstUpdateFieldInTableOrder() throws Exception {
        long id = registered();
        String before = snapshot(id);
        String bad21 = q("가".repeat(21));
        List<Reject> cases = List.of(
                multi(validUpdate(0), "#/dong", Map.of("dong", q(""), "ho", bad21, "version", "-1")),
                multi(validUpdate(0), "#/ho", Map.of("ho", bad21, "exclusiveArea", "0", "version", q("0"))),
                multi(validUpdate(0), "#/exclusiveArea", Map.of("exclusiveArea", "0", "address", q(""), "version", ABSENT)),
                multi(validUpdate(0), "#/address", Map.of("address", q(""), "visitAt", q("2026-12-06"), "version", "-1")),
                multi(validUpdate(0), "#/visitAt", Map.of("visitAt", q("2026-12-06"), "version", "null")));
        for (Reject c : cases) {
            expectUnchanged(c, update(id, c.body()), id, before);
        }

        assertThat(update(id, reversedJson(validUpdate(0))).getResponse().getStatus()).as("필드 순서를 뒤집은 올바른 본문").isEqualTo(204);
    }

    @Test
    @DisplayName("T048 B6 004/FR-014 research R8: 수정 본문의 알 수 없는 필드와 등록에만 있는 필드(complexId, askingPrice, priceSource, checkedOn)는 400 #와 알 수 없는 필드 문구이고, 깨진 JSON, 빈 본문, 객체가 아닌 본문은 400 #와 본문을 읽을 수 없다는 문구이며 매물이 바뀌지 않는다")
    void rejectsUpdateBodyShape() throws Exception {
        long id = registered();
        String before = snapshot(id);
        String valid = json(validUpdate(0));
        String open = valid.substring(0, valid.length() - 1);
        List<Reject> cases = List.of(
                new Reject("알 수 없는 필드", open + ", \"memoMarker\": \"x\"}", "#", UNKNOWN_FIELD),
                new Reject("값이 null인 알 수 없는 필드", open + ", \"brokerMarker\": null}", "#", UNKNOWN_FIELD),
                new Reject("complexId", open + ", \"complexId\": " + complex + "}", "#", UNKNOWN_FIELD),
                new Reject("askingPrice", open + ", \"askingPrice\": 92000}", "#", UNKNOWN_FIELD),
                new Reject("priceSource", open + ", \"priceSource\": " + q("직방") + "}", "#", UNKNOWN_FIELD),
                new Reject("checkedOn", open + ", \"checkedOn\": " + q(today.toString()) + "}", "#", UNKNOWN_FIELD),
                new Reject("status", open + ", \"status\": " + q("보류") + "}", "#", UNKNOWN_FIELD),
                new Reject("깨진 JSON", open, "#", UNREADABLE_BODY),
                new Reject("빈 본문", "", "#", UNREADABLE_BODY),
                new Reject("배열 본문", "[" + valid + "]", "#", UNREADABLE_BODY),
                new Reject("문자열 본문", q("textMarker"), "#", UNREADABLE_BODY),
                new Reject("숫자 본문", "0", "#", UNREADABLE_BODY),
                new Reject("true 본문", "true", "#", UNREADABLE_BODY),
                new Reject("null 본문", "null", "#", UNREADABLE_BODY));
        for (Reject c : cases) {
            MvcResult result = update(id, c.body());
            expectUnchanged(c, result, id, before);
            assertThat(text(result)).as(c.label() + " 응답에 보낸 이름과 값").doesNotContain("memoMarker").doesNotContain("brokerMarker")
                    .doesNotContain("textMarker");
        }

        assertThat(update(id, valid).getResponse().getStatus()).isEqualTo(204);
    }

    @Test
    @DisplayName("T048 B6 004/FR-019 research R8: version은 상한이 없어 지금 값과 다른 아주 큰 정수(4294967296, 32비트로 자르면 0)는 400이 아니라 409 LISTING_MODIFIED이고 매물이 바뀌지 않으며, 지금 버전은 204")
    void hugeVersionIsConflict() throws Exception {
        long id = registered();
        String before = snapshot(id);
        assertThat(readListing(id).path("version").intValue()).isZero();

        expectProblem(update(id, json(with(validUpdate(0), "version", "4294967296"))), "version 4294967296", 409,
                ResponseOrderSecurityTest.LISTING_MODIFIED);
        assertThat(snapshot(id)).isEqualTo(before);

        assertThat(update(id, json(validUpdate(0))).getResponse().getStatus()).isEqualTo(204);
    }

    @Test
    @DisplayName("T048 B6 004/FR-017 US4-2: 상태 넷(보류, 포기, 계약, 검토 중)은 각각 204이고 저장되며 버전이 하나씩 오르고 동, 호, 주소, 호가는 그대로다")
    void acceptsEachStatus() throws Exception {
        long id = registered();
        JsonNode original = readListing(id);
        List<String> order = List.of("보류", "포기", "계약", "검토 중");
        assertThat(order).containsExactlyInAnyOrderElementsOf(STATUSES);

        for (int i = 0; i < order.size(); i++) {
            String status = order.get(i);
            MvcResult result = changeStatus(id, json(Map.of("status", q(status))));
            assertThat(result.getResponse().getStatus()).as(status).isEqualTo(204);
            assertThat(text(result)).as(status + " 응답 본문 없음").isEmpty();
            JsonNode read = readListing(id);
            assertThat(read.path("status").asString()).as(status).isEqualTo(status);
            assertThat(read.path("version").intValue()).as(status + " 버전").isEqualTo(i + 1);
            for (String field : List.of("dong", "ho", "exclusiveArea", "address", "visitAt", "askingPrice")) {
                assertThat(read.path(field)).as(status + " 뒤 " + field).isEqualTo(original.path(field));
            }
        }
        assertThat(jdbc.sql("select status from listing where id = :id").param("id", id).query(String.class).single()).isEqualTo("검토 중");
    }

    @Test
    @DisplayName("T048 B6 004/FR-017 US4-2 research R8: 상태 변경 본문의 목록 밖 값, 다른 JSON 타입, status 없음은 400 #/status이고, 알 수 없는 필드(version 포함)는 400 #, 깨진 JSON, 빈 본문, 객체가 아닌 본문은 400 #이며 매물이 바뀌지 않고, 올바른 본문은 204")
    void rejectsStatusBody() throws Exception {
        long id = registered();
        String before = snapshot(id);
        Map<String, String> valid = Map.of("status", q("보류"));
        List<Reject> cases = new ArrayList<>();
        for (String v : List.of(q("검토중"), q(" 보류"), q("완료"), q(""), "1", "true", "null", "[" + q("보류") + "]",
                "{\"v\": " + q("보류") + "}", ABSENT)) {
            cases.add(reject(valid, "status", v));
        }
        String validJson = json(valid);
        String open = validJson.substring(0, validJson.length() - 1);
        cases.addAll(List.of(
                new Reject("version", open + ", \"version\": 0}", "#", UNKNOWN_FIELD),
                new Reject("알 수 없는 필드", open + ", \"memoMarker\": \"x\"}", "#", UNKNOWN_FIELD),
                new Reject("깨진 JSON", open, "#", UNREADABLE_BODY),
                new Reject("빈 본문", "", "#", UNREADABLE_BODY),
                new Reject("배열 본문", "[" + validJson + "]", "#", UNREADABLE_BODY),
                new Reject("문자열 본문", q("보류"), "#", UNREADABLE_BODY),
                new Reject("null 본문", "null", "#", UNREADABLE_BODY)));
        for (Reject c : cases) {
            expectUnchanged(c, changeStatus(id, c.body()), id, before);
        }

        assertThat(changeStatus(id, validJson).getResponse().getStatus()).isEqualTo(204);
        assertThat(readListing(id).path("status").asString()).isEqualTo("보류");
    }

    @Test
    @DisplayName("T048 B6 004/FR-017 004/FR-018 research R8 실서버: 수정과 상태 변경의 대표 경우(동 21자, 문자열 version, version -1, 알 수 없는 필드, 깨진 JSON, 빈 본문, 목록 밖 상태)는 400 problem+json이고 R8 문구, MockMvc 본문과 같으며 매물이 바뀌지 않고, 올바른 본문은 204")
    void rejectsUpdateAndStatusOnRealServer() throws Exception {
        long id = registered();
        String before = snapshot(id);
        String session = person.cookie().getValue();
        String valid = json(validUpdate(0));
        String validStatus = json(Map.of("status", q("보류")));
        String item = PATH + "/" + id;
        record Sent(String path, Reject reject) {
        }
        List<Sent> cases = List.of(
                new Sent(item, reject(validUpdate(0), "dong", q("가".repeat(20) + "qzdongMarker"))),
                new Sent(item, reject(validUpdate(0), "version", q("0"))),
                new Sent(item, reject(validUpdate(0), "version", "-1")),
                new Sent(item, new Reject("알 수 없는 필드", valid.substring(0, valid.length() - 1) + ", \"memoMarker\": \"x\"}", "#", UNKNOWN_FIELD)),
                new Sent(item, new Reject("깨진 JSON", valid.substring(0, valid.length() - 1), "#", UNREADABLE_BODY)),
                new Sent(item, new Reject("빈 본문", "", "#", UNREADABLE_BODY)),
                new Sent(item + "/status", reject(Map.of("status", q("보류")), "status", q("완료"))),
                new Sent(item + "/status", new Reject("상태 빈 본문", "", "#", UNREADABLE_BODY)));

        for (Sent s : cases) {
            Reject c = s.reject();
            JsonNode body = expectProblem(realPut(session, s.path(), c.body()), c.label(), 400, validation(c.pointer(), c.detail()));
            MvcResult mock = put(s.path(), c.body());
            assertThat(mock.getResponse().getStatus()).as(c.label()).isEqualTo(400);
            assertThat(JSON.readTree(text(mock))).as("%s의 MockMvc 본문과 같다", c.label()).isEqualTo(body);
            assertThat(snapshot(id)).as(c.label() + " 뒤 매물").isEqualTo(before);
        }

        assertThat(realPut(session, item, valid).statusCode()).isEqualTo(204);
        assertThat(realPut(session, item + "/status", validStatus).statusCode()).isEqualTo(204);
        assertThat(readListing(id).path("version").intValue()).isEqualTo(2);
    }

    @Test
    @DisplayName("004/FR-014 research R8: 등록의 checkedOn이 연도 0000이면 400 #/checkedOn이고 행이 늘지 않는다")
    void rejectsYearZeroCheckedOn() throws Exception {
        Reject c = reject("checkedOn", q("0000-03-01"));
        expectRejected(c, register(c.body()));
    }

    @Test
    @DisplayName("004/FR-014 research R8: 등록의 visitAt이 연도 0000이면 400 #/visitAt이고 행이 늘지 않는다")
    void rejectsYearZeroVisitAt() throws Exception {
        Reject c = reject("visitAt", q("0000-03-01T10:00"));
        expectRejected(c, register(c.body()));
    }

    @Test
    @DisplayName("004/FR-014 research R8: 수정의 visitAt이 연도 0000이면 400 #/visitAt이고 매물이 바뀌지 않는다")
    void rejectsYearZeroVisitAtOnUpdate() throws Exception {
        long id = registered();
        String before = snapshot(id);
        Reject c = reject(validUpdate(0), "visitAt", q("0000-03-01T10:00"));
        expectUnchanged(c, update(id, c.body()), id, before);
    }

    @Test
    @DisplayName("004/FR-014 research R8: 등록의 checkedOn과 visitAt이 연도 0001이면 201이고 다시 읽은 값이 입력과 같다")
    void storesYearOne() throws Exception {
        MvcResult result = register(json(with(with(valid(), "checkedOn", q("0001-01-01")), "visitAt", q("0001-01-01T00:00"))));
        assertThat(result.getResponse().getStatus()).isEqualTo(201);

        JsonNode read = readListing(JSON.readTree(text(result)).path("listingId").longValue());
        assertThat(read.path("visitAt").asString()).isEqualTo("0001-01-01T00:00");
        assertThat(read.path("askingPrice").path("checkedOn").asString()).isEqualTo("0001-01-01");
    }

    @Test
    @DisplayName("006/FR-003 006/FR-015: 호가 추가 본문의 세 필드가 하나씩 없거나 틀린 값(0, 목록 밖 출처, 내일)이면 400이고 등록과 같은 pointer와 문구이며, 셋 다 틀리면 #/askingPrice 하나만이고, 출처와 날짜가 함께 틀리면 #/priceSource이며, 알 수 없는 필드(version, complexId, amount), 깨진 JSON, 배열, 빈 본문은 400 #이며 호가 행이 그대로이고, 오늘 날짜의 올바른 본문은 201")
    void rejectsAskingPriceBody() throws Exception {
        long id = registered();
        String before = snapshot(id);
        String tomorrow = q(today.plusDays(1).toString());
        Map<String, String> valid = new LinkedHashMap<>();
        valid.put("askingPrice", "95000");
        valid.put("priceSource", q("호갱노노"));
        valid.put("checkedOn", q(today.toString()));
        String validJson = json(valid);
        String open = validJson.substring(0, validJson.length() - 1);
        List<Reject> cases = List.of(
                reject(valid, "askingPrice", ABSENT),
                reject(valid, "askingPrice", "0"),
                reject(valid, "priceSource", ABSENT),
                reject(valid, "priceSource", q("부동산앱")),
                reject(valid, "checkedOn", ABSENT),
                reject(valid, "checkedOn", tomorrow),
                multi(valid, "#/askingPrice", Map.of("askingPrice", "0", "priceSource", q("부동산앱"), "checkedOn", tomorrow)),
                multi(valid, "#/priceSource", Map.of("priceSource", q("부동산앱"), "checkedOn", tomorrow)),
                new Reject("version", open + ", \"version\": 0}", "#", UNKNOWN_FIELD),
                new Reject("complexId", open + ", \"complexId\": " + complex + "}", "#", UNKNOWN_FIELD),
                new Reject("amount", open + ", \"amount\": 95000}", "#", UNKNOWN_FIELD),
                new Reject("깨진 JSON", open, "#", UNREADABLE_BODY),
                new Reject("배열 본문", "[" + validJson + "]", "#", UNREADABLE_BODY),
                new Reject("빈 본문", "", "#", UNREADABLE_BODY));
        for (Reject c : cases) {
            expectUnchanged(c, addPrice(id, c.body()), id, before);
        }

        // 짝: 같은 매물에 오늘 날짜의 올바른 본문은 201이고 호가 행이 하나 늘어난다
        assertThat(addPrice(id, validJson).getResponse().getStatus()).isEqualTo(201);
        assertThat(snapshot(id)).isEqualTo(before + ",95000 호갱노노 " + today);
    }

    private MvcResult addPrice(long id, String body) throws Exception {
        return mvc.perform(ListingWrite.ADD_PRICE.mock(String.valueOf(id), body).cookie(person.cookie())).andReturn();
    }

    /** 올바른 수정 본문(필드 이름과 JSON 원문). 등록 본문(valid())과 모든 값이 다르고, 필드 순서는 research R8 표의 순서다. */
    private static Map<String, String> validUpdate(int version) {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("dong", q("수정동"));
        body.put("ho", q("수정호"));
        body.put("exclusiveArea", "61.25");
        body.put("address", q("수정 주소 5-6"));
        body.put("visitAt", q("2026-12-20T09:15"));
        body.put("version", String.valueOf(version));
        return body;
    }

    /** 올바른 본문으로 등록한 매물 번호. */
    private long registered() throws Exception {
        MvcResult result = register(json(valid()));
        assertThat(result.getResponse().getStatus()).as("등록").isEqualTo(201);
        return JSON.readTree(text(result)).path("listingId").longValue();
    }

    /** 매물 행(암호문 바이트 포함)과 그 호가 행을 한 문자열로. 거절한 요청 뒤 같아야 한다. */
    private String snapshot(long id) {
        return jdbc.sql("""
                        select encode(dong, 'hex') || '|' || coalesce(encode(ho, 'hex'), '-') || '|' || exclusive_area::text || '|'
                               || coalesce(visit_at::text, '-') || '|' || encode(address, 'hex') || '|' || status || '|' || version || '|'
                               || (select string_agg(amount || ' ' || source || ' ' || checked_on, ',' order by id)
                                   from asking_price where listing_id = l.id)
                        from listing l where id = :id""")
                .param("id", id).query(String.class).single();
    }

    /** 204, 본문 없음. 조회 응답과 저장된 행이 보낸 값(앞뒤 공백을 뺀 문자열, 비운 호와 방문 일시는 null, 반올림한 면적)이고 버전 1, 상태와 호가는 등록 그대로다. */
    private void expectUpdated(String label, long id, Map<String, String> body, String storedArea, MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).as(label + " 상태").isEqualTo(204);
        assertThat(text(result)).as(label + " 응답 본문 없음").isEmpty();
        String dong = storedText(body, "dong");
        String ho = storedText(body, "ho");
        String address = storedText(body, "address");
        String visitAt = storedText(body, "visitAt");

        JsonNode read = readListing(id);
        assertThat(read.path("dong").asString()).as(label + " dong").isEqualTo(dong);
        if (ho == null) {
            assertThat(read.path("ho").isNull()).as(label + " ho는 null").isTrue();
        } else {
            assertThat(read.path("ho").asString()).as(label + " ho").isEqualTo(ho);
        }
        assertThat(read.path("exclusiveArea").decimalValue()).as(label + " exclusiveArea").isEqualByComparingTo(storedArea);
        assertThat(read.path("address").asString()).as(label + " address").isEqualTo(address);
        if (visitAt == null) {
            assertThat(read.path("visitAt").isNull()).as(label + " visitAt은 null").isTrue();
        } else {
            assertThat(read.path("visitAt").asString()).as(label + " visitAt").isEqualTo(visitAt);
        }
        assertThat(read.path("status").asString()).as(label).isEqualTo("검토 중");
        assertThat(read.path("version").intValue()).as(label + " 버전").isEqualTo(1);

        record Row(int dongBytes, Integer hoBytes, String area, int addressBytes, Timestamp visitAt, int version) {
        }
        Row row = jdbc.sql("""
                        select octet_length(dong), octet_length(ho), exclusive_area::text, octet_length(address), visit_at, version
                        from listing where id = :id""")
                .param("id", id)
                .query((rs, n) -> new Row(rs.getInt(1), (Integer) rs.getObject(2), rs.getString(3), rs.getInt(4), rs.getTimestamp(5),
                        rs.getInt(6)))
                .single();
        assertThat(row.dongBytes()).as(label + " 동 암호문 길이").isEqualTo(cipherLength(dong));
        assertThat(row.hoBytes()).as(label + " 호 암호문 길이(비움은 null)").isEqualTo(ho == null ? null : cipherLength(ho));
        assertThat(row.area()).as(label + " 저장된 면적").isEqualTo(storedArea);
        assertThat(row.addressBytes()).as(label + " 주소 암호문 길이").isEqualTo(cipherLength(address));
        assertThat(row.visitAt() == null ? null : row.visitAt().toInstant()).as(label + " 방문 일시(한국 시간)")
                .isEqualTo(visitAt == null ? null : LocalDateTime.parse(visitAt).atZone(SEOUL).toInstant());
        assertThat(row.version()).as(label).isEqualTo(1);
        assertThat(jdbc.sql("select amount || '|' || source || '|' || checked_on::text from asking_price where listing_id = :id")
                .param("id", id).query(String.class).list()).as(label + " 호가는 그대로")
                .containsExactly("92000|직방|" + today);
    }

    private void expectUnchanged(Reject c, MvcResult result, long id, String before) throws Exception {
        expectProblem(result, c.label(), 400, validation(c.pointer(), c.detail()));
        assertThat(snapshot(id)).as(c.label() + " 뒤 매물과 호가").isEqualTo(before);
    }

    private JsonNode readListing(long id) throws Exception {
        return ListingWrite.read(mvc, person.cookie(), id);
    }

    private MvcResult update(long id, String body) throws Exception {
        return put(PATH + "/" + id, body);
    }

    private MvcResult changeStatus(long id, String body) throws Exception {
        return put(PATH + "/" + id + "/status", body);
    }

    private MvcResult put(String path, String body) throws Exception {
        return mvc.perform(https(MockMvcRequestBuilders.put(path)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private HttpResponse<String> realPut(String session, String path, String body) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url(path)).timeout(Duration.ofSeconds(30))
                .PUT(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .header("Origin", ORIGIN).header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Cookie", LoginClient.SESSION_COOKIE + "=" + session));
    }

    /** 필드마다 경계 밖, 다른 JSON 타입, 없음. 다른 필드는 모두 올바르다. */
    private List<Reject> fieldRejections() {
        String c = String.valueOf(complex);
        List<Reject> cases = new ArrayList<>();
        add(cases, "complexId", "0", "-1", q(c), c + ".0", "true", "null", "[" + c + "]", "{\"id\": " + c + "}",
                "9223372036854775808", ABSENT);
        sharedFieldValues().forEach((field, values) -> add(cases, field, values.toArray(String[]::new)));
        add(cases, "askingPrice", "0", "10000000", "-1", "1.5", "92000.0", q("92000"), "true", "null", "[92000]", "{\"v\": 92000}",
                "9223372036854775808", "-9223372036854775809", ABSENT);
        add(cases, "priceSource", q("네이버"), q("부동산앱"), q(""), "1", "true", "null", "[" + q("직방") + "]",
                "{\"v\": " + q("직방") + "}", ABSENT);
        add(cases, "checkedOn", q(today.plusDays(1).toString()), q(today + "T00:00"), q(today.toString().replace('-', '/')),
                q(today.toString().replace("-", "")), q("2026-02-30"), q(""), "20261201", "true", "null",
                "[" + q(today.toString()) + "]", "{\"v\": " + q(today.toString()) + "}", ABSENT);
        return cases;
    }

    /** 등록과 수정이 같은 규칙으로 받는 필드(research R8 표의 순서)의 경계 밖, 다른 JSON 타입, 없음. */
    private static Map<String, List<String>> sharedFieldValues() {
        Map<String, List<String>> values = new LinkedHashMap<>();
        values.put("dong", List.of(q(""), q("   "), q("가".repeat(20) + "동"), q("  " + "가".repeat(20) + "동  "), q("𠀀".repeat(21)),
                "101", "true", "null", "[" + q("가짜동") + "]", "{\"v\": " + q("가짜동") + "}", ABSENT));
        values.put("ho", List.of(q("가".repeat(20) + "호"), q(" " + "가".repeat(20) + "호 "), q("𠀀".repeat(21)), "1203", "true",
                "[" + q("가짜호") + "]", "{\"v\": " + q("가짜호") + "}"));
        values.put("exclusiveArea", List.of("0.994", "999.995", "84.97501", "84.970000000000000000001", "0", "-84.97", "1000",
                q("84.97"), "true", "null", "[84.97]", "{\"v\": 84.97}", ABSENT));
        values.put("address", List.of(q(""), q("   "), q("주".repeat(100) + "소"), q(" " + "주".repeat(100) + "소 "), "123", "true", "null",
                "[" + q("예시동 123-4") + "]", "{\"v\": " + q("예시동 123-4") + "}", ABSENT));
        values.put("visitAt", List.of(q("2026-12-06T14:30:00"), q("2026-12-06T14:30+09:00"), q("2026-12-06T14:30Z"), q("2026-12-06"),
                q("2026-12-06 14:30"), q("2026-13-06T14:30"), q(""), "202612061430", "true", "[" + q("2026-12-06T14:30") + "]",
                "{\"v\": " + q("2026-12-06T14:30") + "}"));
        return values;
    }

    private void add(List<Reject> cases, String field, String... values) {
        for (String value : values) {
            cases.add(reject(field, value));
        }
    }

    private Reject reject(String field, String value) {
        return reject(valid(), field, value);
    }

    private static Reject reject(Map<String, String> base, String field, String value) {
        String pointer = "#/" + field;
        return new Reject(field + " " + value, json(with(base, field, value)), pointer, FIELD_DETAILS.get(pointer));
    }

    /** 여러 필드를 바꾸고 본문의 필드 순서를 뒤집는다. */
    private Reject multi(String pointer, Map<String, String> changes) {
        return multi(valid(), pointer, changes);
    }

    private static Reject multi(Map<String, String> base, String pointer, Map<String, String> changes) {
        Map<String, String> body = base;
        for (Map.Entry<String, String> change : changes.entrySet()) {
            body = with(body, change.getKey(), change.getValue());
        }
        return new Reject("여러 필드 " + changes, reversedJson(body), pointer, FIELD_DETAILS.get(pointer));
    }

    /** 올바른 등록 본문(필드 이름과 JSON 원문). 필드 순서는 research R8 표의 순서다. */
    private Map<String, String> valid() {
        Map<String, String> body = new LinkedHashMap<>();
        body.put("complexId", String.valueOf(complex));
        body.put("dong", q("검증동"));
        body.put("ho", q("검증호"));
        body.put("exclusiveArea", "84.97");
        body.put("address", q("예시동 123-4"));
        body.put("visitAt", q("2026-12-06T14:30"));
        body.put("askingPrice", "92000");
        body.put("priceSource", q("직방"));
        body.put("checkedOn", q(today.toString()));
        return body;
    }

    private static Map<String, String> with(Map<String, String> body, String field, String value) {
        Map<String, String> copy = new LinkedHashMap<>(body);
        if (value.equals(ABSENT)) {
            copy.remove(field);
        } else {
            copy.put(field, value);
        }
        return copy;
    }

    private static String json(Map<String, String> body) {
        List<String> pairs = new ArrayList<>();
        body.forEach((field, value) -> pairs.add(q(field) + ": " + value));
        return "{" + String.join(", ", pairs) + "}";
    }

    private static String reversedJson(Map<String, String> body) {
        List<String> pairs = new ArrayList<>();
        body.forEach((field, value) -> pairs.addFirst(q(field) + ": " + value));
        return "{" + String.join(", ", pairs) + "}";
    }

    private static String q(String text) {
        return JSON.writeValueAsString(text);
    }

    /** 문자열 필드의 저장 값: 없거나 null이면 null, 앞뒤 공백을 빼고 비면 null. */
    private static String storedText(Map<String, String> body, String field) {
        if (!body.containsKey(field)) {
            return null;
        }
        JsonNode node = JSON.readTree(body.get(field));
        if (node.isNull()) {
            return null;
        }
        String stripped = node.asString().strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** 201 응답과 조회 응답(recentTrades를 뺀 나머지), 저장된 행이 보낸 본문의 값(앞뒤 공백을 뺀 문자열, 비운 호는 null, 반올림한 면적)과 같다. */
    private void expectStored(String label, Map<String, String> body, String storedArea, MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).as(label + " 상태").isEqualTo(201);
        JsonNode created = JSON.readTree(text(result));
        assertThat(created.path("listingId").isIntegralNumber()).as(label).isTrue();
        long id = created.path("listingId").longValue();
        String dong = storedText(body, "dong");
        String ho = storedText(body, "ho");
        String address = storedText(body, "address");
        String visitAt = storedText(body, "visitAt");
        long amount = Long.parseLong(body.get("askingPrice"));
        String source = storedText(body, "priceSource");
        String checkedOn = storedText(body, "checkedOn");

        assertThat(created.path("complexId").longValue()).as(label).isEqualTo(complex);
        assertThat(created.path("complexName").asString()).as(label).isEqualTo(COMPLEX_NAME);
        assertThat(created.path("dong").asString()).as(label + " dong").isEqualTo(dong);
        if (ho == null) {
            assertThat(created.path("ho").isNull()).as(label + " ho는 null").isTrue();
        } else {
            assertThat(created.path("ho").asString()).as(label + " ho").isEqualTo(ho);
        }
        assertThat(created.path("exclusiveArea").isNumber()).as(label).isTrue();
        assertThat(created.path("exclusiveArea").decimalValue()).as(label + " exclusiveArea").isEqualByComparingTo(storedArea);
        assertThat(created.path("address").asString()).as(label + " address").isEqualTo(address);
        if (visitAt == null) {
            assertThat(created.path("visitAt").isNull()).as(label + " visitAt은 null").isTrue();
        } else {
            assertThat(created.path("visitAt").asString()).as(label + " visitAt").isEqualTo(visitAt);
        }
        assertThat(created.path("status").asString()).as(label).isEqualTo("검토 중");
        assertThat(created.path("version").isIntegralNumber()).as(label).isTrue();
        assertThat(created.path("version").intValue()).as(label).isZero();
        assertThat(created.path("askingPrice").path("amount").longValue()).as(label).isEqualTo(amount);
        assertThat(created.path("askingPrice").path("source").asString()).as(label).isEqualTo(source);
        assertThat(created.path("askingPrice").path("checkedOn").asString()).as(label).isEqualTo(checkedOn);

        record Row(long household, long complex, int dongBytes, Integer hoBytes, String area, int addressBytes, Timestamp visitAt,
                String status, int version) {
        }
        Row row = jdbc.sql("""
                        select household_id, complex_id, octet_length(dong), octet_length(ho), exclusive_area::text,
                               octet_length(address), visit_at, status, version
                        from listing where id = :id""")
                .param("id", id)
                .query((rs, n) -> new Row(rs.getLong(1), rs.getLong(2), rs.getInt(3), (Integer) rs.getObject(4), rs.getString(5),
                        rs.getInt(6), rs.getTimestamp(7), rs.getString(8), rs.getInt(9)))
                .single();
        assertThat(row.household()).as(label).isEqualTo(household);
        assertThat(row.complex()).as(label).isEqualTo(complex);
        assertThat(row.dongBytes()).as(label + " 동 암호문 길이(앞뒤 공백을 뺀 값)").isEqualTo(cipherLength(dong));
        assertThat(row.hoBytes()).as(label + " 호 암호문 길이(비움은 null)").isEqualTo(ho == null ? null : cipherLength(ho));
        assertThat(row.area()).as(label + " 저장된 면적").isEqualTo(storedArea);
        assertThat(row.addressBytes()).as(label + " 주소 암호문 길이(앞뒤 공백을 뺀 값)").isEqualTo(cipherLength(address));
        assertThat(row.visitAt() == null ? null : row.visitAt().toInstant()).as(label + " 방문 일시(한국 시간)")
                .isEqualTo(visitAt == null ? null : LocalDateTime.parse(visitAt).atZone(SEOUL).toInstant());
        assertThat(row.status()).as(label).isEqualTo("검토 중");
        assertThat(row.version()).as(label).isZero();
        assertThat(jdbc.sql("select amount || '|' || source || '|' || checked_on::text from asking_price where listing_id = :id")
                .param("id", id).query(String.class).list()).as(label + " 첫 호가")
                .containsExactly(amount + "|" + source + "|" + checkedOn);

        MvcResult read = mvc.perform(https(get(PATH + "/" + id)).cookie(person.cookie())).andReturn();
        assertThat(read.getResponse().getStatus()).as(label + " 조회").isEqualTo(200);
        ObjectNode found = (ObjectNode) JSON.readTree(text(read));
        assertThat(created.has("recentTrades")).as(label + " 등록 응답의 recentTrades").isFalse();
        assertThat(found.has("recentTrades")).as(label + " 조회 응답의 recentTrades").isTrue();
        found.remove("recentTrades");
        assertThat(found).as(label + " recentTrades를 뺀 조회 응답이 등록 응답과 같다").isEqualTo(created);
    }

    private static int cipherLength(String plain) {
        return CIPHER_OVERHEAD + plain.getBytes(StandardCharsets.UTF_8).length;
    }

    private void expectRejected(Reject c, MvcResult result) throws Exception {
        expectProblem(result, c.label(), 400, validation(c.pointer(), c.detail()));
        assertThat(rowCounts()).as(c.label() + " 뒤 매물, 호가, 관심 단지 행 수").isEqualTo(List.of(0L, 0L, 0L));
    }

    /** contracts ValidationFailed의 type, title, status, detail, code와 오류 하나. */
    private static String validation(String pointer, String detail) {
        return """
                {"type": "https://example.com/problems/validation-failed", "title": "입력값이 올바르지 않습니다", "status": 400,
                 "detail": "입력값 하나를 확인해 주세요.", "code": "VALIDATION_FAILED",
                 "errors": [{"pointer": %s, "detail": %s}]}""".formatted(q(pointer), q(detail));
    }

    private MvcResult register(String body) throws Exception {
        return mvc.perform(https(post(PATH)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private HttpResponse<String> realRegister(String session, String body) throws Exception {
        return server.send(HttpRequest.newBuilder(server.url(PATH)).timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .header("Origin", ORIGIN).header("Content-Type", MediaType.APPLICATION_JSON_VALUE)
                .header("Cookie", LoginClient.SESSION_COOKIE + "=" + session));
    }

    private List<Long> rowCounts() {
        return List.of(count("listing"), count("asking_price"), count("interest_complex"));
    }

    private long count(String table) {
        return jdbc.sql("select count(*) from " + table).query(Long.class).single();
    }

    private long interestRows() {
        return jdbc.sql("select count(*) from interest_complex where household_id = :h and complex_id = :c")
                .param("h", household).param("c", complex).query(Long.class).single();
    }

    private static String text(MvcResult result) throws Exception {
        return result.getResponse().getContentAsString(StandardCharsets.UTF_8);
    }

    /** MockMvc 응답의 상태 코드, application/problem+json, 본문 JSON이 기대 JSON과 키까지 같다. */
    private static void expectProblem(MvcResult result, String label, int status, String expectedJson) throws Exception {
        assertThat(result.getResponse().getStatus()).as(label + " 상태").isEqualTo(status);
        assertThat(result.getResponse().getContentType()).as(label + " Content-Type").isNotNull();
        assertThat(MediaType.parseMediaType(result.getResponse().getContentType()).isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON))
                .as(label + " Content-Type이 application/problem+json").isTrue();
        assertThat(JSON.readTree(text(result))).as(label + " 본문").isEqualTo(JSON.readTree(expectedJson));
    }

    /** 실제 서버 응답의 상태 코드, application/problem+json, 본문 JSON이 기대 JSON과 키까지 같다. 본문 JSON을 준다. */
    private static JsonNode expectProblem(HttpResponse<String> response, String label, int status, String expectedJson) {
        assertThat(response.statusCode()).as(label + " 상태").isEqualTo(status);
        assertThat(MediaType.parseMediaType(response.headers().firstValue(HttpHeaders.CONTENT_TYPE).orElseThrow())
                .isCompatibleWith(MediaType.APPLICATION_PROBLEM_JSON)).as(label + " Content-Type이 application/problem+json").isTrue();
        JsonNode body = JSON.readTree(response.body());
        assertThat(body).as(label + " 본문").isEqualTo(JSON.readTree(expectedJson));
        return body;
    }
}
