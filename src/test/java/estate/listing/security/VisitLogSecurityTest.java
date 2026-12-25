package estate.listing.security;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static estate.support.Https.https;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import org.assertj.core.api.ThrowableAssert.ThrowingCallable;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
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
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitLogs.Item;

/**
 * 007 B1: 다른 가구의 매물과 기록은 없는 것과 같은 404이고, 체크리스트는 가구마다 나뉘며, 다른 가구의 항목 번호는 없는 번호와 같다(FR-023).
 * 007 B2: 작성자가 아닌 사람(owner 포함)의 수정과 삭제, 작성자가 비워진 기록의 수정과 삭제는 403이다(FR-011, 결정 기록 0011).
 * 007 B3: 체크리스트 조회와 저장, 기록 목록, 기록 작성, 수정, 삭제가 거절되는 순서와 뺀 단지의 409(FR-018, FR-022, research R3).
 * 007 B7: 메모가 로그와 오류 응답에, 로그인 이메일이 목록 응답에 없다(FR-024, API 공통 규칙의 "응답에 담는 개인정보").
 * 메모와 항목 이름은 모두 가짜다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class VisitLogSecurityTest {

    // specs/007-visit-log/contracts/openapi.yaml의 VisitLogExists, ChecklistModified, permissionDenied, ValidationFailed 예시. 필드별 문구는 research R4의 표
    static final String VISIT_LOG_EXISTS = """
            {"type": "https://example.com/problems/visit-log-exists", "title": "같은 방문일의 내 기록이 있습니다", "status": 409,
             "detail": "그 기록을 수정해 주세요.", "code": "VISIT_LOG_EXISTS"}""";
    static final String CHECKLIST_MODIFIED = """
            {"type": "https://example.com/problems/checklist-modified", "title": "다른 구성원이 먼저 수정했습니다", "status": 409,
             "detail": "체크리스트를 다시 불러온 뒤 수정해 주세요.", "code": "CHECKLIST_MODIFIED"}""";
    private static final String PERMISSION_DENIED = """
            {"type": "https://example.com/problems/permission-denied", "title": "할 수 없는 동작입니다", "status": 403,
             "detail": "이 가구에서 할 수 없는 동작입니다.", "code": "PERMISSION_DENIED"}""";
    private static final String VALIDATION_FAILED = """
            {"type": "https://example.com/problems/validation-failed", "title": "입력값이 올바르지 않습니다", "status": 400,
             "detail": "입력값 하나를 확인해 주세요.", "code": "VALIDATION_FAILED", "errors": [{"pointer": "%s", "detail": "%s"}]}""";
    private static final String INVALID_VISITED_ON = VALIDATION_FAILED.formatted("#/visitedOn", "방문일은 오늘이나 그 이전 날짜로 입력해 주세요.");
    private static final String INVALID_CHECKED_LABELS = VALIDATION_FAILED.formatted("#/checkedLabels", "잠시 후 다시 시도해 주세요.");
    private static final String INVALID_SCORE = VALIDATION_FAILED.formatted("#/score", "점수는 1에서 5 사이여야 합니다.");
    private static final String INVALID_LABEL = VALIDATION_FAILED.formatted("#/items/1/label", "항목 이름은 1자 이상 20자 이하로 입력해 주세요.");
    private static final String INVALID_ITEM_ID = VALIDATION_FAILED.formatted("#/items/1/checklistItemId", "잠시 후 다시 시도해 주세요.");
    private static final String UNKNOWN_FIELD = VALIDATION_FAILED.formatted("#", "알 수 없는 필드가 있습니다.");

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String CHECKLIST = "/api/v1/household/checklist-items";
    private static final String MEMO = "유출확인메모QZ71";
    /** 끝이 잘린 JSON. */
    private static final String BROKEN = "{\"visitedOn\": ";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    private Complexes complexes;
    private VisitLogs logs;
    private LocalDate today;
    private World world;
    private long complex;
    private long listing;

    @BeforeEach
    void setUp() throws Exception {
        complexes = new Complexes(jdbc);
        logs = new VisitLogs(jdbc);
        today = clock.freezeToday();
        world = new Households(mvc, jdbc, sessions).world();
        complex = complexes.complex("예시마을 1단지");
        listing = ListingWrite.register(mvc, world.ownerA().cookie(), complex, "예시동 123-4");
    }

    @Test
    @DisplayName("007/FR-023 007/SC-006 007/US1-12: 다른 가구의 매물의 기록 목록과 작성은 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값과 글자까지 같은 404이고 깨진 JSON의 작성도 404이며, 기록과 관심 단지 행이 늘지 않는다")
    void otherHouseholdListingIsTheSameNotFound() throws Exception {
        String valid = VisitLogs.body(today, List.of(), MEMO, 4);
        // 짝: 같은 매물에 그 가구 사람이 보낸 같은 작성은 201이다
        VisitLogs.create(mvc, world.memberA().cookie(), listing, valid);
        List<String> rows = logs.rows(listing);
        assertThat(rows).as("기록 하나와 체크 결과 열").hasSize(11);

        List<String> bodies = new ArrayList<>();
        for (String id : List.of(String.valueOf(listing), String.valueOf(Long.MAX_VALUE), "0", "abc", "9223372036854775808")) {
            for (MockHttpServletRequestBuilder request : List.of(https(get(VisitLogs.path(id))), VisitLogs.createRequest(id, valid),
                    VisitLogs.createRequest(id, BROKEN))) {
                MvcResult result = mvc.perform(request.cookie(world.ownerB().cookie())).andReturn();
                expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
                bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
            }
        }

        assertThat(bodies).as("모든 404 본문이 글자까지 같다").hasSize(15).containsOnly(bodies.getFirst());
        assertThat(logs.rows(listing)).as("기록이 그대로").isEqualTo(rows);
        assertThat(complexes.addedAt(world.householdB(), complex)).as("다른 가구에 관심 단지가 생기지 않는다").isEmpty();
    }

    @Test
    @DisplayName("007/FR-022 007/US1-13: 체크리스트 조회와 기록 목록은 로그인이 없으면 401 UNAUTHENTICATED, 가구가 없으면 403 NO_HOUSEHOLD이고 구성원에게는 200이다")
    void readsRequireLoginAndHousehold() throws Exception {
        for (String path : List.of(CHECKLIST, VisitLogs.path(String.valueOf(listing)))) {
            expectExactProblem(mvc.perform(https(get(path))).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
            expectExactProblem(mvc.perform(secure(get(path), world.loner())).andReturn(), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
            mvc.perform(secure(get(path), world.memberA())).andExpect(status().isOk());
        }
    }

    @Test
    @DisplayName("007/FR-022 007/US1-13: 방문일이 내일인 작성은 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD, 다른 가구의 매물 404, 내 매물 400의 순서로 거절되고 기록이 생기지 않는다")
    void createIsRejectedInOrder() throws Exception {
        String id = String.valueOf(listing);
        String invalid = VisitLogs.body(today.plusDays(1), List.of(), null, null);

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        expectExactProblem(mvc.perform(createFromOtherOrigin(id, invalid)).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        expectExactProblem(mvc.perform(createFromOtherOrigin(id, invalid).cookie(world.loner().cookie())).andReturn(), 403,
                ListingLocationSecurityTest.ORIGIN_REJECTED);
        expectExactProblem(create(world.loner(), invalid), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(create(world.ownerB(), invalid), 404, ResponseOrderSecurityTest.NOT_FOUND);
        expectExactProblem(create(world.ownerA(), invalid), 400, INVALID_VISITED_ON);
        assertThat(logs.rows(listing)).isEmpty();
    }

    @Test
    @DisplayName("007/FR-023: 한 가구에만 더한 항목은 그 가구의 체크리스트 조회에만 있고 다른 가구의 조회에는 자기 항목만 있다")
    void checklistIsPerHousehold() throws Exception {
        long added = logs.addItem(world.householdA(), "가구A만의항목", 11);

        assertThat(itemIds(world.ownerA())).hasSize(11).contains(added);
        assertThat(itemIds(world.ownerB())).hasSize(10).doesNotContainAnyElementsOf(itemIds(world.ownerA()));
    }

    @Test
    @DisplayName("007/FR-023: checkedItemIds에 다른 가구의 항목 번호를 넣은 작성은 아무 데도 없는 번호를 넣은 것과 응답과 저장 결과가 같아 201이고 우리 가구의 항목 열 개가 모두 체크되지 않으며, 우리 가구의 번호를 넣으면 그 항목이 체크된다")
    void otherHouseholdItemIdIsTheSameAsMissing() throws Exception {
        long others = itemIds(world.ownerB()).getFirst();
        long missing = Long.MAX_VALUE;
        long own = itemIds(world.ownerA()).getFirst();

        List<JsonNode> checks = new ArrayList<>();
        int daysAgo = 0;
        for (long itemId : List.of(others, missing, own)) {
            MvcResult result = create(world.ownerA(), VisitLogs.body(today.minusDays(daysAgo++), List.of(itemId), null, null));
            assertThat(result.getResponse().getStatus()).isEqualTo(201);
            assertThat(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).propertyNames())
                    .containsExactly("visitLogId");
        }
        // 방문일이 늦은 것부터라 저장한 순서와 같다
        VisitLogs.list(mvc, world.ownerA().cookie(), listing).forEach(log -> checks.add(log.path("checks")));

        assertThat(checks).hasSize(3);
        assertThat(checks.get(0)).as("다른 가구의 번호").hasSize(10).allSatisfy(check -> assertThat(check.path("checked").booleanValue()).isFalse());
        assertThat(checks.get(1)).as("없는 번호와 같다").isEqualTo(checks.get(0));
        assertThat(checks.get(2)).as("짝: 우리 가구의 번호").extracting(check -> check.path("checked").booleanValue())
                .containsExactly(true, false, false, false, false, false, false, false, false, false);
    }

    @Test
    @DisplayName("007/FR-004 007/FR-008: 기록 목록에는 그 매물의 기록만 있고, 같은 사람이 다른 매물에 같은 방문일로 저장할 수 있다")
    void logsBelongToTheirListing() throws Exception {
        String othersMemo = "다른가구메모KW38";
        long second = ListingWrite.register(mvc, world.ownerA().cookie(), complex, "예시동 234-5");
        long others = ListingWrite.register(mvc, world.ownerB().cookie(), complex, "예시동 345-6");
        String body = VisitLogs.body(today, List.of(), null, null);

        long firstLog = VisitLogs.create(mvc, world.ownerA().cookie(), listing, body);
        long secondLog = VisitLogs.create(mvc, world.ownerA().cookie(), second, body);
        VisitLogs.create(mvc, world.ownerB().cookie(), others, VisitLogs.body(today, List.of(), othersMemo, null));
        assertThat(VisitLogs.list(mvc, world.ownerB().cookie(), others).toString()).as("전제: 다른 가구에는 메모가 보인다").contains(othersMemo);

        JsonNode firstList = VisitLogs.list(mvc, world.ownerA().cookie(), listing);
        JsonNode secondList = VisitLogs.list(mvc, world.ownerA().cookie(), second);

        assertThat(VisitLogs.ids(firstList)).containsExactly(firstLog);
        assertThat(VisitLogs.ids(secondList)).containsExactly(secondLog);
        assertThat(firstList.toString()).doesNotContain(othersMemo);
        assertThat(secondList.toString()).doesNotContain(othersMemo);
    }

    @Test
    @DisplayName("007/FR-018 007/US4-5: 관심 단지에서 뺀 단지의 매물의 기록 목록은 두 구성원에게 409 COMPLEX_NOT_INTEREST이고 메모가 없으며, 다른 가구 사람에게는 404다")
    void removedComplexListIsConflict() throws Exception {
        VisitLogs.create(mvc, world.ownerA().cookie(), listing, VisitLogs.body(today, List.of(), MEMO, null));
        assertThat(VisitLogs.list(mvc, world.ownerA().cookie(), listing).toString()).as("빼기 전에는 메모가 보인다").contains(MEMO);
        removeInterest();

        for (Person person : List.of(world.ownerA(), world.memberA())) {
            MvcResult result = list(person);
            expectExactProblem(result, 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
            assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain(MEMO);
        }
        expectExactProblem(list(world.ownerB()), 404, ResponseOrderSecurityTest.NOT_FOUND);
    }

    @Test
    @DisplayName("007/FR-008: 두 구성원의 기록이 든 목록 응답에 두 사람의 로그인 이메일이 없다")
    void listHasNoLoginEmail() throws Exception {
        for (Person person : List.of(world.ownerA(), world.memberA())) {
            VisitLogs.create(mvc, person.cookie(), listing, VisitLogs.body(today, List.of(), null, null));
        }
        List<String> emails = new ArrayList<>();
        JSON.readTree(mvc.perform(secure(get("/api/v1/household"), world.ownerA())).andReturn().getResponse()
                .getContentAsString(StandardCharsets.UTF_8)).path("members").forEach(member -> emails.add(member.path("loginEmail").stringValue()));
        assertThat(emails).as("전제: 두 구성원의 이메일").hasSize(2).allMatch(email -> email.matches("household-.+@example\\.com"));

        JsonNode visitLogs = VisitLogs.list(mvc, world.ownerA().cookie(), listing);

        assertThat(visitLogs).as("두 사람의 기록").hasSize(2);
        assertThat(visitLogs.toString()).doesNotContain(emails).doesNotContain("@example.com");
    }

    @Test
    @DisplayName("007/FR-023 007/SC-006 007/US2-7: 다른 가구의 기록의 수정과 삭제는 없는 번호, 0, 숫자가 아닌 값, long 범위를 넘는 값과 글자까지 같은 404이고 깨진 JSON의 수정도 404이며 기록이 그대로이고, 작성자가 보낸 같은 수정과 삭제는 204다")
    void otherHouseholdLogIsTheSameNotFound() throws Exception {
        String own = String.valueOf(create(world.ownerA(), today));
        String valid = VisitLogs.updateBody(today, List.of("소음"), MEMO, 4);
        List<String> rows = logs.rows(listing);
        assertThat(rows).as("기록 하나와 체크 결과 열").hasSize(11);

        List<String> bodies = new ArrayList<>();
        for (String id : List.of(own, String.valueOf(Long.MAX_VALUE), "0", "abc", "9223372036854775808")) {
            for (MockHttpServletRequestBuilder request : List.of(VisitLogs.updateRequest(id, valid), VisitLogs.updateRequest(id, BROKEN),
                    VisitLogs.deleteRequest(id))) {
                MvcResult result = send(request, world.ownerB());
                expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
                bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
            }
        }

        assertThat(bodies).as("모든 404 본문이 글자까지 같다").hasSize(15).containsOnly(bodies.getFirst());
        assertThat(logs.rows(listing)).as("기록이 그대로").isEqualTo(rows);

        expectNoContent(send(VisitLogs.updateRequest(own, valid), world.ownerA()));
        assertThat(logs.rows(listing)).as("짝: 작성자의 수정은 기록을 바꾼다").isNotEqualTo(rows);
        expectNoContent(send(VisitLogs.deleteRequest(own), world.ownerA()));
        assertThat(logs.rows(listing)).as("짝: 작성자의 삭제는 기록을 지운다").isEmpty();
    }

    @Test
    @DisplayName("007/FR-011 007/SC-006 007/US2-6: owner와 member가 서로의 기록이나 작성자가 비워진 기록을 수정하거나 삭제하면 403 PERMISSION_DENIED이고 깨진 JSON의 수정도 403이며 모든 기록이 그대로이고, 자기 기록의 같은 수정과 삭제는 204다")
    void onlyTheAuthorCanChange() throws Exception {
        Person owner = world.ownerA();
        Person member = world.memberA();
        long ownerLog = create(owner, today);
        long memberLog = create(member, today);
        LinkedHashMap<String, Boolean> checks = new LinkedHashMap<>();
        checks.put("소음", false);
        long left = logs.insert(listing, null, today, 3, "나간 사람의 가짜 메모", checks, clock.instant());
        String valid = VisitLogs.updateBody(today, List.of("소음"), MEMO, 4);
        List<String> rows = logs.rows(listing);
        assertThat(rows).as("기록 셋과 체크 결과 21개").hasSize(24);

        expectPermissionDenied(owner, memberLog, valid);
        expectPermissionDenied(member, ownerLog, valid);
        expectPermissionDenied(owner, left, valid);
        expectPermissionDenied(member, left, valid);
        assertThat(logs.rows(listing)).as("기록이 그대로").isEqualTo(rows);

        // 짝: 같은 본문을 작성자가 보내면 통과한다
        expectNoContent(send(VisitLogs.updateRequest(String.valueOf(ownerLog), valid), owner));
        expectNoContent(send(VisitLogs.updateRequest(String.valueOf(memberLog), valid), member));
        expectNoContent(send(VisitLogs.deleteRequest(String.valueOf(ownerLog)), owner));
        expectNoContent(send(VisitLogs.deleteRequest(String.valueOf(memberLog)), member));
        assertThat(logs.rows(listing)).as("작성자가 비워진 기록과 그 체크 결과만 남는다")
                .isEqualTo(rows.stream().filter(row -> row.startsWith(left + "|")).toList()).hasSize(2);
    }

    @Test
    @DisplayName("007/FR-022: 기록의 수정(방문일이 내일)과 삭제는 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD, 다른 가구의 기록 404, 남의 기록 403 PERMISSION_DENIED의 순서로 거절되고, 내 기록이면 그 수정은 400이며 기록이 그대로다")
    void changeIsRejectedInOrder() throws Exception {
        String id = String.valueOf(create(world.ownerA(), today));
        String invalid = VisitLogs.updateBody(today.plusDays(1), List.of(), null, null);
        List<String> rows = logs.rows(listing);

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        for (HttpMethod method : List.of(HttpMethod.PUT, HttpMethod.DELETE)) {
            expectExactProblem(mvc.perform(changeFromOtherOrigin(method, id, invalid)).andReturn(), 401,
                    ResponseOrderSecurityTest.UNAUTHENTICATED);
            expectExactProblem(send(changeFromOtherOrigin(method, id, invalid), world.loner()), 403,
                    ListingLocationSecurityTest.ORIGIN_REJECTED);
        }
        expectExactProblem(send(VisitLogs.updateRequest(id, invalid), world.loner()), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(send(VisitLogs.deleteRequest(id), world.loner()), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(send(VisitLogs.updateRequest(id, invalid), world.ownerB()), 404, ResponseOrderSecurityTest.NOT_FOUND);
        expectExactProblem(send(VisitLogs.deleteRequest(id), world.ownerB()), 404, ResponseOrderSecurityTest.NOT_FOUND);
        expectExactProblem(send(VisitLogs.updateRequest(id, invalid), world.memberA()), 403, PERMISSION_DENIED);
        expectExactProblem(send(VisitLogs.deleteRequest(id), world.memberA()), 403, PERMISSION_DENIED);
        expectExactProblem(send(VisitLogs.updateRequest(id, invalid), world.ownerA()), 400, INVALID_VISITED_ON);
        assertThat(logs.rows(listing)).isEqualTo(rows);
    }

    @Test
    @DisplayName("007/FR-018 007/FR-022 007/US2-9: 뺀 단지의 매물에서 남의 기록의 수정은 403 PERMISSION_DENIED, 내 기록의 틀린 수정은 400, 다른 내 기록과 방문일이 겹치는 올바른 수정은 409 COMPLEX_NOT_INTEREST이고, 삭제는 남의 기록이 403, 내 기록이 409이며 기록이 그대로다")
    void removedComplexChangeIsConflict() throws Exception {
        String own = String.valueOf(create(world.ownerA(), today));
        create(world.ownerA(), today.minusDays(1));
        String others = String.valueOf(create(world.memberA(), today));
        String invalid = VisitLogs.updateBody(today.plusDays(1), List.of(), null, null);
        String sameDay = VisitLogs.updateBody(today.minusDays(1), List.of(), null, null);
        List<String> rows = logs.rows(listing);
        removeInterest();

        expectExactProblem(send(VisitLogs.updateRequest(others, invalid), world.ownerA()), 403, PERMISSION_DENIED);
        expectExactProblem(send(VisitLogs.updateRequest(own, invalid), world.ownerA()), 400, INVALID_VISITED_ON);
        // 같은 방문일의 409보다 먼저다
        expectExactProblem(send(VisitLogs.updateRequest(own, sameDay), world.ownerA()), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(send(VisitLogs.deleteRequest(others), world.ownerA()), 403, PERMISSION_DENIED);
        expectExactProblem(send(VisitLogs.deleteRequest(own), world.ownerA()), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        assertThat(logs.rows(listing)).isEqualTo(rows);
        assertThat(complexes.addedAt(world.householdA(), complex)).as("관심 단지로 다시 만들지 않는다").isEmpty();
    }

    @Test
    @DisplayName("007/FR-009: 기록을 저장한 뒤 가구의 체크리스트에 더한 이름을 checkedLabels에 넣은 수정은 checkedLabels를 가리키는 400이고 기록이 그대로이며, 저장된 이름만 넣으면 204다")
    void labelMissingFromTheLogIsRejected() throws Exception {
        String id = String.valueOf(create(world.ownerA(), today));
        logs.addItem(world.householdA(), "나중에 더한 항목", 11);
        List<String> rows = logs.rows(listing);

        expectExactProblem(send(VisitLogs.updateRequest(id, VisitLogs.updateBody(today, List.of("소음", "나중에 더한 항목"), null, null)),
                world.ownerA()), 400, INVALID_CHECKED_LABELS);
        assertThat(logs.rows(listing)).isEqualTo(rows);

        expectNoContent(send(VisitLogs.updateRequest(id, VisitLogs.updateBody(today, List.of("소음"), null, null)), world.ownerA()));
    }

    @Test
    @DisplayName("007/FR-022 007/US1-13: 앞 버전과 이름이 빈 항목을 함께 보낸 체크리스트 저장은 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD의 순서로 거절되고, 내 가구면 409가 아니라 그 이름을 가리키는 400이며 항목이 그대로다")
    void checklistSaveIsRejectedInOrder() throws Exception {
        JsonNode old = VisitLogs.checklist(mvc, world.ownerA().cookie());
        logs.addItem(world.householdA(), "나중에 더한 항목", 11);
        String invalid = VisitLogs.checklistBody(old, List.of(VisitLogs.items(old).getFirst(), new Item(null, " ")));
        List<String> rows = logs.itemRows(world.householdA());

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        expectExactProblem(mvc.perform(saveChecklistFromOtherOrigin(invalid)).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        expectExactProblem(send(saveChecklistFromOtherOrigin(invalid), world.loner()), 403, ListingLocationSecurityTest.ORIGIN_REJECTED);
        expectExactProblem(send(VisitLogs.saveChecklistRequest(invalid), world.loner()), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(send(VisitLogs.saveChecklistRequest(invalid), world.ownerA()), 400, INVALID_LABEL);
        assertThat(logs.itemRows(world.householdA())).isEqualTo(rows).hasSize(11);
    }

    @Test
    @DisplayName("007/FR-023 007/US3-11: 둘째 항목에 다른 가구의 항목 번호를 넣은 체크리스트 저장은 아무 데도 없는 번호를 넣은 것과 글자까지 같은 400이고 두 가구의 항목이 그대로이며, 같은 자리에 우리 가구의 번호를 넣으면 200이고 우리 가구의 항목만 바뀐다")
    void otherHouseholdItemIdInSaveIsTheSameAsMissing() throws Exception {
        JsonNode checklist = VisitLogs.checklist(mvc, world.ownerA().cookie());
        List<Item> own = VisitLogs.items(checklist);
        long others = itemIds(world.ownerB()).get(1);
        List<String> rowsA = logs.itemRows(world.householdA());
        List<String> rowsB = logs.itemRows(world.householdB());
        assertThat(rowsB).as("전제: 다른 가구에도 항목이 있다").hasSize(10);

        List<String> bodies = new ArrayList<>();
        for (long itemId : List.of(others, Long.MAX_VALUE)) {
            MvcResult result = send(VisitLogs.saveChecklistRequest(
                    VisitLogs.checklistBody(checklist, List.of(own.getFirst(), new Item(itemId, "바꾼 이름")))), world.ownerA());
            expectExactProblem(result, 400, INVALID_ITEM_ID);
            bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }
        assertThat(bodies.get(1)).as("두 400 본문이 글자까지 같다").isEqualTo(bodies.get(0));
        assertThat(logs.itemRows(world.householdA())).isEqualTo(rowsA);
        assertThat(logs.itemRows(world.householdB())).isEqualTo(rowsB);

        List<Item> changed = List.of(own.getFirst(), new Item(own.get(1).id(), "바꾼 이름"));
        VisitLogs.saveChecklist(mvc, world.ownerA().cookie(), VisitLogs.checklistBody(checklist, changed));
        assertThat(VisitLogs.items(VisitLogs.checklist(mvc, world.ownerA().cookie()))).as("짝: 우리 가구의 항목이 바뀌었다").isEqualTo(changed);
        assertThat(logs.itemRows(world.householdB())).as("다른 가구의 항목 행이 그대로").isEqualTo(rowsB);
    }

    @Test
    @DisplayName("007/FR-015 007/US3-11: 항목 이름이 모두 같은 다른 가구가 조회한 version으로 보낸 체크리스트 저장은 409 CHECKLIST_MODIFIED이고 두 가구의 항목이 그대로이며, 우리 가구의 version이면 200이다")
    void otherHouseholdVersionConflicts() throws Exception {
        JsonNode own = VisitLogs.checklist(mvc, world.ownerA().cookie());
        JsonNode others = VisitLogs.checklist(mvc, world.ownerB().cookie());
        assertThat(VisitLogs.items(others)).as("전제: 이름과 순서가 같고 번호만 다르다").extracting(Item::label)
                .isEqualTo(VisitLogs.items(own).stream().map(Item::label).toList());
        List<Item> changed = VisitLogs.items(own).subList(0, 3);
        List<String> rowsA = logs.itemRows(world.householdA());
        List<String> rowsB = logs.itemRows(world.householdB());

        expectExactProblem(send(VisitLogs.saveChecklistRequest(VisitLogs.checklistBody(others, changed)), world.ownerA()), 409,
                CHECKLIST_MODIFIED);
        assertThat(logs.itemRows(world.householdA())).isEqualTo(rowsA);
        assertThat(logs.itemRows(world.householdB())).isEqualTo(rowsB);

        VisitLogs.saveChecklist(mvc, world.ownerA().cookie(), VisitLogs.checklistBody(own, changed));
    }

    @Test
    @DisplayName("007/FR-015 007/FR-022: 앞 버전과 없는 항목 번호를 함께 보낸 체크리스트 저장은 그 번호의 400이 아니라 409 CHECKLIST_MODIFIED이고 항목이 그대로다")
    void oldVersionIsCheckedBeforeItemIds() throws Exception {
        JsonNode old = VisitLogs.checklist(mvc, world.ownerA().cookie());
        List<Item> missing = List.of(VisitLogs.items(old).getFirst(), new Item(Long.MAX_VALUE, "바꾼 이름"));
        // 짝: 바뀌기 전에는 같은 본문이 그 번호의 400이다
        expectExactProblem(send(VisitLogs.saveChecklistRequest(VisitLogs.checklistBody(old, missing)), world.ownerA()), 400, INVALID_ITEM_ID);
        logs.addItem(world.householdA(), "나중에 더한 항목", 11);
        List<String> rows = logs.itemRows(world.householdA());

        expectExactProblem(send(VisitLogs.saveChecklistRequest(VisitLogs.checklistBody(old, missing)), world.ownerA()), 409,
                CHECKLIST_MODIFIED);
        assertThat(logs.itemRows(world.householdA())).isEqualTo(rows);
    }

    @ParameterizedTest(name = "estate 로거 {0}")
    @EnumSource(value = LogLevel.class, names = {"INFO", "DEBUG"})
    @DisplayName("007/FR-024 007/SC-009: 메모가 든 작성이 성공, 400(틀린 점수, 알 수 없는 필드), 409로 끝난 뒤 로그에 메모 원문이 없고 400과 409의 응답에도 없다")
    void memoIsNotLeaked(LogLevel level, CapturedOutput output) throws Throwable {
        String valid = VisitLogs.body(today, List.of(), MEMO, 4);
        expectNoMemoInLog(level, output, () -> {
            assertThat(create(world.ownerA(), valid).getResponse().getStatus()).isEqualTo(201);
            assertThat(logs.rows(listing).getFirst()).as("전제: 메모가 저장되었다").contains(MEMO);

            expectRejectedWithoutMemo(create(world.ownerA(), VisitLogs.body(today, List.of(), MEMO, 6)), 400, INVALID_SCORE);
            expectRejectedWithoutMemo(create(world.ownerA(), valid.substring(0, valid.length() - 1) + ", \"photo\": 1}"), 400, UNKNOWN_FIELD);
            expectRejectedWithoutMemo(create(world.ownerA(), valid), 409, VISIT_LOG_EXISTS);
        });
    }

    @ParameterizedTest(name = "estate 로거 {0}")
    @EnumSource(value = LogLevel.class, names = {"INFO", "DEBUG"})
    @DisplayName("007/FR-024 007/SC-009: 메모가 든 수정이 성공(204), 400(틀린 점수), 409(같은 방문일), 403(남의 기록)으로 끝난 뒤 로그에 메모 원문이 없고 네 응답에도 없다")
    void updatedMemoIsNotLeaked(LogLevel level, CapturedOutput output) throws Throwable {
        String own = String.valueOf(create(world.ownerA(), today));
        create(world.ownerA(), today.minusDays(1));
        String others = String.valueOf(create(world.memberA(), today));
        String valid = VisitLogs.updateBody(today, List.of(), MEMO, 4);
        expectNoMemoInLog(level, output, () -> {
            expectNoContent(send(VisitLogs.updateRequest(own, valid), world.ownerA()));
            assertThat(logs.rows(listing).getFirst()).as("전제: 메모가 저장되었다").contains(MEMO);

            expectRejectedWithoutMemo(send(VisitLogs.updateRequest(own, VisitLogs.updateBody(today, List.of(), MEMO, 6)), world.ownerA()), 400,
                    INVALID_SCORE);
            expectRejectedWithoutMemo(send(VisitLogs.updateRequest(own, VisitLogs.updateBody(today.minusDays(1), List.of(), MEMO, 4)),
                    world.ownerA()), 409, VISIT_LOG_EXISTS);
            expectRejectedWithoutMemo(send(VisitLogs.updateRequest(others, valid), world.ownerA()), 403, PERMISSION_DENIED);
        });
    }

    /** estate 로거를 이 수준으로 두고 requests를 보낸 동안의 로그에 메모 원문이 없다. */
    private static void expectNoMemoInLog(LogLevel level, CapturedOutput output, ThrowingCallable requests) throws Throwable {
        LoggingSystem logging = LoggingSystem.get(VisitLogSecurityTest.class.getClassLoader());
        // 앞 사례가 남긴 출력(실패한 사례의 요청 덤프 포함)은 보지 않는다
        int logStart = output.getAll().length();
        logging.setLogLevel("estate", level);
        try {
            requests.call();
            LoggerFactory.getLogger("estate.VisitLogLeakTest").atLevel(Level.valueOf(level.name())).log("visit-log-leak-marker");
        } finally {
            logging.setLogLevel("estate", null);
        }

        String log = output.getAll().substring(logStart);
        assertThat(log).as("전제: 이 수준의 로그를 붙잡고 있다").contains("visit-log-leak-marker");
        assertThat(log).doesNotContain(MEMO);
    }

    private static void expectRejectedWithoutMemo(MvcResult result, int status, String expected) throws Exception {
        expectExactProblem(result, status, expected);
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).doesNotContain(MEMO);
    }

    /** 남의 기록의 올바른 수정, 깨진 JSON의 수정, 삭제가 모두 403이다. */
    private void expectPermissionDenied(Person person, long visitLogId, String validBody) throws Exception {
        String id = String.valueOf(visitLogId);
        for (MockHttpServletRequestBuilder request : List.of(VisitLogs.updateRequest(id, validBody), VisitLogs.updateRequest(id, BROKEN),
                VisitLogs.deleteRequest(id))) {
            expectExactProblem(send(request, person), 403, PERMISSION_DENIED);
        }
    }

    private static void expectNoContent(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).as(result.getRequest().getMethod()).isEqualTo(204);
        assertThat(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).isEmpty();
    }

    private MvcResult send(MockHttpServletRequestBuilder request, Person person) throws Exception {
        return mvc.perform(request.cookie(person.cookie())).andReturn();
    }

    /** 체크, 메모, 점수가 없는 기록을 저장하고 번호를 준다. */
    private long create(Person person, LocalDate visitedOn) throws Exception {
        return VisitLogs.create(mvc, person.cookie(), listing, VisitLogs.body(visitedOn, List.of(), null, null));
    }

    private void removeInterest() throws Exception {
        mvc.perform(write(delete("/api/v1/household/interest-complexes/" + complex), world.ownerA())).andExpect(status().isNoContent());
    }

    private static MockHttpServletRequestBuilder changeFromOtherOrigin(HttpMethod method, String id, String body) {
        return https(request(method, VisitLogs.logPath(id))).header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static MockHttpServletRequestBuilder saveChecklistFromOtherOrigin(String body) {
        return https(put(CHECKLIST)).header(HttpHeaders.ORIGIN, "https://evil.example.com").contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MvcResult create(Person person, String body) throws Exception {
        return mvc.perform(VisitLogs.createRequest(String.valueOf(listing), body).cookie(person.cookie())).andReturn();
    }

    private static MockHttpServletRequestBuilder createFromOtherOrigin(String id, String body) {
        return https(post(VisitLogs.path(id))).header(HttpHeaders.ORIGIN, "https://evil.example.com")
                .contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private MvcResult list(Person person) throws Exception {
        return mvc.perform(secure(get(VisitLogs.path(String.valueOf(listing))), person)).andReturn();
    }

    private List<Long> itemIds(Person person) throws Exception {
        List<Long> ids = new ArrayList<>();
        VisitLogs.checklist(mvc, person.cookie()).path("items").forEach(item -> ids.add(item.path("checklistItemId").longValue()));
        return ids;
    }
}
