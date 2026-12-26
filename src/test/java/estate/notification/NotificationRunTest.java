package estate.notification;

import static estate.support.LogCapture.logSince;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.tuple;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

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

import estate.notification.application.NotificationRun;
import estate.notification.application.NotificationSettings;
import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.FakeMailServer;
import estate.support.FakeMailServer.Behavior;
import estate.support.FakeMailServer.Mail;
import estate.support.GoogleAccount;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * 알림 실행 한 번이 관심 단지의 새 거래와 해제를 구성원에게 보내는 시나리오(009 US1)와 알림 설정을 저장한 뒤의 발송(US2). 받으면 안 되는 사람은 AlertRecipientSecurityTest가 본다.
 * 준비한 상태: 엿새 전부터 모든 조건을 만족하는 owner와 member가 있는 가구와 그 관심 단지 하나.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class NotificationRunTest {

    static final String OWNER_EMAIL = "run-owner@example.com";
    static final String MEMBER_EMAIL = "run-member@example.com";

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
    @Autowired
    NotificationSettings settings;

    Households households;
    Complexes complexes;
    Instant now;
    Person owner;
    GoogleAccount memberAccount;
    Person member;
    long complex;

    @BeforeEach
    void setUp() throws Exception {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        owner = households.newPerson(account(OWNER_EMAIL));
        long household = households.createHousehold(owner);
        memberAccount = account(MEMBER_EMAIL);
        member = households.newPerson(memberAccount);
        households.accept(member, households.invite(owner, 3));
        for (Person person : List.of(owner, member)) {
            households.joinedAt(person, daysAgo(6));
            households.tradeAlertOnAt(person, daysAgo(6));
        }
        complex = complexes.complex("예시마을 1단지");
        complexes.interest(household, complex, daysAgo(6));
    }

    @Test
    @DisplayName("009/US1-1 009/FR-006: 관심 단지의 새 거래는 구성원 둘의 로그인 이메일로 한 통씩 가고, 거래 내용과 단지 상세 링크가 있으며 보낸 시각이 남는다")
    void newTradeGoesToEveryMember() {
        long trade = complexes.trade(complex, LocalDate.of(2026, 12, 9), 12, "59.98", 92000, false, 1, daysAgo(1));
        complexes.history(trade, "신규", daysAgo(1));

        Instant ranAt = run();

        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactlyInAnyOrder(OWNER_EMAIL, MEMBER_EMAIL);
        assertThat(FakeMailServer.received()).allSatisfy(mail -> assertThat(mail.body())
                .contains("예시마을 1단지", "새 거래", "2026-12-09", "59.98", "12층", "92,000만원")
                .containsPattern("https://example\\.com/complexes/" + complex + "(?!\\d)"));
        assertThat(complexes.deliveries()).extracting(Delivery::userId, Delivery::tradeId, Delivery::kind, Delivery::sentAt)
                .containsExactlyInAnyOrder(tuple(owner.userId(), trade, "거래 신규", ranAt), tuple(member.userId(), trade, "거래 신규", ranAt));
    }

    @Test
    @DisplayName("009/US1-2: 관심 단지의 해제는 구성원 둘에게 한 통씩 가고 알림 종류가 해제다")
    void canceledTradeGoesToEveryMember() {
        complexes.changedTrade(complex, "해제", 92000, daysAgo(1));

        run();

        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactlyInAnyOrder(OWNER_EMAIL, MEMBER_EMAIL);
        assertThat(FakeMailServer.received()).allSatisfy(mail -> assertThat(mail.body().lines()).contains("알림 종류: 해제"));
        assertThat(complexes.deliveries()).extracting(Delivery::kind).containsExactly("거래 해제", "거래 해제");
    }

    @Test
    @DisplayName("009/US1-10 009/FR-004: 발송이 멈췄다 다시 시작하면 수집된 지 이틀인 거래는 오고 나흘인 거래는 오지 않는다")
    void onlyTradesWithinThreeDaysAreSent() {
        complexes.changedTrade(complex, "신규", 80000, daysAgo(4));
        long recent = complexes.changedTrade(complex, "신규", 92000, daysAgo(2));

        run();

        for (String email : List.of(OWNER_EMAIL, MEMBER_EMAIL)) {
            assertThat(amountsSentTo(email)).as(email).containsExactly("금액: 92,000만원");
        }
        assertThat(complexes.deliveries()).extracting(Delivery::tradeId).containsExactly(recent, recent);
    }

    @Test
    @DisplayName("009/US1-10 009/FR-004: 이메일이 나중에 검증된 구성원에게는 그 뒤의 실행에서 이틀인 거래는 오고 나흘인 거래는 오지 않는다")
    void emailVerifiedLater() throws Exception {
        assertThat(households.newPerson(memberAccount.withEmailVerified(false)).userId()).as("검증되지 않은 같은 사람").isEqualTo(member.userId());
        complexes.changedTrade(complex, "신규", 80000, daysAgo(4));
        long recent = complexes.changedTrade(complex, "신규", 92000, daysAgo(2));

        run();

        assertThat(FakeMailServer.receivedBy(OWNER_EMAIL)).as("검증된 구성원").hasSize(1);
        assertThat(FakeMailServer.receivedBy(MEMBER_EMAIL)).as("검증되기 전").isEmpty();

        households.newPerson(memberAccount);
        run();

        assertThat(amountsSentTo(MEMBER_EMAIL)).containsExactly("금액: 92,000만원");
        assertThat(complexes.deliveries()).filteredOn(row -> row.userId() == member.userId())
                .extracting(Delivery::tradeId).containsExactly(recent);
    }

    @Test
    @DisplayName("009/FR-001: 같은 단지의 새 거래가 둘이면 묶지 않고 한 사람에게 거래마다 한 통씩 두 통이 간다")
    void eachTradeIsItsOwnMail() {
        complexes.changedTrade(complex, "신규", 80000, daysAgo(1));
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));

        run();

        for (String email : List.of(OWNER_EMAIL, MEMBER_EMAIL)) {
            assertThat(FakeMailServer.receivedBy(email)).as(email).hasSize(2);
            assertThat(amountsSentTo(email)).as(email).containsExactlyInAnyOrder("금액: 80,000만원", "금액: 92,000만원");
        }
    }

    @Test
    @DisplayName("009/FR-009 009/FR-011: 먼저 보내는 사람의 메일이 거절되어도 뒤 사람에게는 가고 다음 실행이 거절된 사람에게만 다시 보내며, 실행마다 만든 수와 보낸 수와 실패한 수가 INFO 한 줄로 남고 할 일이 없으면 남지 않는다")
    void rejectedMailIsRetriedAndEachRunIsLogged(CapturedOutput output) {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        FakeMailServer.willDo(OWNER_EMAIL, Behavior.REJECT);

        expectSummary(runSummaries(output), "알림 발송: 만듦 2, 보냄 1, 실패 1");
        expectMailsAndSent(0, false);

        expectSummary(runSummaries(output), "알림 발송: 만듦 0, 보냄 0, 실패 1");
        expectMailsAndSent(0, false);

        FakeMailServer.willDo(OWNER_EMAIL, Behavior.ACCEPT);
        expectSummary(runSummaries(output), "알림 발송: 만듦 0, 보냄 1, 실패 0");
        expectMailsAndSent(1, true);

        assertThat(runSummaries(output)).as("할 일이 없는 실행").isEmpty();
        expectMailsAndSent(1, true);
    }

    @Test
    @DisplayName("009/US2-2: 한 사람이 거래 알림을 끄면 그 뒤에 수집된 거래는 같은 가구의 다른 구성원에게만 온다")
    void turnedOffMemberGetsNoMail() {
        settings.save(member.userId(), false);
        clock.freezeAt(hoursLater(1));
        complexes.changedTrade(complex, "신규", 92000, hoursLater(1));

        run();

        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactly(OWNER_EMAIL);
        assertThat(complexes.deliveries()).extracting(Delivery::userId).containsExactly(owner.userId());
    }

    @Test
    @DisplayName("009/US2-3: 거래 알림을 끈 동안 수집된 거래는 다시 켠 뒤에도 오지 않고 켠 뒤에 수집된 거래는 온다")
    void onlyTradesAfterTurningOnAgain() {
        clock.freezeAt(hoursLater(1));
        settings.save(member.userId(), false);
        complexes.changedTrade(complex, "신규", 80000, hoursLater(2));
        clock.freezeAt(hoursLater(3));
        settings.save(member.userId(), true);
        long afterOn = complexes.changedTrade(complex, "신규", 92000, hoursLater(4));
        clock.freezeAt(hoursLater(5));

        run();

        assertThat(amountsSentTo(OWNER_EMAIL)).as("계속 켜 둔 구성원").containsExactlyInAnyOrder("금액: 80,000만원", "금액: 92,000만원");
        assertThat(amountsSentTo(MEMBER_EMAIL)).as("껐다 켠 구성원").containsExactly("금액: 92,000만원");
        assertThat(complexes.deliveries()).filteredOn(row -> row.userId() == member.userId())
                .extracting(Delivery::tradeId).containsExactly(afterOn);
    }

    @Test
    @DisplayName("009/US2-4: 거래가 수집된 뒤 켜진 채로 다시 저장해도 그 거래의 메일은 온다")
    void savingWhileOnKeepsTheMail() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        clock.freezeAt(hoursLater(1));
        settings.save(member.userId(), true);

        run();

        assertThat(amountsSentTo(MEMBER_EMAIL)).containsExactly("금액: 92,000만원");
    }

    /** 실행하고 그 실행의 로그에서 끝에 남기는 줄만 준다. */
    private List<String> runSummaries(CapturedOutput output) {
        int logStart = output.getAll().length();
        run();
        return logSince(logStart, output).lines().filter(line -> line.contains("알림 발송:")).toList();
    }

    private static void expectSummary(List<String> summaries, String expected) {
        assertThat(summaries).singleElement().asString().contains("INFO").endsWith(expected);
    }

    /**
     * 먼저 보내는 owner는 받은 메일의 수와 보낸 시각의 유무를 받는다. 뒤에 보내는 member는 늘 한 통이고 보낸 시각이 있다.
     * 발송 기록은 번호 순서로 owner, member 두 행뿐이다(보내는 순서가 번호 순서다).
     */
    private void expectMailsAndSent(int ownerMails, boolean ownerSent) {
        assertThat(FakeMailServer.receivedBy(OWNER_EMAIL)).as(OWNER_EMAIL).hasSize(ownerMails);
        assertThat(FakeMailServer.receivedBy(MEMBER_EMAIL)).as(MEMBER_EMAIL).hasSize(1);
        assertThat(complexes.deliveries()).extracting(Delivery::userId, row -> row.sentAt() != null)
                .containsExactly(tuple(owner.userId(), ownerSent), tuple(member.userId(), true));
    }

    /** 지금 시각에 멈추고 실행한다. 멈춘 시각을 준다. */
    private Instant run() {
        Instant at = clock.instant().truncatedTo(ChronoUnit.MICROS);
        clock.freezeAt(at);
        notificationRun.run();
        return at;
    }

    private static List<String> amountsSentTo(String email) {
        return FakeMailServer.receivedBy(email).stream().flatMap(mail -> mail.body().lines())
                .filter(line -> line.startsWith("금액: ")).toList();
    }

    /** 이메일은 고정이고 sub는 테스트마다 새 값이다(사용자 행은 Reset이 삭제하지 않는다). */
    private static GoogleAccount account(String email) {
        return GoogleAccount.of("run-" + UUID.randomUUID(), email);
    }

    private Instant daysAgo(int days) {
        return now.minus(Duration.ofDays(days));
    }

    private Instant hoursLater(int hours) {
        return now.plus(Duration.ofHours(hours));
    }
}
