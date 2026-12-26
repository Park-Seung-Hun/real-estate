package estate.notification.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import estate.notification.application.NotificationRun;
import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.FakeMailServer;
import estate.support.GoogleAccount;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * B2(판정 몫): 받으면 안 되는 사람에게는 메일도 발송 기록도 없다(FR-001, FR-003, FR-005, SC-004, 핵심 흐름의 "실행과 판정", 데이터 모델의 "알림 대상").
 * 준비한 상태: 하루 전에 수집된 새 거래가 있는 단지와, 그보다 하루 앞서 모든 조건을 만족한 사람(eligible) 하나.
 * 경우마다 조건 하나만 어긋난 사람을 더하고, 같은 실행에서 eligible에게는 한 통이 가는지 함께 본다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class AlertRecipientSecurityTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;
    @Autowired
    NotificationRun notificationRun;

    Households households;
    Complexes complexes;
    /** 새 거래의 수집 시각과 그 하루 앞, 한 시간 뒤. API로 한 일은 모두 이 시각들보다 뒤인 지금 일어난다. */
    Instant observed;
    Instant dayBefore;
    Instant hourAfter;
    long complex;
    long trade;
    Recipient eligible;

    /** 로그인한 사람과 그 로그인 이메일. */
    private record Recipient(Person person, String email) {
    }

    @BeforeEach
    void setUp() throws Exception {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        observed = clock.instant().truncatedTo(ChronoUnit.MICROS).minus(Duration.ofDays(1));
        dayBefore = observed.minus(Duration.ofDays(1));
        hourAfter = observed.plus(Duration.ofHours(1));
        complex = complexes.complex("예시마을 1단지");
        trade = complexes.changedTrade(complex, "신규", 90000, observed);
        eligible = ownerWatching(complex, dayBefore);
    }

    @Test
    @DisplayName("009/US1-4 009/FR-001: 어느 가구도 관심 단지로 두지 않은 단지의 새 거래는 메일도 발송 기록도 없다")
    void complexNobodyWatches() {
        complexes.changedTrade(complexes.complex("예시마을 2단지"), "신규", 90000, observed);

        run();

        assertThat(FakeMailServer.received()).as("관심 단지의 거래 한 통뿐").singleElement().satisfies(mail -> {
            assertThat(mail.recipient()).isEqualTo(eligible.email());
            assertThat(mail.subject()).contains("예시마을 1단지");
        });
        assertThat(complexes.deliveries()).extracting(Delivery::tradeId).containsExactly(trade);
    }

    @Test
    @DisplayName("009/FR-001 009/SC-004: 그 단지를 관심 단지로 두지 않은 다른 가구 사람에게는 메일도 발송 기록도 없다")
    void personOfAnotherHousehold() throws Exception {
        expectNothingFor(ownerWatching(complexes.complex("예시마을 2단지"), dayBefore));
    }

    @Test
    @DisplayName("009/FR-001 009/SC-004: 나간 사람에게는 메일도 발송 기록도 없다")
    void personWhoLeft() throws Exception {
        Recipient member = joinEligible(login("left", true));
        leave(member);

        expectNothingFor(member);
    }

    @Test
    @DisplayName("009/FR-001 009/SC-004: 제거된 사람에게는 메일도 발송 기록도 없다")
    void removedPerson() throws Exception {
        Recipient member = joinEligible(login("removed", true));
        mvc.perform(Households.write(delete("/api/v1/household/members/" + member.person().userId()), eligible.person()))
                .andExpect(status().isNoContent());

        expectNothingFor(member);
    }

    @Test
    @DisplayName("009/FR-001 009/SC-004: 삭제된 가구의 사람에게는 메일도 발송 기록도 없다")
    void personOfDeletedHousehold() throws Exception {
        Recipient other = ownerWatching(complex, dayBefore);
        mvc.perform(Households.write(delete("/api/v1/household"), other.person())).andExpect(status().isNoContent());

        expectNothingFor(other);
    }

    @Test
    @DisplayName("009/FR-003 009/SC-004: 거래 알림을 끈 사람에게는 메일도 발송 기록도 없다")
    void personWhoTurnedOff() throws Exception {
        Recipient member = joinEligible(login("off", true));
        households.tradeAlertOnAt(member.person(), null);

        expectNothingFor(member);
    }

    @Test
    @DisplayName("009/US1-8 009/FR-005 009/SC-004: 로그인 이메일이 검증되지 않은 사람에게는 메일도 발송 기록도 없다")
    void unverifiedPerson() throws Exception {
        expectNothingFor(joinEligible(login("unverified", false)));
    }

    @Test
    @DisplayName("009/US1-4 009/FR-001 009/SC-004: 그 단지를 관심 단지에서 뺀 가구의 사람에게는 메일도 발송 기록도 없다")
    void removedInterest() throws Exception {
        Recipient other = ownerWatching(complex, dayBefore);
        Complexes.removeInterest(mvc, other.person(), complex);

        expectNothingFor(other);
    }

    @Test
    @DisplayName("009/US1-9 009/FR-003: 켠 시각이 이력보다 뒤인 사람(이 기능이 적용되기 전에 수집된 거래)에게는 메일도 발송 기록도 없다")
    void turnedOnAfterTheTrade() throws Exception {
        Recipient member = joinEligible(login("on-later", true));
        households.tradeAlertOnAt(member.person(), hourAfter);

        expectNothingFor(member);
    }

    @Test
    @DisplayName("009/FR-003: 이력 뒤에 거래 알림을 껐다 켠 사람에게는 메일도 발송 기록도 없다")
    void turnedOffAndOnAfterTheTrade() throws Exception {
        Recipient member = joinEligible(login("off-on", true));
        households.tradeAlertOnAt(member.person(), null);
        households.tradeAlertOnAt(member.person(), hourAfter);

        expectNothingFor(member);
    }

    @Test
    @DisplayName("009/US1-5 009/FR-003: 이력 뒤에 관심 단지로 추가한 가구의 사람에게는 메일도 발송 기록도 없다")
    void interestAddedAfterTheTrade() throws Exception {
        expectNothingFor(ownerWatching(complex, hourAfter));
    }

    @Test
    @DisplayName("009/US1-5 009/FR-003: 이력 뒤에 관심 단지에서 뺐다 다시 추가한 가구의 사람에게는 메일도 발송 기록도 없다")
    void interestRemovedAndAddedAgain() throws Exception {
        Recipient other = ownerWatching(complex, dayBefore);
        Complexes.removeInterest(mvc, other.person(), complex);
        Complexes.addInterest(mvc, other.person(), complex);

        expectNothingFor(other);
    }

    @Test
    @DisplayName("009/US1-6 009/FR-003: 이력 뒤에 가구에 들어온 사람에게는 메일도 발송 기록도 없다")
    void joinedAfterTheTrade() throws Exception {
        Recipient member = joinEligible(login("joined-later", true));
        households.joinedAt(member.person(), hourAfter);

        expectNothingFor(member);
    }

    @Test
    @DisplayName("009/US1-6 009/FR-003: 이력 뒤에 가구를 나갔다 새 초대로 다시 들어온 사람에게는 메일도 발송 기록도 없다")
    void leftAndJoinedAgain() throws Exception {
        Recipient member = joinEligible(login("rejoined", true));
        leave(member);
        households.accept(member.person(), households.invite(eligible.person(), 3));

        expectNothingFor(member);
    }

    /** 실행하고, excluded에게는 메일도 발송 기록도 없고 같은 실행에서 eligible에게는 한 통이 갔음을 확인한다. */
    private void expectNothingFor(Recipient excluded) {
        run();

        assertThat(FakeMailServer.receivedBy(eligible.email())).as("조건을 만족하는 사람의 메일").hasSize(1);
        assertThat(FakeMailServer.receivedBy(excluded.email())).as("받으면 안 되는 사람의 메일").isEmpty();
        assertThat(complexes.deliveries()).as("받으면 안 되는 사람의 발송 기록")
                .filteredOn(row -> row.userId() == excluded.person().userId()).isEmpty();
    }

    private void run() {
        clock.freezeAt(clock.instant().truncatedTo(ChronoUnit.MICROS));
        notificationRun.run();
    }

    private Recipient login(String name, boolean emailVerified) throws Exception {
        String id = name + "-" + UUID.randomUUID();
        String email = id + "@example.com";
        return new Recipient(households.newPerson(GoogleAccount.of(id, email).withEmailVerified(emailVerified)), email);
    }

    /** 이 단지를 addedAt에 관심 단지로 둔 새 가구의 owner. 들어온 시각과 켠 시각은 이력보다 하루 앞이다. */
    private Recipient ownerWatching(long complexId, Instant addedAt) throws Exception {
        Recipient owner = login("owner", true);
        long household = households.createHousehold(owner.person());
        satisfy(owner);
        complexes.interest(household, complexId, addedAt);
        return owner;
    }

    /** eligible의 초대로 같은 가구에 들어온다. 들어온 시각과 켠 시각은 이력보다 하루 앞이다. */
    private Recipient joinEligible(Recipient member) throws Exception {
        households.accept(member.person(), households.invite(eligible.person(), 3));
        satisfy(member);
        return member;
    }

    private void satisfy(Recipient recipient) {
        households.joinedAt(recipient.person(), dayBefore);
        households.tradeAlertOnAt(recipient.person(), dayBefore);
    }

    private void leave(Recipient member) throws Exception {
        mvc.perform(Households.write(delete("/api/v1/household/membership"), member.person())).andExpect(status().isNoContent());
    }
}
