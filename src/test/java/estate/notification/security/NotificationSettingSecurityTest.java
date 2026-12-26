package estate.notification.security;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static estate.support.Https.https;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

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
import tools.jackson.databind.ObjectMapper;

import estate.support.GoogleAccount;
import estate.support.Households;
import estate.support.Households.AlertSetting;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * B1: 알림 설정의 확인 순서와 본인(FR-019, US2-2, US2-6, US2-7, API 공통 규칙의 "인증과 권한 확인", 결정 기록 0011의 권한 키 표).
 * 방문 알림과 시점도 같은 순서와 본인 확인을 본다(010 FR-013, FR-016, US2-2, US2-10, US2-11).
 * 준비한 상태: owner와 다른 가구의 owner는 서로 다른 시각에 켰고, member와 가구 없는 사람은 껐다. 방문 알림은 모두 처음 값(켜짐, 24)이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class NotificationSettingSecurityTest {

    private static final String PATH = "/api/v1/me/notification-settings";
    private static final ObjectMapper JSON = new ObjectMapper();

    // specs/009-trade-alerts/contracts/openapi.yaml의 Unauthenticated, Forbidden, ValidationFailed 예시
    private static final String UNAUTHENTICATED = """
            {"type": "https://example.com/problems/unauthenticated", "title": "로그인이 필요합니다", "status": 401,
             "detail": "다시 로그인해 주세요.", "code": "UNAUTHENTICATED"}""";
    private static final String ORIGIN_REJECTED = """
            {"type": "https://example.com/problems/origin-rejected", "title": "허용하지 않은 요청입니다", "status": 403,
             "detail": "서비스 화면에서 다시 시도해 주세요.", "code": "ORIGIN_REJECTED"}""";
    private static final String NO_HOUSEHOLD = """
            {"type": "https://example.com/problems/no-household", "title": "가구가 없습니다", "status": 403,
             "detail": "가구를 만들거나 초대 링크로 들어온 뒤 다시 시도해 주세요.", "code": "NO_HOUSEHOLD"}""";
    private static final String VALIDATION_FAILED = """
            {"type": "https://example.com/problems/validation-failed", "title": "입력값이 올바르지 않습니다", "status": 400,
             "detail": "입력값 하나를 확인해 주세요.", "code": "VALIDATION_FAILED", "errors": [{"pointer": "%s", "detail": "%s"}]}""";
    private static final String INVALID_TRADE_ALERT_ON = VALIDATION_FAILED.formatted("#/tradeAlertOn", "거래 알림을 켤지 끌지 골라 주세요.");
    // specs/010-visit-alerts/contracts/openapi.yaml의 ValidationFailed 예시
    private static final String INVALID_VISIT_ALERT_ON = VALIDATION_FAILED.formatted("#/visitAlertOn", "방문 알림을 켤지 끌지 골라 주세요.");
    private static final String INVALID_LEAD_HOURS = VALIDATION_FAILED.formatted("#/visitAlertLeadHours", "방문 알림을 보낼 시점을 골라 주세요.");
    private static final String UNKNOWN_FIELD = VALIDATION_FAILED.formatted("#", "알 수 없는 필드가 있습니다.");
    private static final String UNREADABLE_BODY = VALIDATION_FAILED.formatted("#", "요청 본문을 읽을 수 없습니다.");

    /** 저장 본문에 넣는 방문 알림의 처음 값. */
    private static final String VISIT_DEFAULTS = "\"visitAlertOn\": true, \"visitAlertLeadHours\": 24";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    private Households households;
    private World world;
    private Instant ownerOnAt;
    private Instant otherOwnerOnAt;

    @BeforeEach
    void setUp() throws Exception {
        households = new Households(mvc, jdbc, sessions);
        world = households.world();
        Instant now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        ownerOnAt = now.minus(Duration.ofDays(2));
        otherOwnerOnAt = now.minus(Duration.ofDays(3));
        households.tradeAlertOnAt(world.ownerA(), ownerOnAt);
        households.tradeAlertOnAt(world.ownerB(), otherOwnerOnAt);
        households.tradeAlertOnAt(world.memberA(), null);
        households.tradeAlertOnAt(world.loner(), null);
    }

    @Test
    @DisplayName("009/FR-019 009/US2-6: 조회는 로그인이 없으면 401 UNAUTHENTICATED, 가구가 없으면 403 NO_HOUSEHOLD다")
    void readRequiresLoginAndHousehold() throws Exception {
        expectExactProblem(mvc.perform(https(get(PATH))).andReturn(), 401, UNAUTHENTICATED);
        expectExactProblem(mvc.perform(secure(get(PATH), world.loner())).andReturn(), 403, NO_HOUSEHOLD);
    }

    @Test
    @DisplayName("009/FR-019 009/US2-6: 틀린 본문의 저장은 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD, 400의 순서로 거절되고 설정이 그대로다")
    void saveIsRejectedInOrder() throws Exception {
        String invalid = "{\"tradeAlertOn\": \"true\", " + VISIT_DEFAULTS + "}";

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        expectExactProblem(mvc.perform(saveFromOtherOrigin(invalid)).andReturn(), 401, UNAUTHENTICATED);
        expectExactProblem(mvc.perform(saveFromOtherOrigin(invalid).cookie(world.loner().cookie())).andReturn(), 403, ORIGIN_REJECTED);
        expectExactProblem(save(world.loner(), invalid), 403, NO_HOUSEHOLD);
        expectExactProblem(save(world.memberA(), invalid), 400, INVALID_TRADE_ALERT_ON);

        expectSetting(world.loner(), null);
        expectSetting(world.memberA(), null);
    }

    @Test
    @DisplayName("010/FR-016 010/US2-10: 시점이 틀린 본문의 저장은 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD, 400의 순서로 거절되고 설정이 그대로다")
    void saveWithInvalidLeadHoursIsRejectedInOrder() throws Exception {
        String invalid = "{\"tradeAlertOn\": true, \"visitAlertOn\": false, \"visitAlertLeadHours\": 12}";

        expectExactProblem(mvc.perform(saveFromOtherOrigin(invalid)).andReturn(), 401, UNAUTHENTICATED);
        expectExactProblem(mvc.perform(saveFromOtherOrigin(invalid).cookie(world.loner().cookie())).andReturn(), 403, ORIGIN_REJECTED);
        expectExactProblem(save(world.loner(), invalid), 403, NO_HOUSEHOLD);
        expectExactProblem(save(world.memberA(), invalid), 400, INVALID_LEAD_HOURS);

        expectSetting(world.loner(), null);
        expectSetting(world.memberA(), null);
    }

    @Test
    @DisplayName("009/FR-019: owner와 member 모두 조회는 200, 저장은 본문 없는 204다")
    void ownerAndMemberCanReadAndSave() throws Exception {
        for (Person person : List.of(world.ownerA(), world.memberA())) {
            mvc.perform(secure(get(PATH), person)).andExpect(status().isOk());

            MvcResult saved = save(person, "{\"tradeAlertOn\": false, " + VISIT_DEFAULTS + "}");
            assertThat(saved.getResponse().getStatus()).isEqualTo(204);
            assertThat(saved.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEmpty();
        }
    }

    @Test
    @DisplayName("009/FR-019 009/US2-2: member가 끄면 자기 설정만 꺼지고 같은 가구의 owner와 다른 가구의 owner의 켠 시각은 그대로다")
    void saveChangesOnlyTheRequester() throws Exception {
        households.tradeAlertOnAt(world.memberA(), ownerOnAt.plus(Duration.ofDays(1)));

        assertThat(save(world.memberA(), "{\"tradeAlertOn\": false, " + VISIT_DEFAULTS + "}").getResponse().getStatus()).isEqualTo(204);

        expectSetting(world.memberA(), null);
        expectSetting(world.ownerA(), ownerOnAt);
        expectSetting(world.ownerB(), otherOwnerOnAt);
    }

    @Test
    @DisplayName("010/FR-013 010/US2-2: member가 방문 알림을 끄고 시점을 바꾸면 자기 설정만 바뀌고 같은 가구의 owner와 다른 가구의 owner의 방문 알림과 시점은 그대로다")
    void saveChangesOnlyTheVisitAlertOfTheRequester() throws Exception {
        households.visitAlert(world.ownerA(), true, 48);
        households.visitAlert(world.ownerB(), true, 24);

        assertThat(save(world.memberA(), "{\"tradeAlertOn\": false, \"visitAlertOn\": false, \"visitAlertLeadHours\": 3}")
                .getResponse().getStatus()).isEqualTo(204);

        expectSetting(world.memberA(), null, false, 3);
        expectSetting(world.ownerA(), ownerOnAt, true, 48);
        expectSetting(world.ownerB(), otherOwnerOnAt, true, 24);
    }

    @Test
    @DisplayName("009/FR-019 009/FR-015: 조회는 켜진 사람에게 true, 꺼진 사람에게 false를 주고 두 사람의 켠 시각을 바꾸지 않는다")
    void readDoesNotChangeTheSetting() throws Exception {
        assertThat(JSON.readTree(read(world.ownerA())).path("tradeAlertOn")).isEqualTo(JSON.readTree("true"));
        assertThat(JSON.readTree(read(world.memberA())).path("tradeAlertOn")).isEqualTo(JSON.readTree("false"));

        expectSetting(world.ownerA(), ownerOnAt);
        expectSetting(world.memberA(), null);
    }

    @Test
    @DisplayName("010/FR-012: 조회 응답의 필드는 tradeAlertOn, visitAlertOn, visitAlertLeadHours, emailVerified 넷뿐이고 로그인 이메일이 없다")
    void responseHasOnlyFourFields() throws Exception {
        String id = "setting-" + UUID.randomUUID();
        String email = id + "@example.com";
        Person person = households.newPerson(GoogleAccount.of(id, email));
        households.createHousehold(person);

        String body = read(person);

        assertThat(JSON.readTree(body)).isEqualTo(JSON.readTree("{\"tradeAlertOn\": true, " + VISIT_DEFAULTS + ", \"emailVerified\": true}"));
        assertThat(body).doesNotContain(email);
    }

    @Test
    @DisplayName("009/FR-019 009/US2-7: tradeAlertOn이 글자 true, 숫자 1과 0, null이거나 없는 저장은 400 #/tradeAlertOn이고 켜진 설정과 꺼진 설정이 그대로다")
    void nonBooleanIsRejected() throws Exception {
        for (String field : List.of("\"tradeAlertOn\": \"true\", ", "\"tradeAlertOn\": 1, ", "\"tradeAlertOn\": 0, ",
                "\"tradeAlertOn\": null, ", "")) {
            expectRejectedWithoutChange("{" + field + VISIT_DEFAULTS + "}", INVALID_TRADE_ALERT_ON);
        }
    }

    // 아래 세 사례는 맞는 필드를 켜진 owner의 저장된 값(켜짐, 켜짐, 24)과 다르게 보낸다. 같으면 맞는 필드만 저장하는 구현도 통과한다
    @Test
    @DisplayName("010/FR-016 010/US2-11: visitAlertOn이 글자 true, 숫자 1, null이거나 없는 저장은 400 #/visitAlertOn이고 거래 알림을 포함한 세 값이 그대로다")
    void nonBooleanVisitAlertIsRejected() throws Exception {
        for (String field : List.of("\"visitAlertOn\": \"true\", ", "\"visitAlertOn\": 1, ", "\"visitAlertOn\": null, ", "")) {
            expectRejectedWithoutChange("{\"tradeAlertOn\": false, " + field + "\"visitAlertLeadHours\": 3}", INVALID_VISIT_ALERT_ON);
        }
    }

    @Test
    @DisplayName("010/FR-016 010/US2-11: visitAlertLeadHours가 글자 24, 24.0, 12, 0, null이거나 없는 저장은 400 #/visitAlertLeadHours이고 거래 알림을 포함한 세 값이 그대로다")
    void leadHoursOutsideTheChoicesAreRejected() throws Exception {
        for (String field : List.of(", \"visitAlertLeadHours\": \"24\"", ", \"visitAlertLeadHours\": 24.0", ", \"visitAlertLeadHours\": 12",
                ", \"visitAlertLeadHours\": 0", ", \"visitAlertLeadHours\": null", "")) {
            expectRejectedWithoutChange("{\"tradeAlertOn\": false, \"visitAlertOn\": false" + field + "}", INVALID_LEAD_HOURS);
        }
    }

    @Test
    @DisplayName("010/FR-016 010/US2-11: 틀린 필드가 여럿이면 tradeAlertOn, visitAlertOn, visitAlertLeadHours 순서로 처음 하나만 400으로 알리고 세 값이 그대로다")
    void onlyTheFirstInvalidFieldIsReported() throws Exception {
        expectRejectedWithoutChange("{\"tradeAlertOn\": \"true\", \"visitAlertOn\": \"true\", \"visitAlertLeadHours\": 12}", INVALID_TRADE_ALERT_ON);
        expectRejectedWithoutChange("{\"tradeAlertOn\": false, \"visitAlertOn\": \"true\", \"visitAlertLeadHours\": 12}", INVALID_VISIT_ALERT_ON);
    }

    @Test
    @DisplayName("009/FR-019 009/US2-7: 알 수 없는 필드가 있는 저장과 깨진 JSON과 빈 본문의 저장은 400 #이고 켜진 설정과 꺼진 설정이 그대로다")
    void unknownFieldAndUnreadableBodyAreRejected() throws Exception {
        // 켜진 owner에게는 끄는 값이, 꺼진 member에게는 켜는 값이 그대로 저장되면 드러난다
        expectRejectedWithoutChange("{\"tradeAlertOn\": false, " + VISIT_DEFAULTS + ", \"unknown\": 1}", UNKNOWN_FIELD);
        expectRejectedWithoutChange("{\"tradeAlertOn\": true, " + VISIT_DEFAULTS + ", \"unknown\": 1}", UNKNOWN_FIELD);
        expectRejectedWithoutChange("{\"tradeAlertOn\": ", UNREADABLE_BODY);
        expectRejectedWithoutChange("", UNREADABLE_BODY);
    }

    @Test
    @DisplayName("009/FR-019 009/US2-7: 다른 사람의 번호를 userId로 넣은 저장은 400 #이고 보낸 사람과 그 사람의 설정이 모두 그대로다")
    void userIdInBodyIsRejected() throws Exception {
        expectExactProblem(save(world.ownerA(), "{\"tradeAlertOn\": false, " + VISIT_DEFAULTS + ", \"userId\": " + world.ownerB().userId() + "}"),
                400, UNKNOWN_FIELD);

        expectSetting(world.ownerA(), ownerOnAt);
        expectSetting(world.ownerB(), otherOwnerOnAt);
    }

    /** 같은 본문을 켜진 owner와 꺼진 member가 보내 둘 다 이 400이고 설정이 그대로임을 확인한다. */
    private void expectRejectedWithoutChange(String body, String expectedProblem) throws Exception {
        expectExactProblem(save(world.ownerA(), body), 400, expectedProblem);
        expectSetting(world.ownerA(), ownerOnAt);
        expectExactProblem(save(world.memberA(), body), 400, expectedProblem);
        expectSetting(world.memberA(), null);
    }

    /** 이 사람의 설정 행의 켠 시각. null이면 꺼진 행이다. 방문 알림은 처음 값이다. */
    private void expectSetting(Person person, Instant onAt) {
        expectSetting(person, onAt, true, 24);
    }

    private void expectSetting(Person person, Instant onAt, boolean visitAlertOn, int visitAlertLeadHours) {
        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(onAt, visitAlertOn, visitAlertLeadHours));
    }

    private String read(Person person) throws Exception {
        return mvc.perform(secure(get(PATH), person)).andExpect(status().isOk()).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8);
    }

    private MvcResult save(Person person, String body) throws Exception {
        return mvc.perform(write(put(PATH), person).contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private static MockHttpServletRequestBuilder saveFromOtherOrigin(String body) {
        return https(put(PATH)).header(HttpHeaders.ORIGIN, "https://evil.example.com").contentType(MediaType.APPLICATION_JSON).content(body);
    }
}
