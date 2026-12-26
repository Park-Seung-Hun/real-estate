package estate.notification.security;

import static estate.support.LogCapture.expectRunSummary;
import static estate.support.LogCapture.logSince;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import estate.listing.domain.ListingColumns;
import estate.notification.application.NotificationRun;
import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.Complexes.VisitDelivery;
import estate.support.FakeMailServer;
import estate.support.GoogleAccount;
import estate.support.HouseholdLock;
import estate.support.Households;
import estate.support.Households.AlertSetting;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;
import estate.support.VisitLogs;

/**
 * B3: 탈퇴는 그 사람의 알림 설정과 발송 기록만 사용자 행과 함께 삭제하고, 거절된 탈퇴와 가구 나가기, 구성원 제거, 가구 삭제는
 * 두 테이블을 바꾸지 않는다(FR-021, FR-022, US3-8, US3-9, 데이터 모델의 "삭제와 보존", C4 컴포넌트의 "삭제 연쇄").
 * 탈퇴와 발송 기록 만들기가 겹친 두 순서 모두 탈퇴한 사람의 행이 남지 않고 다른 사람의 알림은 간다(FR-021, US3-8, 핵심 흐름의 "삭제 연쇄와 겹칠 때").
 * 준비한 상태: 관심 단지가 있는 가구의 owner와 member에게 로그인이 만든 설정 행(켠 시각은 서로 다른 과거로 바꿈)과 보낸 발송 기록, 보내지 못한 발송 기록이 하나씩 있다.
 * 방문 알림(010): 매물 삭제는 그 매물의, 가구 삭제는 그 가구의 모든 매물의 방문 알림 발송 기록만 수신자와 관계없이 삭제하고, 거절된 삭제와 나가기, 제거, 관심 단지 빼기는
 * 아무 행도 바꾸지 않으며, 탈퇴는 그 사람의 두 종류 발송 기록을 모두 삭제한다(010 FR-018, FR-019, US3-8, US3-9). 준비한 상태는 {@link #prepareVisits}에 있다.
 * 매물 삭제, 가구 삭제, 탈퇴가 방문 알림 발송 기록 만들기와 겹치면 삭제한 매물과 탈퇴한 사람의 행이 남지 않고 나머지 알림은 간다(010 FR-011, FR-018, FR-019, US3-8, US3-9, 핵심 흐름의 "삭제 연쇄와 겹칠 때").
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class NotificationCascadeSecurityTest {

    static final Instant OWNER_ON_AT = Instant.parse("2026-12-01T00:30:00.123456Z");
    static final Instant MEMBER_ON_AT = Instant.parse("2026-12-02T00:30:00.654321Z");
    static final Instant COLLECTED_AT = Instant.parse("2026-12-11T00:10:00.123456Z");
    static final Instant VISIT_AT = Instant.parse("2026-12-20T05:00:00.123456Z");
    static final long TIMEOUT_SECONDS = 30;
    /** 탈퇴한 사람의 행. */
    private static final Rows GONE = new Rows(Optional.empty(), Optional.empty(), List.of(), List.of());

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;
    @Autowired
    DataSource dataSource;
    @Autowired
    NotificationRun notificationRun;
    @Autowired
    ListingColumns columns;

    Households households;
    Complexes complexes;
    Person owner;
    Person member;
    long household;
    long complex;
    long added;
    long canceled;
    ExecutorService pool;

    @BeforeEach
    void setUp() throws Exception {
        pool = Executors.newSingleThreadExecutor();
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        owner = households.newPerson();
        household = households.createHousehold(owner);
        member = households.addMember(owner);
        for (Person person : List.of(owner, member)) {
            assertThat(households.alertSetting(person.userId())).as("로그인이 만든 알림 설정 행").isPresent();
        }
        households.tradeAlertOnAt(owner, OWNER_ON_AT);
        households.tradeAlertOnAt(member, MEMBER_ON_AT);

        complex = complexes.complex("예시마을 1단지");
        complexes.interest(household, complex);
        added = complexes.changedTrade(complex, "신규", 90000, COLLECTED_AT);
        canceled = complexes.changedTrade(complex, "해제", 80000, COLLECTED_AT);
        for (Person person : List.of(owner, member)) {
            insertTradeDeliveries(person);
        }
    }

    /** 검증이 실패해도 남은 요청이나 실행이 다음 테스트의 데이터베이스 초기화(Reset)와 겹치지 않게 끝날 때까지 기다린다. */
    @AfterEach
    void tearDown() throws InterruptedException {
        pool.shutdownNow();
        assertThat(pool.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("남은 스레드가 끝남").isTrue();
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 탈퇴하면 그 사람의 알림 설정, 보낸 발송 기록과 보내지 못한 발송 기록, 사용자 행이 없고 다른 사람의 행은 값까지 그대로다")
    void withdrawDeletesOnlyOwnRows() throws Exception {
        leave(member).andExpect(status().isNoContent());
        Rows memberBefore = rowsOf(member);
        Rows ownerBefore = rowsOf(owner);
        expectPrepared(memberBefore, new AlertSetting(MEMBER_ON_AT));
        expectPrepared(ownerBefore, new AlertSetting(OWNER_ON_AT));

        withdraw(member).andExpect(status().isNoContent());

        assertThat(rowsOf(member)).isEqualTo(GONE);
        assertThat(rowsOf(owner)).isEqualTo(ownerBefore);
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 가구 구성원이라 409로 거절된 탈퇴는 알림 설정, 발송 기록, 사용자 행을 바꾸지 않는다")
    void withdrawRejectedByHouseholdChangesNothing() throws Exception {
        expectKept(() -> withdraw(member).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HAS_HOUSEHOLD")));
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 마지막 구글 인증이 5분을 넘어 401 REAUTH_REQUIRED로 거절된 탈퇴는 알림 설정, 발송 기록, 사용자 행을 바꾸지 않는다")
    void withdrawRejectedByReauthChangesNothing() throws Exception {
        leave(member).andExpect(status().isNoContent());
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        expectKept(() -> withdraw(member).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("REAUTH_REQUIRED")));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 가구를 나가면 나간 사람과 남은 사람의 알림 설정과 발송 기록이 값까지 그대로다")
    void leaveKeepsRows() throws Exception {
        expectKept(() -> leave(member).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 구성원을 제거하면 제거된 사람과 owner의 알림 설정과 발송 기록이 값까지 그대로다")
    void removeKeepsRows() throws Exception {
        expectKept(() -> mvc.perform(Households.write(delete("/api/v1/household/members/" + member.userId()), owner))
                .andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 가구를 삭제하면 owner와 member였던 사람의 알림 설정과 발송 기록이 값까지 그대로다")
    void householdDeletionKeepsRows() throws Exception {
        expectKept(() -> mvc.perform(Households.write(delete("/api/v1/household"), owner)).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 가구를 나간 사람이 다른 가구의 초대를 수락해도 알림 설정과 발송 기록이 값까지 그대로다")
    void joiningAnotherHouseholdKeepsRows() throws Exception {
        leave(member).andExpect(status().isNoContent());
        Person otherOwner = households.newPerson();
        long otherHousehold = households.createHousehold(otherOwner);
        String token = households.invite(otherOwner, 3);

        expectKept(() -> households.accept(member, token));

        assertThat(households.householdIdOf(member)).isEqualTo(otherHousehold);
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 커밋하지 않은 발송 기록이 있는 동안 그 사람의 탈퇴는 기다리고, 커밋되면 그 행까지 삭제하며 뒤의 실행은 그 사람에게 메일을 보내지 않는다")
    void withdrawWaitsForUncommittedDelivery() throws Exception {
        long complex = complexes.complex("예시마을 2단지");
        long recentTrade = complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        Recipient leaver = eligibleMember(complex);
        Recipient other = eligibleOwner(complex);
        leave(leaver.person()).andExpect(status().isNoContent());

        try (HouseholdLock delivery = HouseholdLock.uncommittedDelivery(dataSource, leaver.person().userId(), recentTrade, "거래 신규")) {
            Future<Integer> withdrawal = pool.submit(() -> withdraw(leaver.person()).andReturn().getResponse().getStatus());
            delivery.awaitWaiting(1);
            assertThat(withdrawal.isDone()).as("커밋 전에 끝난 탈퇴").isFalse();

            delivery.commit();

            assertThat(withdrawal.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        }
        assertThat(rowsOf(leaver.person())).isEqualTo(GONE);

        notificationRun.run();

        assertThat(FakeMailServer.receivedBy(other.email())).as("같은 거래의 다른 수신자").hasSize(1);
        assertThat(FakeMailServer.receivedBy(leaver.email())).as("탈퇴한 사람").isEmpty();
    }

    @Test
    @DisplayName("009/FR-021 009/FR-011 009/US3-8: 사용자 행을 잠그고 삭제하는 동안 그 사람의 발송 기록 만들기는 기다리고, 삭제가 커밋되면 그 사람만 건너뛰며 뒤의 수신자에게는 행이 생기고 메일이 간다")
    void runSkipsOnlyTheDeletedUser(CapturedOutput output) throws Exception {
        long complex = complexes.complex("예시마을 2단지");
        long recentTrade = complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        Recipient deleted = eligibleMember(complex);
        Recipient later = eligibleOwner(complex);
        long deletedId = deleted.person().userId();
        assertThat(later.person().userId()).as("판정이 나중에 보는 사람").isGreaterThan(deletedId);
        int logStart = output.getAll().length();

        try (HouseholdLock deletion = HouseholdLock.holdingUser(dataSource, deletedId)) {
            deletion.execute("delete from household_member where user_id = " + deletedId);
            deletion.execute("delete from notification_setting where user_id = " + deletedId);
            deletion.execute("delete from \"user\" where id = " + deletedId);
            Future<?> run = pool.submit(notificationRun::run);
            deletion.awaitWaiting(1);
            assertThat(run.isDone()).as("커밋 전에 끝난 실행").isFalse();

            deletion.commit();

            run.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
        }

        expectRunSummary(logSince(logStart, output), "알림 발송: 만듦 1, 보냄 1, 실패 0, 건너뜀 0");
        assertThat(rowsOf(deleted.person())).isEqualTo(GONE);
        assertThat(FakeMailServer.receivedBy(deleted.email())).as("탈퇴한 사람").isEmpty();
        assertThat(FakeMailServer.receivedBy(later.email())).as("뒤의 수신자").hasSize(1);
        assertThat(rowsOf(later.person()).deliveries()).singleElement().satisfies(row -> {
            assertThat(row.tradeId()).isEqualTo(recentTrade);
            assertThat(row.sentAt()).isNotNull();
        });
    }

    @Test
    @DisplayName("010/FR-018 010/US3-8: 매물을 삭제하면 그 매물의 방문 알림 발송 기록만 수신자와 관계없이 없어진다")
    void listingDeletionDeletesOnlyItsVisitRows() throws Exception {
        Visits v = prepareVisits();

        expectOnlyVisitsDeleted(v, List.of(v.a1()), () -> deleteListing(owner, v.a1()).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("010/FR-018 010/US3-8: 관심 단지에서 뺀 단지의 매물이라 409로 거절된 삭제는 발송 기록과 알림 설정을 바꾸지 않는다")
    void listingDeletionRejectedByRemovedComplexChangesNothing() throws Exception {
        Visits v = prepareVisits();
        Complexes.removeInterest(mvc, owner, complex);

        expectAllKept(v, () -> deleteListing(owner, v.a1()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("COMPLEX_NOT_INTEREST")));
    }

    @Test
    @DisplayName("010/FR-018 010/US3-8: 다른 구성원의 임장 기록이 있어 409로 거절된 매물 삭제는 발송 기록과 알림 설정을 바꾸지 않는다")
    void listingDeletionRejectedByOthersVisitLogChangesNothing() throws Exception {
        Visits v = prepareVisits();
        new VisitLogs(jdbc).insert(v.a1(), member.userId(), LocalDate.of(2026, 12, 17), 4, "가짜 메모", new LinkedHashMap<>(), COLLECTED_AT);

        expectAllKept(v, () -> deleteListing(owner, v.a1()).andExpect(status().isConflict())
                .andExpect(jsonPath("$.code").value("LISTING_HAS_OTHERS_VISIT_LOG")));
    }

    @Test
    @DisplayName("010/FR-018 010/US3-8: 가구를 삭제하면 그 가구의 모든 매물의 방문 알림 발송 기록만 없어지고 거래 알림 발송 기록, 알림 설정, 다른 가구의 행은 값까지 그대로다")
    void householdDeletionDeletesOnlyItsVisitRows() throws Exception {
        Visits v = prepareVisits();

        expectOnlyVisitsDeleted(v, List.of(v.a1(), v.a2()),
                () -> mvc.perform(Households.write(delete("/api/v1/household"), owner)).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("010/FR-019 010/US3-9: 가구를 나가도 방문 알림 발송 기록과 알림 설정이 값까지 그대로다")
    void leaveKeepsVisitRows() throws Exception {
        expectAllKept(prepareVisits(), () -> leave(member).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("010/FR-019 010/US3-9: 구성원을 제거해도 방문 알림 발송 기록과 알림 설정이 값까지 그대로다")
    void removeKeepsVisitRows() throws Exception {
        expectAllKept(prepareVisits(), () -> mvc.perform(
                Households.write(delete("/api/v1/household/members/" + member.userId()), owner)).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("010/FR-019 010/US3-9: 관심 단지에서 빼도 방문 알림 발송 기록과 알림 설정이 값까지 그대로다")
    void removingInterestKeepsVisitRows() throws Exception {
        expectAllKept(prepareVisits(), () -> Complexes.removeInterest(mvc, owner, complex));
    }

    @Test
    @DisplayName("010/FR-019 010/US3-9: 가구를 나간 사람이 탈퇴하면 그 사람의 방문 알림과 거래 알림 발송 기록이 모두 없고 다른 사람의 행은 값까지 그대로다")
    void withdrawDeletesOnlyOwnVisitRows() throws Exception {
        Visits v = prepareVisits();
        List<Rows> before = preparedRowsOf(v);

        withdraw(v.left()).andExpect(status().isNoContent());

        assertThat(rowsOfAll(v)).isEqualTo(List.of(before.get(0), before.get(1), GONE, before.get(3)));
    }

    @Test
    @DisplayName("010/FR-018 010/US3-8: 커밋하지 않은 방문 알림 발송 기록이 있는 동안 그 매물의 삭제는 기다리고, 커밋되면 204로 끝나며 그 행과 매물이 없다")
    void listingDeletionWaitsForUncommittedDelivery() throws Exception {
        long listing = visit(household, complex, 5);

        expectDeletionWaitsForDelivery(listing, delete("/api/v1/household/listings/" + listing));
    }

    @Test
    @DisplayName("010/FR-018 010/US3-8: 커밋하지 않은 방문 알림 발송 기록이 있는 동안 그 가구의 삭제는 기다리고, 커밋되면 204로 끝나며 그 행과 가구의 매물이 없다")
    void householdDeletionWaitsForUncommittedDelivery() throws Exception {
        expectDeletionWaitsForDelivery(visit(household, complex, 5), delete("/api/v1/household"));
    }

    @Test
    @DisplayName("010/FR-011 010/FR-018 010/US3-8: 매물 삭제가 먼저 잠그면 그 매물의 행만 건너뛰고 같은 가구의 다른 매물에는 행이 생기고 메일이 간다")
    void runSkipsOnlyTheDeletedListing() throws Exception {
        long complex = complexes.complex("예시마을 2단지");
        Recipient recipient = eligibleOwner(complex);
        long ofRecipient = households.householdIdOf(recipient.person());
        // 방문 일시 순서로 판정하므로, 뒤에 두면 삭제된 매물에서 멈추는 구현도 남는 매물의 행을 이미 만들어 통과한다
        long deleted = visit(ofRecipient, complex, 3);
        long kept = visit(ofRecipient, complex, 5);

        try (HouseholdLock deletion = HouseholdLock.holdingListing(dataSource, deleted)) {
            deletion.execute("delete from asking_price where listing_id = " + deleted);
            deletion.execute("delete from listing where id = " + deleted);
            runUntilCommitted(deletion);
        }

        expectOnlyVisitSent(recipient, kept);
    }

    @Test
    @DisplayName("010/FR-011 010/FR-018 010/US3-8: 가구 삭제가 먼저 잠그면 그 가구의 모든 매물의 행만 건너뛰고 다른 가구의 매물에는 행이 생기고 메일이 간다")
    void runSkipsOnlyTheDeletedHousehold() throws Exception {
        long complex = complexes.complex("예시마을 2단지");
        long deletedHousehold = households.householdIdOf(eligibleOwner(complex).person());
        Recipient other = eligibleOwner(complex);
        visit(deletedHousehold, complex, 2);
        visit(deletedHousehold, complex, 3);
        long kept = visit(households.householdIdOf(other.person()), complex, 5);

        try (HouseholdLock deletion = HouseholdLock.holding(dataSource, deletedHousehold)) {
            deletion.execute("select id from listing where household_id = " + deletedHousehold + " for update");
            deletion.execute("delete from asking_price where listing_id in (select id from listing where household_id = " + deletedHousehold + ")");
            deletion.execute("delete from listing where household_id = " + deletedHousehold);
            runUntilCommitted(deletion);
        }

        expectOnlyVisitSent(other, kept);
    }

    @Test
    @DisplayName("010/FR-011 010/FR-019 010/US3-9: 탈퇴가 먼저 잠그면 그 사람의 방문 알림 행만 건너뛰고 같은 매물의 다른 수신자에게는 행이 생기고 메일이 간다")
    void visitRunSkipsOnlyTheDeletedUser() throws Exception {
        long complex = complexes.complex("예시마을 2단지");
        // 같은 매물의 수신자는 사용자 번호 순서로 판정하므로, 사라지는 사람이 먼저 로그인한다
        Recipient deleted = login();
        Recipient other = eligibleOwner(complex);
        households.accept(deleted.person(), households.invite(other.person(), 3));
        long deletedId = deleted.person().userId();
        assertThat(other.person().userId()).as("판정이 나중에 보는 사람").isGreaterThan(deletedId);
        long listing = visit(households.householdIdOf(other.person()), complex, 5);

        try (HouseholdLock deletion = HouseholdLock.holdingUser(dataSource, deletedId)) {
            deletion.execute("delete from household_member where user_id = " + deletedId);
            deletion.execute("delete from notification_setting where user_id = " + deletedId);
            deletion.execute("delete from \"user\" where id = " + deletedId);
            runUntilCommitted(deletion);
        }

        assertThat(rowsOf(deleted.person())).isEqualTo(GONE);
        assertThat(FakeMailServer.receivedBy(deleted.email())).as("탈퇴한 사람").isEmpty();
        expectOnlyVisitSent(other, listing);
    }

    /** 이 매물의 방문 알림 행을 커밋하지 않은 동안 owner의 삭제 요청이 기다리고, 커밋되면 204로 끝나며 매물과 방문 알림 행이 없는지 본다. */
    private void expectDeletionWaitsForDelivery(long listing, MockHttpServletRequestBuilder request) throws Exception {
        try (HouseholdLock delivery = HouseholdLock.uncommittedVisitDelivery(dataSource, member.userId(), listing, visitTime(5))) {
            Future<Integer> deletion = pool.submit(() -> mvc.perform(Households.write(request, owner)).andReturn().getResponse().getStatus());
            delivery.awaitWaiting(1);
            assertThat(deletion.isDone()).as("커밋 전에 끝난 삭제").isFalse();

            delivery.commit();

            assertThat(deletion.get(TIMEOUT_SECONDS, TimeUnit.SECONDS)).isEqualTo(204);
        }
        assertThat(jdbc.sql("select count(*) from listing where id = :id").param("id", listing).query(Long.class).single()).as("매물").isZero();
        assertThat(complexes.visitDeliveries()).as("방문 알림 행").isEmpty();
    }

    /** 삭제한 채 커밋하지 않은 동안 실행을 시작해 기다리는 것을 확인하고, 커밋한 뒤 예외 없이 끝날 때까지 기다린다. */
    private void runUntilCommitted(HouseholdLock deletion) throws Exception {
        Future<?> run = pool.submit(notificationRun::run);
        deletion.awaitWaiting(1);
        assertThat(run.isDone()).as("커밋 전에 끝난 실행").isFalse();

        deletion.commit();

        run.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    /** 방문 알림 행이 이 사람의 이 매물 하나뿐이고, 보낸 시각과 메일 한 통이 있다. */
    private void expectOnlyVisitSent(Recipient recipient, long listing) {
        assertThat(complexes.visitDeliveries()).as("방문 알림 행").singleElement().satisfies(row -> {
            assertThat(row.userId()).isEqualTo(recipient.person().userId());
            assertThat(row.listingId()).isEqualTo(listing);
            assertThat(row.sentAt()).isNotNull();
        });
        assertThat(FakeMailServer.visitAlertListings(recipient.email())).containsExactly(listing);
    }

    /** 지금부터 이만큼 뒤에 방문하는 매물. 매물 번호를 준다. */
    private long visit(long householdId, long complexId, int hours) {
        return complexes.listing(columns, householdId, complexId, visitTime(hours), "검토 중");
    }

    private Instant visitTime(int hours) {
        return clock.instant().plus(Duration.ofHours(hours)).truncatedTo(ChronoUnit.MINUTES);
    }

    /** 로그인한 사람과 그 로그인 이메일. */
    private record Recipient(Person person, String email) {
    }

    /** 이 단지를 이틀 전부터 관심 단지로 둔 새 가구의 owner. 이틀 전부터 모든 조건을 만족한다. */
    private Recipient eligibleOwner(long complex) throws Exception {
        Recipient recipient = login();
        complexes.interest(households.createHousehold(recipient.person()), complex, daysAgo(2));
        households.receivesSince(recipient.person(), daysAgo(2));
        return recipient;
    }

    /** 이 단지를 이틀 전부터 관심 단지로 둔 새 가구의 member. 초대도 임장 기록도 만든 적이 없다. 초대한 owner는 이력 뒤에 들어와 수신자가 아니다. */
    private Recipient eligibleMember(long complex) throws Exception {
        Person inviter = households.newPerson();
        complexes.interest(households.createHousehold(inviter), complex, daysAgo(2));
        Recipient recipient = login();
        households.accept(recipient.person(), households.invite(inviter, 3));
        households.receivesSince(recipient.person(), daysAgo(2));
        return recipient;
    }

    private Recipient login() throws Exception {
        String id = "overlap-" + UUID.randomUUID();
        String email = id + "@example.com";
        return new Recipient(households.newPerson(GoogleAccount.of(id, email)), email);
    }

    private Instant daysAgo(int days) {
        return clock.instant().minus(Duration.ofDays(days));
    }

    /** 한 사람의 사용자 행 전체, 알림 설정, 거래 알림 발송 기록, 방문 알림 발송 기록. */
    private record Rows(Optional<String> user, Optional<AlertSetting> setting, List<Delivery> deliveries, List<VisitDelivery> visits) {

        Rows withoutVisitsOf(List<Long> listings) {
            return new Rows(user, setting, deliveries, visits.stream().filter(row -> !listings.contains(row.listingId())).toList());
        }
    }

    /** 가구 A의 매물 둘(a1, a2), 가구 B의 매물 하나(b1), 가구 A를 나간 사람, 가구 B의 owner. 매물 셋은 같은 단지다. */
    private record Visits(long a1, long a2, long b1, Person left, Person ownerB) {
    }

    /**
     * member가 가구 A를 나가고 새 사람이 member가 된다(구성원은 둘까지). 매물마다 그 가구의 owner와 member, 가구 A의 매물에는 나간 사람까지
     * 보낸 방문 알림 행과 보내지 못한 방문 알림 행이 하나씩 있다. 네 사람 모두 거래 알림 행이 둘 있고 방문 알림 설정은 처음 값이 아닌 꺼짐과 48이다.
     */
    private Visits prepareVisits() throws Exception {
        Person left = member;
        leave(left).andExpect(status().isNoContent());
        member = households.addMember(owner);
        Person ownerB = households.newPerson();
        long householdB = households.createHousehold(ownerB);
        complexes.interest(householdB, complex);
        for (Person person : List.of(member, ownerB)) {
            households.tradeAlertOnAt(person, MEMBER_ON_AT);
            insertTradeDeliveries(person);
        }

        long a1 = complexes.listing(columns, household, complex, VISIT_AT, "검토 중");
        long a2 = complexes.listing(columns, household, complex, VISIT_AT, "검토 중");
        long b1 = complexes.listing(columns, householdB, complex, VISIT_AT, "검토 중");
        for (Person person : List.of(owner, member, left)) {
            insertVisitDeliveries(person, a1);
            insertVisitDeliveries(person, a2);
        }
        insertVisitDeliveries(ownerB, b1);
        for (Person person : List.of(owner, member, left, ownerB)) {
            households.visitAlert(person, false, 48);
        }
        return new Visits(a1, a2, b1, left, ownerB);
    }

    private void insertTradeDeliveries(Person person) {
        complexes.delivery(person.userId(), added, "거래 신규", COLLECTED_AT.plusSeconds(60), COLLECTED_AT.plusSeconds(61));
        complexes.delivery(person.userId(), canceled, "거래 해제", COLLECTED_AT.plusSeconds(60), null);
    }

    /** 앞선 방문 일시의 보낸 행과 지금 방문 일시의 보내지 못한 행. */
    private void insertVisitDeliveries(Person person, long listing) {
        Instant earlier = VISIT_AT.minus(Duration.ofDays(3));
        complexes.visitDelivery(person.userId(), listing, earlier, earlier.minusSeconds(3600), earlier.minusSeconds(3599));
        complexes.visitDelivery(person.userId(), listing, VISIT_AT, VISIT_AT.minusSeconds(3600), null);
    }

    /** {@link #prepareVisits}가 넣은 네 사람의 행이 모두 있음을 확인하고 owner, member, 나간 사람, 가구 B의 owner 순서로 준다. */
    private List<Rows> preparedRowsOf(Visits v) {
        List<Rows> rows = rowsOfAll(v);
        expectPrepared(rows.get(0), new AlertSetting(OWNER_ON_AT, false, 48));
        for (Rows other : rows.subList(1, 4)) {
            expectPrepared(other, new AlertSetting(MEMBER_ON_AT, false, 48));
        }
        for (Rows ofHouseholdA : rows.subList(0, 3)) {
            expectVisits(ofHouseholdA, v.a1(), v.a1(), v.a2(), v.a2());
        }
        expectVisits(rows.get(3), v.b1(), v.b1());
        return rows;
    }

    private static void expectVisits(Rows rows, Long... listings) {
        assertThat(rows.visits()).as("방문 알림 행의 매물").extracting(VisitDelivery::listingId).containsExactly(listings);
        assertThat(rows.visits()).as("보낸 방문 알림 행은 절반").filteredOn(row -> row.sentAt() != null).hasSize(listings.length / 2);
    }

    private List<Rows> rowsOfAll(Visits v) {
        return List.of(rowsOf(owner), rowsOf(member), rowsOf(v.left()), rowsOf(v.ownerB()));
    }

    /** 동작의 앞뒤로 네 사람의 행이 값까지 같은지 본다. */
    private void expectAllKept(Visits v, Action action) throws Exception {
        List<Rows> before = preparedRowsOf(v);

        action.run();

        assertThat(rowsOfAll(v)).isEqualTo(before);
    }

    /** 동작 뒤 이 매물들의 방문 알림 행만 수신자와 관계없이 없고, 네 사람의 나머지 행은 값까지 같은지 본다. */
    private void expectOnlyVisitsDeleted(Visits v, List<Long> listings, Action action) throws Exception {
        List<Rows> before = preparedRowsOf(v);

        action.run();

        assertThat(rowsOfAll(v)).isEqualTo(before.stream().map(rows -> rows.withoutVisitsOf(listings)).toList());
    }

    private ResultActions deleteListing(Person person, long listing) throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/household/listings/" + listing), person));
    }

    private interface Action {
        void run() throws Exception;
    }

    /** 준비한 행이 있음을 먼저 확인하고, 동작의 앞뒤로 두 사람의 행이 값까지 같은지 본다. */
    private void expectKept(Action action) throws Exception {
        Rows memberBefore = rowsOf(member);
        Rows ownerBefore = rowsOf(owner);
        expectPrepared(memberBefore, new AlertSetting(MEMBER_ON_AT));
        expectPrepared(ownerBefore, new AlertSetting(OWNER_ON_AT));

        action.run();

        assertThat(rowsOf(member)).isEqualTo(memberBefore);
        assertThat(rowsOf(owner)).isEqualTo(ownerBefore);
    }

    private static void expectPrepared(Rows rows, AlertSetting setting) {
        assertThat(rows.user()).as("사용자 행").isPresent();
        assertThat(rows.setting()).as("알림 설정").isEqualTo(Optional.of(setting));
        assertThat(rows.deliveries()).as("보낸 것 하나와 보내지 못한 것 하나").extracting(Delivery::sentAt)
                .containsExactly(COLLECTED_AT.plusSeconds(61), null);
    }

    private Rows rowsOf(Person person) {
        return new Rows(
                jdbc.sql("select row_to_json(u)::text from \"user\" u where id = :u").param("u", person.userId())
                        .query(String.class).optional(),
                households.alertSetting(person.userId()),
                complexes.deliveries().stream().filter(row -> row.userId() == person.userId()).toList(),
                complexes.visitDeliveries().stream().filter(row -> row.userId() == person.userId()).toList());
    }

    private ResultActions withdraw(Person person) throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/me"), person));
    }

    private ResultActions leave(Person person) throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/household/membership"), person));
    }
}
