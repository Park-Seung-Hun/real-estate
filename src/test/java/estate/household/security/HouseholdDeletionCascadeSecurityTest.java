package estate.household.security;

import static estate.household.security.AccessInterceptorSecurityTest.ORIGIN;
import static estate.household.security.AccessInterceptorSecurityTest.https;
import static estate.household.security.ResponseOrderSecurityTest.NOT_FOUND;
import static estate.household.security.ResponseOrderSecurityTest.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import estate.common.crypto.ColumnCipher;
import estate.support.Complexes;
import estate.support.FakePhotoStore;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.SessionRows;
import estate.support.VisitLogs;
import estate.support.VisitPhotos;
import estate.support.VisitPhotos.Photo;
import estate.support.VisitPhotos.StoreTrouble;

/**
 * T052 B5(US3 몫): 구성원 제거와 가구 나가기는 그 사람의 household_member 행 하나만 삭제하고 사용자 행, 세션 행, 초대 행, 가구 행,
 * 다른 구성원의 멤버십은 그대로 둔다(US3-2, US3-6, FR-017, FR-018, data-model.md 삭제와 보존).
 * 가구 A에는 member를 들인 수락 초대(API)와, 구성원이 둘이면서 대기 중인 초대(API로 만들 수 없어 SQL)가 있고, 가구 B에는 대기 초대(API)가 있다.
 * 007 B6(가구 삭제 몫): 가구 삭제는 그 가구의 임장 기록, 체크 결과, 체크리스트 항목도 삭제하고 다른 가구의 것은 그대로 둔다(007 FR-021, US4-9). 기록은 SQL로 넣는다.
 * 007 B6(구성원 몫): 제거와 나가기는 그 사람이 이 가구에 작성한 기록의 작성자만 비우고 기록은 남긴다(007 FR-019, US4-6).
 * 008 B6(가구 삭제 몫): 가구 삭제는 그 가구의 사진 행과 파일도 모두 삭제하고 다른 가구의 것은 그대로 둔다(008 FR-015, US3-3). 사진은 VisitPhotos로 바로 넣는다.
 * 011 B6(가구 삭제 몫): 축소본이 있는 사진은 축소본 파일도 함께 없어지거나 함께 남는다(011 FR-015).
 * 가구 삭제가 롤백되면 사진 행과 파일이 그대로이고, 저장소나 짝 표식 때문에 파일을 삭제하지 못해도 가구 삭제는 성공하며 파일만 남는다(008 US3-4, US3-5, FR-024).
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class HouseholdDeletionCascadeSecurityTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    FakePhotoStore store;
    @Autowired
    ColumnCipher cipher;

    World world;

    @BeforeEach
    void setUp() throws Exception {
        Households households = new Households(mvc, jdbc, sessions);
        world = households.world();
        households.invite(world.ownerB(), 3);
        Instant now = Instant.now();
        households.insertInvitation(world.householdA(), world.ownerA().userId(), "대기", now, now.plus(Duration.ofDays(3)));
        assertThat(jdbc.sql("select status from invitation order by id").query(String.class).list())
                .as("가구 A의 수락, 가구 B의 대기, 가구 A의 대기").containsExactly("수락", "대기", "대기");
    }

    @Test
    @DisplayName("T052 B5 US3-2 FR-017: owner가 member를 제거하면 그 member의 멤버십 행 하나만 없어지고 사용자, 세션, 초대(상태 포함), 가구, 다른 멤버십 행이 그대로다")
    void removeDeletesOnlyThatMembership() throws Exception {
        Snapshot before = snapshot();

        mvc.perform(https(delete("/api/v1/household/members/" + world.memberA().userId())).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(world.ownerA().cookie())).andExpect(status().isNoContent());

        assertOnlyMembershipDeleted(before, world.memberA());
    }

    @Test
    @DisplayName("T052 B5 US3-6 FR-018: member가 가구를 나가면 자기 멤버십 행 하나만 없어지고 사용자, 세션, 초대(상태 포함), 가구, 다른 멤버십 행이 그대로다")
    void leaveDeletesOnlyThatMembership() throws Exception {
        Snapshot before = snapshot();

        mvc.perform(https(delete("/api/v1/household/membership")).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(world.memberA().cookie())).andExpect(status().isNoContent());

        assertOnlyMembershipDeleted(before, world.memberA());
    }

    @Test
    @DisplayName("T064 B5 US4-4 FR-020: 가구 A를 삭제하면 그 가구의 초대(수락, 취소, 대기 모두), 멤버십, 가구 행만 없어지고 사용자, 세션, 가구 B의 행이 그대로다")
    void deleteRemovesOnlyThatHousehold() throws Exception {
        prepareAllInvitationStates();
        Snapshot before = snapshot();
        String a = Long.toString(world.householdA());
        assertThat(before.invitations()).as("가구 A에 수락, 취소, 대기 초대가 있었다")
                .filteredOn(row -> row.get("household_id").toString().equals(a))
                .extracting(row -> row.get("status")).containsExactlyInAnyOrder("수락", "취소", "대기");
        assertThat(before.members()).as("가구 A에 owner와 member의 멤버십이 있었다")
                .filteredOn(row -> row.get("household_id").toString().equals(a)).hasSize(2);

        deleteHousehold(world.ownerA()).andExpect(status().isNoContent());

        Snapshot after = snapshot();
        assertThat(after.invitations()).as("가구 A의 초대만 없어지고 가구 B의 초대는 상태까지 그대로")
                .isEqualTo(before.invitations().stream().filter(row -> !row.get("household_id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.members()).as("가구 A의 멤버십만 없어지고 가구 B의 멤버십은 그대로")
                .isEqualTo(before.members().stream().filter(row -> !row.get("household_id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.households()).as("가구 A의 행만 없어진다")
                .isEqualTo(before.households().stream().filter(row -> !row.get("id").toString().equals(a)).toList())
                .isNotEmpty();
        assertThat(after.users()).as("사용자 행(가구 A의 owner와 member 포함)이 그대로").isEqualTo(before.users());
        assertThat(after.sessions()).as("세션 행이 그대로").isEqualTo(before.sessions());
        for (Person person : List.of(world.ownerA(), world.memberA())) {
            assertThat(after.sessions()).as("가구 A 구성원이었던 사람의 세션 행이 있다")
                    .anyMatch(row -> Long.toString(person.userId()).equals(row.get("principal_name")));
        }
    }

    @Test
    @DisplayName("T064 B5 US4-5: 삭제 전 409 HOUSEHOLD_FULL이던 대기 링크의 초대 확인과 수락이 가구 삭제 뒤 404 NOT_FOUND이고 멤버십과 다른 행이 생기거나 바뀌지 않는다")
    void deletedHouseholdLinkIsNotFound() throws Exception {
        String body = "{\"token\": \"" + prepareAllInvitationStates() + "\"}";
        Person loner = world.loner();
        // 짝: 삭제 전에는 같은 링크가 있는 초대다. 가구 A는 구성원이 둘이라 확인이 409 HOUSEHOLD_FULL이다(FR-009, 확인은 상태를 바꾸지 않는다)
        tokenRequest(loner, "/api/v1/invitations/preview", body).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("HOUSEHOLD_FULL"));

        deleteHousehold(world.ownerA()).andExpect(status().isNoContent());
        Snapshot before = snapshot();

        expectExactProblem(tokenRequest(loner, "/api/v1/invitations/preview", body), 404, NOT_FOUND);
        expectExactProblem(tokenRequest(loner, "/api/v1/invitations/accept", body), 404, NOT_FOUND);

        assertThat(snapshot()).isEqualTo(before);
        assertThat(before.members()).noneMatch(row -> row.get("user_id").toString().equals(Long.toString(loner.userId())));
    }

    @Test
    @DisplayName("T064 B5 R10: 가구 삭제는 그 가구의 초대를 멤버십보다 먼저 지운다(테스트 동안만 둔 트리거가, 초대가 남은 가구의 멤버십 삭제를 실패시킨다)")
    void deleteRemovesInvitationsBeforeMemberships() throws Exception {
        assertThat(jdbc.sql("select count(*) from invitation where household_id = :h").param("h", world.householdA()).query(Long.class).single())
                .as("가구 A에 초대가 있어야 순서가 결과로 드러난다").isPositive();
        // 두 테이블 사이에 외래 키가 없어 한 트랜잭션 안의 삭제 순서는 결과 상태로 보이지 않는다. 트리거로 순서를 결과로 드러낸다(리뷰 기준)
        jdbc.sql("""
                create or replace function test_member_delete_guard() returns trigger language plpgsql as $$
                begin
                    if exists (select 1 from invitation where household_id = old.household_id) then
                        raise exception 'invitation remains for household %', old.household_id;
                    end if;
                    return old;
                end $$""").update();
        try {
            jdbc.sql("create trigger test_member_delete_guard before delete on household_member for each row "
                    + "execute function test_member_delete_guard()").update();
            // 대조: 초대가 남은 가구의 멤버십 삭제를 트리거가 실제로 막는다(실패한 문장은 행을 바꾸지 않는다)
            assertThatThrownBy(() -> jdbc.sql("delete from household_member where household_id = :h").param("h", world.householdA()).update())
                    .hasMessageContaining("invitation remains");

            deleteHousehold(world.ownerA()).andExpect(status().isNoContent());
        } finally {
            jdbc.sql("drop trigger if exists test_member_delete_guard on household_member").update();
            jdbc.sql("drop function if exists test_member_delete_guard()").update();
        }
        assertThat(jdbc.sql("select count(*) from household where id = :h").param("h", world.householdA()).query(Long.class).single()).isZero();
    }

    @Test
    @DisplayName("007/FR-021 007/US4-9: 가구 A를 삭제하면 두 구성원의 기록, 작성자가 비워진 기록, 뺀 단지의 기록과 그 체크 결과, 체크리스트 항목이 모두 없어지고 가구 B의 것은 행 전체가 그대로다")
    void deleteRemovesVisitLogsAndChecklist() throws Exception {
        Complexes complexes = new Complexes(jdbc);
        long kept = complexes.complex("예시마을 1단지");
        long removed = complexes.complex("예시마을 2단지");
        long listingA = ListingWrite.register(mvc, world.ownerA().cookie(), kept, "예시동 1-1");
        long removedListingA = ListingWrite.register(mvc, world.memberA().cookie(), removed, "예시동 2-2");
        long listingB = ListingWrite.register(mvc, world.ownerB().cookie(), kept, "예시동 3-3");
        mvc.perform(https(delete("/api/v1/household/interest-complexes/" + removed)).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(world.ownerA().cookie())).andExpect(status().isNoContent());
        assertThat(complexes.addedAt(world.householdA(), kept)).as("관심 단지에 남은 단지").hasSize(1);
        assertThat(complexes.addedAt(world.householdA(), removed)).as("관심 단지에서 뺀 단지").isEmpty();

        VisitLogs visitLogs = new VisitLogs(jdbc);
        LinkedHashMap<String, Boolean> checks = new LinkedHashMap<>();
        checks.put("채광", true);
        checks.put("소음", false);
        LocalDate visitedOn = LocalDate.of(2026, 10, 18);
        Instant at = Instant.parse("2026-10-19T00:30:00.123456Z");
        List<Long> logsA = List.of(
                visitLogs.insert(listingA, world.ownerA().userId(), visitedOn, 4, "가짜 메모 하나", checks, at),
                visitLogs.insert(listingA, world.memberA().userId(), visitedOn, null, null, checks, at),
                visitLogs.insert(listingA, null, visitedOn, 2, "가짜 메모 둘", checks, at),
                visitLogs.insert(removedListingA, world.ownerA().userId(), visitedOn, 5, "가짜 메모 셋", checks, at));
        long logB = visitLogs.insert(listingB, world.ownerB().userId(), visitedOn, 3, "가짜 메모 넷", checks, at);

        Snapshot before = snapshot();
        assertThat(before.visitLogs()).extracting(row -> row.get("id"))
                .containsExactly(logsA.get(0), logsA.get(1), logsA.get(2), logsA.get(3), logB);
        assertThat(before.visitLogChecks()).as("기록마다 체크 결과 둘").hasSize(10);
        assertThat(rowsOf(before.visitLogChecks(), "visit_log_id", logB)).hasSize(2);
        assertThat(rowsOf(before.checklistItems(), "household_id", world.householdA())).as("가구 A의 기본 항목").hasSize(10);
        assertThat(rowsOf(before.checklistItems(), "household_id", world.householdB())).as("가구 B의 기본 항목").hasSize(10);

        deleteHousehold(world.ownerA()).andExpect(status().isNoContent());

        Snapshot after = snapshot();
        assertThat(after.households()).extracting(row -> row.get("id")).containsExactly(world.householdB());
        assertThat(after.visitLogs()).as("가구 B의 기록만 그대로 남는다")
                .isEqualTo(rowsOf(before.visitLogs(), "id", logB));
        assertThat(after.visitLogChecks()).as("가구 B의 체크 결과만 그대로 남는다")
                .isEqualTo(rowsOf(before.visitLogChecks(), "visit_log_id", logB));
        assertThat(after.checklistItems()).as("가구 B의 항목만 그대로 남는다")
                .isEqualTo(rowsOf(before.checklistItems(), "household_id", world.householdB()));
    }

    @Test
    @DisplayName("008/FR-015 008/US3-3 011/US3-9 011/FR-015 011/SC-007: 두 구성원의 기록, 작성자가 비워진 기록, 뺀 단지의 기록에 사진이 있는 가구 A를 삭제하면 204이고 A의 사진 행과 파일이 모두 없어지며 가구 B의 사진 행과 파일은 그대로다")
    void deleteRemovesPhotos() throws Exception {
        Complexes complexes = new Complexes(jdbc);
        long kept = complexes.complex("예시마을 1단지");
        long removed = complexes.complex("예시마을 2단지");
        long listingA = ListingWrite.register(mvc, world.ownerA().cookie(), kept, "예시동 1-1");
        long removedListingA = ListingWrite.register(mvc, world.memberA().cookie(), removed, "예시동 2-2");
        long listingB = ListingWrite.register(mvc, world.ownerB().cookie(), kept, "예시동 3-3");
        Complexes.removeInterest(mvc, world.ownerA(), removed);
        assertThat(complexes.addedAt(world.householdA(), removed)).as("관심 단지에서 뺀 단지").isEmpty();

        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        long ownerLog = visitLog(listingA, world.ownerA().userId());
        List<Photo> photosA = List.of(
                photos.insertWithThumbnail(ownerLog),
                photos.insert(ownerLog),
                photos.insertWithThumbnail(visitLog(listingA, world.memberA().userId())),
                photos.insert(visitLog(listingA, null)),
                photos.insert(visitLog(removedListingA, world.ownerA().userId())));
        long logB = visitLog(listingB, world.ownerB().userId());
        List<Photo> photosB = List.of(photos.insertWithThumbnail(logB), photos.insert(logB));

        List<Map<String, Object>> before = photos.expectExactly(Stream.concat(photosA.stream(), photosB.stream()).toList());

        deleteHousehold(world.ownerA()).andExpect(status().isNoContent());

        photos.expectOnly(before, photosB);
    }

    @Test
    @DisplayName("008/FR-015 008/US3-4 011/US3-9 011/FR-015: 가구 행의 삭제가 실패해 가구 삭제가 롤백되면 기록 행과 사진 행과 파일이 그대로이고 저장소에 삭제를 요청하지 않는다")
    void rolledBackDeletionKeepsPhotos() throws Exception {
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = photosOfTwoMembers(photos);

        photos.expectRolledBack(mvc, "household", householdDeletion(world.ownerA()), saved);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource(StoreTrouble.class)
    @DisplayName("008/FR-015 008/FR-019 008/FR-024 008/SC-007 008/US3-5 011/US3-9 011/FR-015: 파일 삭제나 저장소의 모든 호출이 실패하거나, 표식이 다른 fingerprint거나 없거나 읽히지 않아도 두 구성원의 기록에 사진 세 장인 가구의 삭제는 204이고 사진 행이 없으며, 파일과 표식은 그대로이고 로그에 파일 3개를 삭제하지 못했다는 경고가 있고 오브젝트 키가 없다. 짝을 확인하지 못하면 저장소에 삭제를 요청하지 않는다")
    void deletionSucceedsWithoutFileDeletion(StoreTrouble trouble, CapturedOutput output) throws Exception {
        VisitPhotos photos = new VisitPhotos(jdbc, store, cipher);
        List<Photo> saved = photosOfTwoMembers(photos);

        photos.expectFilesKept(mvc, trouble, householdDeletion(world.ownerA()), saved, output);
    }

    /** 가구 A의 매물 하나에 ownerA의 기록(사진 두 장, 하나는 축소본이 있음)과 memberA의 기록(사진 한 장)을 만든다. */
    private List<Photo> photosOfTwoMembers(VisitPhotos photos) throws Exception {
        long listing = ListingWrite.register(mvc, world.ownerA().cookie(), new Complexes(jdbc).complex("예시마을 1단지"), "예시동 1-1");
        long ownerLog = visitLog(listing, world.ownerA().userId());
        long memberLog = visitLog(listing, world.memberA().userId());
        return List.of(photos.insertWithThumbnail(ownerLog), photos.insert(ownerLog), photos.insert(memberLog));
    }

    /** 체크 결과 하나가 있는 기록을 SQL로 넣는다. authorId가 null이면 작성자가 비워진 기록이다. */
    private long visitLog(long listingId, Long authorId) {
        return new VisitLogs(jdbc).insert(listingId, authorId, LocalDate.of(2026, 10, 18), null, null,
                new LinkedHashMap<>(Map.of("채광", true)), Instant.parse("2026-10-19T00:30:00Z"));
    }

    @Test
    @DisplayName("007/FR-019 007/US4-6: owner가 member를 제거하면 그 member가 이 가구에 작성한 기록에서 작성자만 비고 updated_at을 포함한 나머지 열과 체크 결과, 다른 구성원의 기록, 그 사람이 다른 가구에 작성한 기록이 그대로다")
    void removeClearsOnlyThatAuthor() throws Exception {
        expectOnlyAuthorCleared(https(delete("/api/v1/household/members/" + world.memberA().userId())).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(world.ownerA().cookie()));
    }

    @Test
    @DisplayName("007/FR-019 007/US4-6: member가 가구를 나가면 그 member가 이 가구에 작성한 기록에서 작성자만 비고 updated_at을 포함한 나머지 열과 체크 결과, 다른 구성원의 기록, 그 사람이 다른 가구에 작성한 기록이 그대로다")
    void leaveClearsOnlyThatAuthor() throws Exception {
        expectOnlyAuthorCleared(https(delete("/api/v1/household/membership")).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(world.memberA().cookie()));
    }

    /** memberA가 가구 A를 떠나는 요청(204) 전후로 모든 기록과 체크 결과의 행 전체를 비교한다. 가구 A에 memberA가 작성한 기록 둘의 author_id만 달라진다. */
    private void expectOnlyAuthorCleared(MockHttpServletRequestBuilder departure) throws Exception {
        long complex = new Complexes(jdbc).complex("예시마을 1단지");
        long listing = ListingWrite.register(mvc, world.ownerA().cookie(), complex, "예시동 1-1");
        long secondListing = ListingWrite.register(mvc, world.ownerA().cookie(), complex, "예시동 2-2");
        long listingB = ListingWrite.register(mvc, world.ownerB().cookie(), complex, "예시동 3-3");
        VisitLogs visitLogs = new VisitLogs(jdbc);
        LinkedHashMap<String, Boolean> checks = new LinkedHashMap<>();
        checks.put("채광", true);
        checks.put("소음", false);
        LocalDate visitedOn = LocalDate.of(2026, 10, 18);
        Instant at = Instant.parse("2026-10-19T00:30:00.123456Z");
        long member = world.memberA().userId();
        List<Long> cleared = List.of(
                visitLogs.insert(listing, member, visitedOn, 4, "가짜 메모 하나", checks, at),
                visitLogs.insert(secondListing, member, visitedOn, null, null, checks, at));
        visitLogs.insert(listing, world.ownerA().userId(), visitedOn, 2, "가짜 메모 둘", checks, at);
        long logInB = visitLogs.insert(listingB, member, visitedOn, 3, "가짜 메모 셋", checks, at);
        visitLogs.insert(listingB, world.ownerB().userId(), visitedOn, 5, "가짜 메모 넷", checks, at);
        // 작성자를 비우며 updated_at을 바꾸거나 created_at으로 되돌리는 구현이 드러나게 두 시각을 다르게 둔다
        jdbc.sql("update visit_log set updated_at = created_at + interval '1 day'").update();

        Snapshot before = snapshot();
        assertThat(before.visitLogs()).hasSize(5);
        assertThat(rowsOf(before.visitLogs(), "author_id", member)).as("대상의 기록에 작성자가 있었다").extracting(row -> row.get("id"))
                .containsExactly(cleared.get(0), cleared.get(1), logInB);
        assertThat(before.visitLogChecks()).as("기록마다 체크 결과 둘").hasSize(10);

        mvc.perform(departure).andExpect(status().isNoContent());

        List<Map<String, Object>> expected = before.visitLogs().stream().map(row -> {
            Map<String, Object> copy = new LinkedHashMap<>(row);
            if (cleared.contains(row.get("id"))) {
                copy.put("author_id", null);
            }
            return copy;
        }).toList();
        Snapshot after = snapshot();
        assertThat(after.visitLogs()).as("이 가구에 작성한 기록의 작성자만 빈다").isEqualTo(expected);
        assertThat(after.visitLogChecks()).as("체크 결과가 그대로").isEqualTo(before.visitLogChecks());
    }

    private static List<Map<String, Object>> rowsOf(List<Map<String, Object>> rows, String column, long id) {
        return rows.stream().filter(row -> row.get(column).equals(id)).toList();
    }

    /**
     * 가구 A에 취소 초대를 더한다: setUp의 대기 초대를 owner가 API로 취소하고, 구성원이 둘이면서 대기 중인 초대는 API로 만들 수 없어 SQL로 다시 넣는다.
     * 가구 A의 초대는 수락, 취소, 대기가 되고 새 대기 초대의 토큰 원문을 준다.
     */
    private String prepareAllInvitationStates() throws Exception {
        long pending = jdbc.sql("select id from invitation where household_id = :h and status = '대기'").param("h", world.householdA())
                .query(Long.class).single();
        mvc.perform(https(delete("/api/v1/household/invitations/" + pending)).header(HttpHeaders.ORIGIN, ORIGIN)
                .cookie(world.ownerA().cookie())).andExpect(status().isNoContent());
        Instant now = Instant.now();
        return new Households(mvc, jdbc, sessions)
                .insertInvitation(world.householdA(), world.ownerA().userId(), "대기", now, now.plus(Duration.ofDays(3))).token();
    }

    private ResultActions deleteHousehold(Person person) throws Exception {
        return mvc.perform(householdDeletion(person));
    }

    private static MockHttpServletRequestBuilder householdDeletion(Person person) {
        return https(delete("/api/v1/household")).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie());
    }

    private ResultActions tokenRequest(Person person, String path, String body) throws Exception {
        return mvc.perform(https(post(path)).header(HttpHeaders.ORIGIN, ORIGIN).cookie(person.cookie())
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private record Snapshot(List<Map<String, Object>> users, List<Map<String, Object>> sessions, List<Map<String, Object>> invitations,
                            List<Map<String, Object>> households, List<Map<String, Object>> members,
                            List<Map<String, Object>> checklistItems, List<Map<String, Object>> visitLogs,
                            List<Map<String, Object>> visitLogChecks) {
    }

    private void assertOnlyMembershipDeleted(Snapshot before, Person target) {
        Snapshot after = snapshot();
        String id = Long.toString(target.userId());
        assertThat(before.members()).as("대상의 멤버십 행이 처음에 있었다")
                .anyMatch(row -> row.get("user_id").toString().equals(id));
        assertThat(after.members()).as("대상의 멤버십 행만 없어지고 다른 구성원의 멤버십은 역할과 들어온 시각까지 그대로")
                .isEqualTo(before.members().stream().filter(row -> !row.get("user_id").toString().equals(id)).toList());
        assertThat(after.users()).as("사용자 행(대상 포함)이 그대로").isEqualTo(before.users());
        assertThat(after.sessions()).as("세션 행(대상 포함)이 그대로").isEqualTo(before.sessions());
        assertThat(after.sessions()).as("대상의 세션 행이 있다").anyMatch(row -> id.equals(row.get("principal_name")));
        assertThat(after.invitations()).as("초대 행과 상태가 그대로").isEqualTo(before.invitations());
        assertThat(after.households()).as("가구 행이 그대로").isEqualTo(before.households());
        assertThat(after.checklistItems()).as("체크리스트 항목 행이 그대로").isEqualTo(before.checklistItems());
        assertThat(after.visitLogs()).as("임장 기록 행이 그대로").isEqualTo(before.visitLogs());
        assertThat(after.visitLogChecks()).as("체크 결과 행이 그대로").isEqualTo(before.visitLogChecks());
    }

    private Snapshot snapshot() {
        List<Long> people = List.of(world.ownerA().userId(), world.memberA().userId(), world.ownerB().userId(), world.loner().userId());
        return new Snapshot(
                jdbc.sql("""
                        select id, provider, provider_subject, encode(login_email, 'hex') as login_email, email_verified, display_name
                        from "user" where id in (:ids) order by id""").param("ids", people).query().listOfRows(),
                // 요청이 마지막 접근 시각과 만료 시각을 옮기므로 행의 정체를 정하는 열만 본다
                jdbc.sql("select primary_id, session_id, principal_name, creation_time from spring_session order by session_id")
                        .query().listOfRows(),
                jdbc.sql("""
                        select id, household_id, created_by, encode(token_hash, 'hex') as token_hash, status, expires_at, created_at
                        from invitation order by id""").query().listOfRows(),
                jdbc.sql("select id from household order by id").query().listOfRows(),
                jdbc.sql("select household_id, user_id, role, joined_at from household_member order by user_id").query().listOfRows(),
                jdbc.sql("select id, household_id, label, sort_order from checklist_item order by id").query().listOfRows(),
                jdbc.sql("""
                        select id, listing_id, author_id, visited_on, score, memo, created_at, updated_at
                        from visit_log order by id""").query().listOfRows(),
                jdbc.sql("select visit_log_id, item_label, sort_order, checked from visit_log_check order by visit_log_id, sort_order")
                        .query().listOfRows());
    }
}
