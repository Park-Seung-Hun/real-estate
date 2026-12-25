package estate.listing;

import static estate.support.Households.write;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import tools.jackson.databind.JsonNode;

import estate.support.Complexes;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;

/**
 * 007 US1 기록 작성과 함께 보기(FR-002, FR-003, FR-005, FR-006, FR-008)와 US2 내 기록의 수정과 삭제(FR-004, FR-009, FR-010, FR-012)의 서버 시나리오.
 * 본문의 경계값은 VisitLogBodyTest가, 거절되는 순서와 다른 가구는 VisitLogSecurityTest가 본다. 메모와 이름은 모두 가짜 값이다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class VisitLogTest {

    private static final List<String> DEFAULT_LABELS = List.of("채광", "통풍", "소음", "누수와 결로", "수압과 배수", "주차", "엘리베이터",
            "조망과 향", "동 위치", "주변 환경");
    private static final String CHECK_FAILURE = "test: visit_log_check insert blocked";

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
    private Person owner;
    private Person member;
    private long complex;
    private long listing;

    @BeforeEach
    void setUp() throws Exception {
        complexes = new Complexes(jdbc);
        logs = new VisitLogs(jdbc);
        today = clock.freezeToday();
        world = new Households(mvc, jdbc, sessions).world();
        owner = world.ownerA();
        member = world.memberA();
        complex = complexes.complex("예시마을 1단지");
        listing = ListingWrite.register(mvc, owner.cookie(), complex, "예시동 123-4");
    }

    /** 실패 주입 트리거는 테스트가 중간에 실패해도 남기지 않는다. */
    @AfterEach
    void allowCheckInsert() {
        jdbc.sql("drop trigger if exists test_block_check_insert on visit_log_check").update();
        jdbc.sql("drop function if exists test_block_check_insert()").update();
    }

    @Test
    @DisplayName("007/FR-002 007/US1-1: 새 가구의 체크리스트는 두 구성원에게 기본 항목 10개가 정해진 순서로 같은 version과 함께 보이고, 맨 앞 순서의 항목이 더해지면 그 항목부터 보이며 version이 달라진다")
    void newHouseholdHasDefaultItems() throws Exception {
        JsonNode checklist = VisitLogs.checklist(mvc, owner.cookie());

        assertThat(checklist.propertyNames()).containsExactlyInAnyOrder("version", "items");
        assertThat(checklist.path("version").stringValue()).isNotBlank();
        assertThat(checklist.path("items")).allSatisfy(item -> assertThat(item.propertyNames())
                .containsExactlyInAnyOrder("checklistItemId", "label"));
        assertThat(labels(checklist)).isEqualTo(DEFAULT_LABELS);
        assertThat(VisitLogs.checklist(mvc, member.cookie())).as("다른 구성원도 같은 항목과 version").isEqualTo(checklist);

        // 번호는 가장 크고 순서는 맨 앞이라 번호로 정렬하면 달라진다
        long first = logs.addItem(world.householdA(), "맨 앞 항목", 0);
        JsonNode changed = VisitLogs.checklist(mvc, owner.cookie());

        assertThat(itemIds(changed).getFirst()).isEqualTo(first);
        assertThat(labels(changed)).hasSize(11).startsWith("맨 앞 항목", "채광");
        assertThat(changed.path("version")).isNotEqualTo(checklist.path("version"));
    }

    @Test
    @DisplayName("007/FR-005 007/FR-008 007/US1-3: 항목 일부를 순서와 다르게 체크하고 메모와 점수를 넣어 저장하면 목록의 기록에 방문일, 점수, 메모와 항목 10개의 이름, 순서, 체크 여부가 저장한 대로 있다")
    void savedValuesAreListed() throws Exception {
        List<Long> ids = itemIds(VisitLogs.checklist(mvc, owner.cookie()));
        LocalDate visitedOn = today.minusDays(3);

        long id = VisitLogs.create(mvc, owner.cookie(), listing,
                VisitLogs.body(visitedOn, List.of(ids.get(5), ids.get(0), ids.get(8)), "거실이 밝고 소음이 적음", 4));

        JsonNode log = onlyLog(owner);
        assertThat(log.propertyNames()).containsExactlyInAnyOrder("visitLogId", "mine", "authorLeft", "authorDisplayName", "visitedOn",
                "score", "memo", "checks", "createdAt", "updatedAt");
        assertThat(log.path("visitLogId").longValue()).isEqualTo(id);
        assertThat(log.path("visitedOn").stringValue()).isEqualTo(visitedOn.toString());
        assertThat(log.path("score").intValue()).isEqualTo(4);
        assertThat(log.path("memo").stringValue()).isEqualTo("거실이 밝고 소음이 적음");
        assertThat(checks(log)).containsExactly("채광=true", "통풍=false", "소음=false", "누수와 결로=false", "수압과 배수=false", "주차=true",
                "엘리베이터=false", "조망과 향=false", "동 위치=true", "주변 환경=false");
    }

    @Test
    @DisplayName("007/FR-005 007/FR-008: 체크 결과는 행을 넣은 순서나 이름 순서가 아니라 저장된 순서 값대로 보인다")
    void checksFollowStoredOrder() throws Exception {
        long id = insertLeft(0);
        // 넣는 순서(다, 가, 나)와 이름 순서(가, 나, 다)가 모두 순서 값(나, 다, 가)과 다르다
        logs.insertCheck(id, "다 항목", 2, true);
        logs.insertCheck(id, "가 항목", 3, false);
        logs.insertCheck(id, "나 항목", 1, true);

        assertThat(checks(onlyLog(owner))).containsExactly("나 항목=true", "다 항목=true", "가 항목=false");
    }

    @Test
    @DisplayName("007/FR-003 007/FR-005 007/US1-4: 방문일만 두고 저장하면 점수와 메모가 null이고 항목 10개가 모두 체크되지 않은 것으로 남는다")
    void visitedOnAloneIsEnough() throws Exception {
        VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today, List.of(), null, null));

        JsonNode log = onlyLog(owner);
        assertThat(log.get("score").isNull()).isTrue();
        assertThat(log.get("memo").isNull()).isTrue();
        assertThat(checks(log)).isEqualTo(DEFAULT_LABELS.stream().map(label -> label + "=false").toList());
    }

    @Test
    @DisplayName("007/FR-003 007/US1-5: 방문일이 내일이면 방문일을 가리키는 400이고 기록이 생기지 않는다")
    void futureVisitedOnIsRejected() throws Exception {
        create(owner, VisitLogs.body(today.plusDays(1), List.of(), "가짜 메모", 3)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].pointer").value("#/visitedOn"));

        assertThat(logs.rows(listing)).isEmpty();
    }

    @Test
    @DisplayName("007/FR-004 007/US1-6: 같은 매물에 같은 방문일로 하나 더 저장하면 409 VISIT_LOG_EXISTS이고 저장한 기록이 그대로이며, 다른 구성원은 같은 방문일로 저장할 수 있다")
    void sameVisitedOnIsRejectedForTheSamePerson() throws Exception {
        VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today, List.of(), "먼저 쓴 메모", 3));
        List<String> rows = logs.rows(listing);

        // specs/007-visit-log/contracts/openapi.yaml의 VisitLogExists 예시
        expectExactProblem(create(owner, VisitLogs.body(today, List.of(), "나중에 쓴 메모", 5)).andReturn(), 409, """
                {"type": "https://example.com/problems/visit-log-exists", "title": "같은 방문일의 내 기록이 있습니다", "status": 409,
                 "detail": "그 기록을 수정해 주세요.", "code": "VISIT_LOG_EXISTS"}""");
        assertThat(logs.rows(listing)).isEqualTo(rows);

        VisitLogs.create(mvc, member.cookie(), listing, VisitLogs.body(today, List.of(), null, null));
        assertThat(VisitLogs.list(mvc, owner.cookie(), listing)).hasSize(2);
    }

    @Test
    @DisplayName("007/FR-008 007/US1-7: 두 구성원이 저장한 기록이 두 사람의 목록에 모두 작성자 표시 이름과 함께 보이고 mine은 보는 사람의 기록에만 true이며, createdAt과 updatedAt은 저장한 시각의 +09:00 표기로 같다")
    void bothMembersSeeBothLogs() throws Exception {
        rename(owner, "하나");
        rename(member, "두리");
        String ownerSavedAt = inSeoul(clock.freezeLater(60));
        long ownerLog = VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today.minusDays(1), List.of(), null, null));
        String memberSavedAt = inSeoul(clock.freezeLater(60));
        long memberLog = VisitLogs.create(mvc, member.cookie(), listing, VisitLogs.body(today.minusDays(2), List.of(), null, null));

        for (Person viewer : List.of(owner, member)) {
            JsonNode list = VisitLogs.list(mvc, viewer.cookie(), listing);

            assertThat(VisitLogs.ids(list)).containsExactly(ownerLog, memberLog);
            assertAuthor(list.get(0), viewer == owner, "하나", ownerSavedAt);
            assertAuthor(list.get(1), viewer == member, "두리", memberSavedAt);
        }
    }

    @Test
    @DisplayName("007/FR-008 007/US1-8: 기록이 없으면 빈 배열이고, 있으면 방문일이 늦은 것부터, 같은 날은 보는 사람의 기록부터, 작성자가 비워진 같은 날 기록은 번호가 큰 것부터 보인다")
    void logsAreSorted() throws Exception {
        assertThat(VisitLogs.list(mvc, owner.cookie(), listing)).isEmpty();

        // 저장한 순서와 방문일의 순서를 섞는다
        long ownerOld = createOn(owner, 3);
        long ownerRecent = createOn(owner, 1);
        long memberRecent = createOn(member, 1);
        long ownerMiddle = createOn(owner, 2);
        long leftFirst = insertLeft(2);
        long leftSecond = insertLeft(2);

        JsonNode seenByOwner = VisitLogs.list(mvc, owner.cookie(), listing);
        assertThat(VisitLogs.ids(seenByOwner)).containsExactly(ownerRecent, memberRecent, ownerMiddle, leftSecond, leftFirst, ownerOld);
        assertThat(VisitLogs.ids(VisitLogs.list(mvc, member.cookie(), listing)))
                .containsExactly(memberRecent, ownerRecent, leftSecond, leftFirst, ownerMiddle, ownerOld);
        JsonNode left = seenByOwner.get(3);
        assertThat(left.path("authorLeft").booleanValue()).isTrue();
        assertThat(left.path("mine").booleanValue()).isFalse();
        assertThat(left.get("authorDisplayName").isNull()).isTrue();
    }

    @Test
    @DisplayName("007/FR-003 007/FR-008 007/US1-9: 메모 안의 줄바꿈은 그대로 남고 앞뒤 공백은 빠진다")
    void memoKeepsLineBreaks() throws Exception {
        VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today, List.of(), "  거실이 밝음\n주방이 좁음\n소음이 적음  ", null));

        assertThat(onlyLog(owner).path("memo").stringValue()).isEqualTo("거실이 밝음\n주방이 좁음\n소음이 적음");
    }

    @Test
    @DisplayName("007/FR-006 007/US1-10: 작성 화면을 연 뒤 다른 구성원이 그 단지를 관심 단지에서 빼도 앞서 받은 항목 번호로 저장하면 201이고 체크가 남으며 저장한 시각의 관심 단지가 다시 생긴다")
    void savingRestoresInterest() throws Exception {
        ListingWrite.read(mvc, owner.cookie(), listing);
        List<Long> ids = itemIds(VisitLogs.checklist(mvc, owner.cookie()));
        assertThat(complexes.addedAt(world.householdA(), complex)).as("빼기 전 관심 단지").hasSize(1);
        removeInterest(member);
        Instant savedAt = clock.freezeLater(60);

        VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today, List.of(ids.get(1)), null, null));

        assertThat(complexes.addedAt(world.householdA(), complex)).containsExactly(savedAt);
        assertThat(checks(onlyLog(owner))).hasSize(10).startsWith("채광=false", "통풍=true", "소음=false");
    }

    @Test
    @DisplayName("007/FR-006: 뺀 단지의 매물에서 체크 결과의 저장이 실패하면 기록과 관심 단지 행이 모두 없고, 실패 원인을 없애면 같은 본문이 201이고 둘 다 생긴다")
    void checkFailureLeavesNothing() throws Exception {
        removeInterest(owner);
        String body = VisitLogs.body(today, List.of(), "가짜 메모", 3);
        jdbc.sql("create function test_block_check_insert() returns trigger language plpgsql as $$ begin raise exception '"
                + CHECK_FAILURE + "'; end $$").update();
        jdbc.sql("create trigger test_block_check_insert before insert on visit_log_check for each row"
                + " execute function test_block_check_insert()").update();

        assertThatThrownBy(() -> create(owner, body)).hasStackTraceContaining(CHECK_FAILURE);

        assertThat(logs.rows(listing)).isEmpty();
        assertThat(complexes.addedAt(world.householdA(), complex)).isEmpty();

        allowCheckInsert();
        VisitLogs.create(mvc, owner.cookie(), listing, body);
        assertThat(logs.rows(listing)).as("기록 하나와 체크 결과 열").hasSize(11);
        assertThat(complexes.addedAt(world.householdA(), complex)).hasSize(1);
    }

    @Test
    @DisplayName("007/FR-008: 표시 이름이 없는 구성원의 기록은 authorDisplayName이 null이고 authorLeft는 false다")
    void memberWithoutNameHasNotLeft() throws Exception {
        rename(member, null);
        createOn(member, 0);

        JsonNode log = onlyLog(owner);
        assertThat(log.get("authorDisplayName").isNull()).isTrue();
        assertThat(log.path("authorLeft").booleanValue()).isFalse();
    }

    @Test
    @DisplayName("007/FR-003: 방문 일시가 앞으로이고 상태가 계약인 매물에도 오늘 방문한 기록을 저장할 수 있다")
    void futureVisitAndContractedListingAcceptsLog() throws Exception {
        assertThat(jdbc.sql("update listing set visit_at = :at, status = '계약' where id = :id")
                .param("at", Timestamp.from(clock.instant().plus(Duration.ofDays(7)))).param("id", listing).update()).isOne();

        long id = createOn(owner, 0);

        assertThat(onlyLog(owner).path("visitLogId").longValue()).isEqualTo(id);
    }

    @Test
    @DisplayName("007/FR-005 007/FR-009 007/SC-004 007/US2-2: 기록을 저장한 뒤 가구의 체크리스트에서 소음을 지우고 층간 소음을 더해도, 그 기록을 수정하면 저장할 때의 항목 이름과 순서가 그대로이고 체크 여부만 보낸 대로 바뀐다")
    void updateKeepsStoredItems() throws Exception {
        List<Long> ids = itemIds(VisitLogs.checklist(mvc, owner.cookie()));
        long id = VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today, List.of(ids.get(0), ids.get(5)), null, null));
        logs.deleteItem(ids.get(2));
        logs.addItem(world.householdA(), "층간 소음", 3);
        assertThat(labels(VisitLogs.checklist(mvc, owner.cookie()))).as("전제: 체크리스트가 바뀌었다").contains("층간 소음").doesNotContain("소음");

        // 보낸 이름의 순서는 저장된 순서와 다르다
        update(owner, id, VisitLogs.updateBody(today, List.of("동 위치", "소음", "채광"), null, null)).andExpect(status().isNoContent());

        assertThat(checks(onlyLog(owner))).containsExactly("채광=true", "통풍=false", "소음=true", "누수와 결로=false", "수압과 배수=false",
                "주차=false", "엘리베이터=false", "조망과 향=false", "동 위치=true", "주변 환경=false");
    }

    @Test
    @DisplayName("007/FR-009 007/US2-3: 시각을 옮겨 방문일을 바꾸고 메모와 점수를 비워 수정하면 그 값과 updatedAt만 바뀌고 createdAt, 작성자, 항목은 그대로다")
    void updateChangesValuesAndUpdatedAt() throws Exception {
        rename(owner, "하나");
        String savedAt = inSeoul(clock.freezeLater(60));
        List<Long> ids = itemIds(VisitLogs.checklist(mvc, owner.cookie()));
        long id = VisitLogs.create(mvc, owner.cookie(), listing, VisitLogs.body(today.minusDays(1), List.of(ids.get(0)), "처음 메모", 4));
        JsonNode saved = onlyLog(owner);
        assertAuthor(saved, true, "하나", savedAt);
        String updatedAt = inSeoul(clock.freezeLater(3600));

        update(owner, id, VisitLogs.updateBody(today.minusDays(2), List.of("채광"), null, null)).andExpect(status().isNoContent());

        JsonNode log = onlyLog(owner);
        assertThat(log.path("visitLogId").longValue()).isEqualTo(id);
        assertThat(log.path("visitedOn").stringValue()).isEqualTo(today.minusDays(2).toString());
        assertThat(log.get("memo").isNull()).isTrue();
        assertThat(log.get("score").isNull()).isTrue();
        assertThat(log.path("updatedAt").stringValue()).isEqualTo(updatedAt).isNotEqualTo(savedAt);
        assertThat(log.path("createdAt").stringValue()).isEqualTo(savedAt);
        assertThat(log.path("mine").booleanValue()).isTrue();
        assertThat(log.path("authorDisplayName").stringValue()).isEqualTo("하나");
        assertThat(checks(log)).isEqualTo(checks(saved));
    }

    @Test
    @DisplayName("007/FR-009: 같은 기록을 이어서 두 번 수정하면 두 번 모두 204이고 나중에 보낸 방문일, 체크, 메모, 점수가 남는다")
    void laterUpdateWins() throws Exception {
        long id = createOn(owner, 0);

        update(owner, id, VisitLogs.updateBody(today.minusDays(1), List.of("채광"), "먼저 고친 메모", 2)).andExpect(status().isNoContent());
        update(owner, id, VisitLogs.updateBody(today.minusDays(2), List.of("통풍"), "나중에 고친 메모", 5)).andExpect(status().isNoContent());

        JsonNode log = onlyLog(owner);
        assertThat(log.path("visitedOn").stringValue()).isEqualTo(today.minusDays(2).toString());
        assertThat(log.path("memo").stringValue()).isEqualTo("나중에 고친 메모");
        assertThat(log.path("score").intValue()).isEqualTo(5);
        assertThat(checks(log)).startsWith("채광=false", "통풍=true", "소음=false");
    }

    @Test
    @DisplayName("007/FR-004 007/US2-4: 방문일을 같은 매물의 다른 내 기록과 같은 날로 바꾸면 409 VISIT_LOG_EXISTS이고 두 기록이 그대로이며, 방문일을 바꾸지 않은 수정은 204다")
    void updateToTheDayOfAnotherOwnLogIsRejected() throws Exception {
        createOn(owner, 1);
        long id = createOn(owner, 2);
        List<String> rows = logs.rows(listing);

        update(owner, id, VisitLogs.updateBody(today.minusDays(1), List.of(), "고친 메모", 5)).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("VISIT_LOG_EXISTS"));
        assertThat(logs.rows(listing)).isEqualTo(rows);

        update(owner, id, VisitLogs.updateBody(today.minusDays(2), List.of(), "고친 메모", 5)).andExpect(status().isNoContent());
    }

    @Test
    @DisplayName("007/FR-004 007/FR-009 007/US2-4: 같은 매물의 다른 구성원의 기록과 다른 매물의 내 기록이 있는 날로 방문일을 바꾸면 204이고, 그 두 기록과 같은 매물의 다른 내 기록, 그 체크 결과가 그대로다")
    void updateOnlyTouchesItsOwnLog() throws Exception {
        long second = ListingWrite.register(mvc, owner.cookie(), complex, "예시동 234-5");
        long id = createOn(owner, 0);
        createOn(owner, 1);
        createOn(member, 3);
        VisitLogs.create(mvc, owner.cookie(), second, VisitLogs.body(today.minusDays(3), List.of(), null, null));
        List<String> others = rowsExcept(id);
        List<String> secondRows = logs.rows(second);
        assertThat(others).as("다른 기록 둘과 체크 결과 스무 개").hasSize(22);
        assertThat(secondRows).hasSize(11);

        update(owner, id, VisitLogs.updateBody(today.minusDays(3), List.of("채광"), "고친 메모", 5)).andExpect(status().isNoContent());

        assertThat(rowsExcept(id)).isEqualTo(others);
        assertThat(logs.rows(second)).isEqualTo(secondRows);
    }

    @Test
    @DisplayName("007/FR-010 007/US2-5: 내 기록을 삭제하면 204이고 그 기록과 체크 결과만 없어지며, 같은 매물의 내 다른 기록과 다른 구성원의 기록, 다른 매물의 기록, 매물과 호가가 그대로다")
    void deleteRemovesOnlyThatLog() throws Exception {
        long second = ListingWrite.register(mvc, owner.cookie(), complex, "예시동 234-5");
        long id = createOn(owner, 0);
        createOn(owner, 1);
        createOn(member, 0);
        VisitLogs.create(mvc, owner.cookie(), second, VisitLogs.body(today, List.of(), null, null));
        List<String> others = rowsExcept(id);
        List<String> secondRows = logs.rows(second);
        List<String> listings = ListingWrite.rows(jdbc);
        assertThat(logs.rows(listing)).as("기록 셋과 체크 결과 서른 개").hasSize(33);
        assertThat(others).hasSize(22);
        assertThat(secondRows).hasSize(11);
        assertThat(listings).as("매물 둘과 호가 둘").hasSize(4);

        remove(owner, id).andExpect(status().isNoContent());

        assertThat(logs.rows(listing)).isEqualTo(others);
        assertThat(logs.rows(second)).isEqualTo(secondRows);
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(listings);
    }

    @Test
    @DisplayName("007/FR-012 007/US2-8: 이미 삭제한 내 기록의 수정과 삭제는 404 NOT_FOUND다")
    void deletedLogIsNotFound() throws Exception {
        long id = createOn(owner, 0);
        remove(owner, id).andExpect(status().isNoContent());

        update(owner, id, VisitLogs.updateBody(today, List.of(), null, null)).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("NOT_FOUND"));
        remove(owner, id).andExpect(status().isNotFound()).andExpect(jsonPath("$.code").value("NOT_FOUND"));
    }

    private ResultActions update(Person person, long visitLogId, String body) throws Exception {
        return mvc.perform(VisitLogs.updateRequest(String.valueOf(visitLogId), body).cookie(person.cookie()));
    }

    private ResultActions remove(Person person, long visitLogId) throws Exception {
        return mvc.perform(VisitLogs.deleteRequest(String.valueOf(visitLogId)).cookie(person.cookie()));
    }

    /** 이 매물의 기록 행과 체크 결과 행 가운데 이 기록의 것을 뺀 나머지. 두 행 모두 기록 번호로 시작한다. */
    private List<String> rowsExcept(long visitLogId) {
        return logs.rows(listing).stream().filter(row -> !row.startsWith(visitLogId + "|")).toList();
    }

    private ResultActions create(Person person, String body) throws Exception {
        return mvc.perform(VisitLogs.createRequest(String.valueOf(listing), body).cookie(person.cookie()));
    }

    /** 오늘에서 daysAgo일 전에 방문한 기록을 저장하고 번호를 준다. */
    private long createOn(Person person, int daysAgo) throws Exception {
        return VisitLogs.create(mvc, person.cookie(), listing, VisitLogs.body(today.minusDays(daysAgo), List.of(), null, null));
    }

    /** 작성자가 비워진 기록. */
    private long insertLeft(int daysAgo) {
        return logs.insert(listing, null, today.minusDays(daysAgo), null, null, new LinkedHashMap<>(), clock.instant());
    }

    private void removeInterest(Person person) throws Exception {
        mvc.perform(write(delete("/api/v1/household/interest-complexes/" + complex), person)).andExpect(status().isNoContent());
        assertThat(complexes.addedAt(world.householdA(), complex)).as("관심 단지에서 빠졌다").isEmpty();
    }

    private void rename(Person person, String name) {
        assertThat(jdbc.sql("update \"user\" set display_name = :n where id = :u").param("n", name).param("u", person.userId()).update())
                .isOne();
    }

    private JsonNode onlyLog(Person viewer) throws Exception {
        JsonNode list = VisitLogs.list(mvc, viewer.cookie(), listing);
        assertThat(list).hasSize(1);
        return list.get(0);
    }

    private static void assertAuthor(JsonNode log, boolean mine, String name, String savedAt) {
        assertThat(log.path("mine").booleanValue()).as("%s의 기록의 mine", name).isEqualTo(mine);
        assertThat(log.path("authorLeft").booleanValue()).isFalse();
        assertThat(log.path("authorDisplayName").stringValue()).isEqualTo(name);
        assertThat(log.path("createdAt").stringValue()).isEqualTo(savedAt).endsWith("+09:00");
        assertThat(log.path("updatedAt").stringValue()).isEqualTo(savedAt);
    }

    private static String inSeoul(Instant at) {
        return DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(at.atZone(ZoneId.of("Asia/Seoul")));
    }

    private static List<String> checks(JsonNode log) {
        List<String> checks = new ArrayList<>();
        log.path("checks").forEach(check -> checks.add(check.path("label").stringValue() + "=" + check.path("checked").booleanValue()));
        return checks;
    }

    private static List<Long> itemIds(JsonNode checklist) {
        List<Long> ids = new ArrayList<>();
        checklist.path("items").forEach(item -> ids.add(item.path("checklistItemId").longValue()));
        return ids;
    }

    private static List<String> labels(JsonNode checklist) {
        List<String> labels = new ArrayList<>();
        checklist.path("items").forEach(item -> labels.add(item.path("label").stringValue()));
        return labels;
    }
}
