package estate.notification;

import static estate.support.LogCapture.expectDeliveryFailure;
import static estate.support.LogCapture.expectRunSummary;
import static estate.support.LogCapture.logSince;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.tuple;
import static org.junit.jupiter.api.Assertions.assertTimeoutPreemptively;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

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
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import estate.notification.application.Deliveries;
import estate.notification.application.NotificationRun;
import estate.notification.application.NotificationSettings;
import estate.notification.application.TradeAlertJudge;
import estate.notification.port.AlertLookup;
import estate.notification.port.NotificationChannel;
import estate.notification.port.NotificationMessage;
import estate.notification.port.Recipient;
import estate.notification.port.TradeChangeSource;
import estate.notification.port.TradeDetail;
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
 * 알림 실행 한 번이 관심 단지의 새 거래와 해제를 구성원에게 보내는 시나리오(009 US1), 알림 설정을 저장한 뒤의 발송(US2), 실행이 겹치거나 실패할 때의 중복 방지와 재발송(US3). 받으면 안 되는 사람은 AlertRecipientSecurityTest가 본다.
 * 준비한 상태: 엿새 전부터 모든 조건을 만족하는 owner와 member가 있는 가구와 그 관심 단지 하나.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class NotificationRunTest {

    static final String OWNER_EMAIL = "run-owner@example.com";
    static final String MEMBER_EMAIL = "run-member@example.com";
    static final long TIMEOUT_SECONDS = 30;
    /** 이 데이터베이스의 권고 잠금. */
    static final String FROM_ADVISORY_LOCKS = " from pg_locks l join pg_database d on d.oid = l.database"
            + " where l.locktype = 'advisory' and d.datname = current_database()";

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
    @Autowired
    NotificationChannel mailChannel;
    @Autowired
    TradeChangeSource source;
    @Autowired
    AlertLookup lookup;
    @Autowired
    DataSource dataSource;

    Households households;
    Complexes complexes;
    Instant now;
    Person owner;
    GoogleAccount memberAccount;
    Person member;
    long complex;
    ExecutorService pool;
    TestChannel channel;

    @BeforeEach
    void setUp() throws Exception {
        pool = Executors.newFixedThreadPool(2);
        channel = new TestChannel(true);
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

    /** 실패해도 붙잡은 실행을 놓고 끝날 때까지 기다린 뒤, 테스트가 둔 제약과 트리거를 없앤다(다른 테스트와 같은 테이블이다). */
    @AfterEach
    void tearDown() throws InterruptedException {
        channel.release();
        pool.shutdown();
        try {
            assertThat(pool.awaitTermination(TIMEOUT_SECONDS, TimeUnit.SECONDS)).as("남은 스레드가 끝남").isTrue();
        } finally {
            dropTestObstacles();
        }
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
    @DisplayName("009/US3-2 009/FR-009 009/FR-011: 먼저 보내는 사람의 메일이 거절되어도 뒤 사람에게는 가고 다음 실행이 거절된 사람에게만 다시 보내며, 실행마다 만든 수와 보낸 수와 실패한 수가 INFO 한 줄로 남고 할 일이 없으면 남지 않는다")
    void rejectedMailIsRetriedAndEachRunIsLogged(CapturedOutput output) {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        FakeMailServer.willDo(OWNER_EMAIL, Behavior.REJECT);

        expectRunSummary(runLog(output), "알림 발송: 만듦 2, 보냄 1, 실패 1, 건너뜀 0");
        expectMailsAndSent(0, false);

        expectRunSummary(runLog(output), "알림 발송: 만듦 0, 보냄 0, 실패 1, 건너뜀 0");
        expectMailsAndSent(0, false);

        FakeMailServer.willDo(OWNER_EMAIL, Behavior.ACCEPT);
        expectRunSummary(runLog(output), "알림 발송: 만듦 0, 보냄 1, 실패 0, 건너뜀 0");
        expectMailsAndSent(1, true);

        assertThat(runLog(output)).as("할 일이 없는 실행").doesNotContain("알림 발송:");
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

    @Test
    @DisplayName("009/US3-1 009/FR-008 009/SC-003: 보낸 뒤 여러 번 다시 실행해도 한 사람에게 한 통이고 발송 기록은 하나이며 보낸 시각은 첫 실행의 시각이다")
    void repeatedRunsSendOnce() {
        long trade = complexes.changedTrade(complex, "신규", 92000, daysAgo(1));

        Instant firstRanAt = run();
        clock.freezeAt(hoursLater(1));
        run();
        clock.freezeAt(hoursLater(2));
        run();

        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactlyInAnyOrder(OWNER_EMAIL, MEMBER_EMAIL);
        assertThat(complexes.deliveries()).extracting(Delivery::userId, Delivery::tradeId, Delivery::kind, Delivery::sentAt)
                .containsExactlyInAnyOrder(tuple(owner.userId(), trade, "거래 신규", firstRanAt), tuple(member.userId(), trade, "거래 신규", firstRanAt));
    }

    @Test
    @DisplayName("009/FR-009 009/US3-3: 보내지 못한 알림은 만든 지 정확히 3일이면 오고 1마이크로초 넘으면 오지 않으며 보낸 시각이 빈 채 남는다")
    void unsentMailExpiresAfterThreeDays() {
        long trade = complexes.changedTrade(complex, "신규", 92000, daysAgo(4));
        complexes.delivery(owner.userId(), trade, "거래 신규", daysAgo(3), null);
        complexes.delivery(member.userId(), trade, "거래 신규", daysAgo(3).minus(1, ChronoUnit.MICROS), null);
        clock.freezeAt(now);

        run();

        assertThat(FakeMailServer.receivedBy(OWNER_EMAIL)).as("정확히 3일").hasSize(1);
        assertThat(FakeMailServer.receivedBy(MEMBER_EMAIL)).as("3일에서 1마이크로초 넘음").isEmpty();
        assertThat(complexes.deliveries()).extracting(Delivery::userId, Delivery::sentAt)
                .containsExactly(tuple(owner.userId(), now), tuple(member.userId(), null));
    }

    @Test
    @DisplayName("009/FR-009: 만든 시각이 같은 보내지 못한 알림 셋은 큰 번호부터 삽입했어도 번호가 작은 것부터 온다")
    void unsentMailsAreSentInIdOrder() {
        unsentInsertedFromLargestId();

        run();

        assertThat(amounts(FakeMailServer.received())).containsExactly("금액: 10,000만원", "금액: 20,000만원", "금액: 30,000만원");
    }

    @Test
    @DisplayName("009/FR-009 009/FR-011: 번호가 가장 작은 알림의 메일이 거절돼도 뒤의 둘이 번호 순서로 온다")
    void rejectedFirstMailDoesNotBlockTheRest() {
        unsentInsertedFromLargestId();
        FakeMailServer.willDo(OWNER_EMAIL, Behavior.REJECT);

        run();

        assertThat(amounts(FakeMailServer.received())).containsExactly("금액: 20,000만원", "금액: 30,000만원");
        assertThat(complexes.deliveries()).extracting(row -> row.sentAt() != null).containsExactly(false, true, true);
    }

    @Test
    @DisplayName("009/FR-014 009/SC-003: 메일 서버가 본문을 받고 접수 응답을 주지 않으면 시간 제한 안에 실패해 다음 메일이 가고, 다음 실행이 같은 메일을 다시 보낸다")
    void mailWithoutReplyIsSentAgain() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        FakeMailServer.willDo(OWNER_EMAIL, Behavior.NO_REPLY);

        assertTimeoutPreemptively(Duration.ofSeconds(20), this::run);
        expectMailsAndSent(1, false);

        FakeMailServer.willDo(OWNER_EMAIL, Behavior.ACCEPT);
        run();
        expectMailsAndSent(2, true);
    }

    @Test
    @DisplayName("009/FR-006: 보내지 못한 사이에 로그인 이메일이 바뀌면 바뀐 주소로만 온다")
    void changedLoginEmailReceivesTheUnsentMail() throws Exception {
        String changedEmail = "run-member-changed@example.com";
        leaveMemberUnsent();
        assertThat(households.newPerson(memberAccount.withEmail(changedEmail)).userId()).as("이메일이 바뀐 같은 사람").isEqualTo(member.userId());

        run();

        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactly(changedEmail);
    }

    @Test
    @DisplayName("009/FR-010: 보내지 못한 사이에 거래가 수집 결과에서 사라져도 메일은 온다")
    void disappearedTradeIsStillSent() {
        long trade = leaveMemberUnsent();
        jdbc.sql("update trade set same_key_count = 0 where id = :id").param("id", trade).update();
        complexes.history(trade, "사라짐", now);

        run();

        assertThat(amountsSentTo(MEMBER_EMAIL)).containsExactly("금액: 92,000만원");
    }

    @Test
    @DisplayName("009/FR-011 009/US3-6: 두 번째 사람의 발송 기록을 만들다 난 무결성 오류는 실행을 멈추고 첫 행을 남기며, 다음 실행이 남은 행을 만들어 모두 보낸다")
    void errorWhileJudgingStopsTheRun() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        refuseDeliveriesOf(member);

        assertThatThrownBy(this::run).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(complexes.deliveries()).extracting(Delivery::userId, Delivery::sentAt).containsExactly(tuple(owner.userId(), null));
        assertThat(FakeMailServer.received()).isEmpty();

        dropTestObstacles();
        run();
        expectMailsAndSent(1, true);
    }

    @Test
    @DisplayName("009/FR-011: 발송 기록을 만들다 난 외래 키 위반이라도 사용자 외래 키가 아니면 실행을 멈춘다")
    void otherForeignKeyViolationStopsTheRun() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        jdbc.sql("create table test_empty_parent (id bigint primary key)").update();
        jdbc.sql("alter table notification_delivery add constraint test_other_fkey foreign key (user_id) references test_empty_parent (id)").update();

        assertThatThrownBy(this::run).isInstanceOf(DataIntegrityViolationException.class);

        assertThat(complexes.deliveries()).isEmpty();
        assertThat(FakeMailServer.received()).isEmpty();
    }

    @Test
    @DisplayName("009/FR-011 009/US3-6: 메일이 간 뒤 보낸 시각을 기록하다 오류가 나면 그 행만 보낸 시각이 비고 다음 메일이 가며, 다음 실행이 그 행만 다시 보낸다")
    void errorWhileRecordingSentAtLeavesOnlyThatRow(CapturedOutput output) {
        long trade = complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        long first = complexes.delivery(owner.userId(), trade, "거래 신규", now, null);
        complexes.delivery(member.userId(), trade, "거래 신규", now, null);
        jdbc.sql("""
                create function test_refuse_sent_at() returns trigger language plpgsql as $$
                begin
                    if old.id = tg_argv[0]::bigint then raise exception 'test: sent_at refused'; end if;
                    return new;
                end $$""").update();
        jdbc.sql("create trigger test_refuse_sent_at before update of sent_at on notification_delivery for each row"
                + " execute function test_refuse_sent_at('" + first + "')").update();
        int logStart = output.getAll().length();

        run();

        expectMailsAndSent(1, false);
        String log = logSince(logStart, output);
        expectDeliveryFailure(log, first);
        expectRunSummary(log, "알림 발송: 만듦 0, 보냄 1, 실패 1, 건너뜀 0");
        assertThat(log).as("예외는 클래스 이름만 남긴다").doesNotContain("sent_at refused");

        dropTestObstacles();
        run();
        expectMailsAndSent(2, true);
    }

    @Test
    @DisplayName("009/FR-011 009/US3-6: 보낼 거래를 읽다 오류가 나면 그 행만 보낸 시각이 비고 다음 메일이 가며, 다음 실행이 그 행만 보낸다")
    void errorWhileReadingTheTradeLeavesOnlyThatRow(CapturedOutput output) {
        long unreadable = complexes.changedTrade(complex, "신규", 80000, daysAgo(4));
        long first = complexes.delivery(owner.userId(), unreadable, "거래 신규", now, null);
        complexes.delivery(member.userId(), complexes.changedTrade(complex, "신규", 92000, daysAgo(4)), "거래 신규", now, null);
        int logStart = output.getAll().length();

        newRun(mailChannel, failingOnce(unreadable)).run();

        expectMailsAndSent(0, false);
        expectDeliveryFailure(logSince(logStart, output), first);

        run();
        expectMailsAndSent(1, true);
    }

    @Test
    @DisplayName("009/FR-012 009/US3-7: 앞 실행이 보내는 동안 시작한 실행은 행을 만들지도 보내지도 않고 끝나며, 앞 실행이 끝나면 발송 호출이 모두 한 번이고 보낸 시각이 있다")
    void overlappingRunDoesNothing() throws Exception {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        Future<?> firstRun = startHeldRun();
        complexes.changedTrade(complex, "신규", 80000, daysAgo(1));

        newRun(channel, lookup).run();

        assertThat(channel.sent()).as("붙잡힌 첫 발송뿐").hasSize(1);
        assertThat(complexes.deliveries()).as("첫 실행이 만든 두 행뿐").hasSize(2).allMatch(row -> row.sentAt() == null);

        finish(firstRun);
        assertThat(channel.sent()).extracting(NotificationMessage::deliveryId)
                .containsExactlyElementsOf(complexes.deliveries().stream().map(Delivery::id).toList());
        assertThat(complexes.deliveries()).hasSize(2).allMatch(row -> row.sentAt() != null);
    }

    @Test
    @DisplayName("009/FR-010 009/FR-021: 메일을 보내는 동안 그 수신자의 가구 나가기와 탈퇴는 기다리지 않고 끝난다")
    void leavingAndWithdrawingDoNotWaitForSending() throws Exception {
        complexes.delivery(member.userId(), complexes.changedTrade(complex, "신규", 92000, daysAgo(4)), "거래 신규", now, null);
        Future<?> run = startHeldRun();
        assertThat(channel.sent()).extracting(NotificationMessage::userId).containsExactly(member.userId());

        assertThat(pool.submit(this::leaveMember).get(5, TimeUnit.SECONDS)).isEqualTo(204);
        assertThat(pool.submit(this::withdrawMember).get(5, TimeUnit.SECONDS)).isEqualTo(204);

        assertThat(run.isDone()).as("아직 보내는 중").isFalse();
        finish(run);
    }

    @Test
    @DisplayName("009/FR-010: 앞 메일을 보내는 동안 뒤 메일의 수신자가 가구를 나가면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void leavingWhileAnEarlierMailIsSent() throws Exception {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        Future<?> run = startHeldRun();

        assertThat(leaveMember()).isEqualTo(204);

        finish(run);
        expectOnlyOwnerSent();
    }

    @Test
    @DisplayName("009/FR-010: 앞 메일을 보내는 동안 뒤 메일의 수신자가 거래 알림을 끄면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void turningOffWhileAnEarlierMailIsSent() throws Exception {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        Future<?> run = startHeldRun();

        settings.save(member.userId(), false);

        finish(run);
        expectOnlyOwnerSent();
    }

    @Test
    @DisplayName("009/FR-012: 실행하는 동안 하나인 권고 잠금은 정상으로 끝난 뒤에도 예외로 멈춘 뒤에도 남지 않는다")
    void advisoryLockIsReleased() throws Exception {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        Future<?> run = startHeldRun();
        assertThat(advisoryLocks()).as("보내는 동안").isEqualTo(1);
        finish(run);
        assertThat(advisoryLocks()).as("정상으로 끝난 뒤").isZero();

        complexes.changedTrade(complex, "신규", 80000, daysAgo(1));
        refuseDeliveriesOf(member);
        assertThatThrownBy(this::run).isInstanceOf(DataIntegrityViolationException.class);
        assertThat(advisoryLocks()).as("예외로 멈춘 뒤").isZero();
    }

    @Test
    @DisplayName("009/FR-011 009/FR-012: 판정하다 오류가 나면서 잠금의 연결까지 끊겨도 원래 오류가 드러나고, 다음 실행은 다시 잠금을 얻어 보낸다")
    void lostLockConnectionKeepsTheOriginalError() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        IllegalStateException original = new IllegalStateException("거래 변경을 읽지 못함");
        TradeChangeSource disconnecting = at -> {
            // 연결이 끝날 때까지 5초까지 기다리고, 끝났으면 참이다
            assertThat(jdbc.sql("select pg_terminate_backend(l.pid, 5000)" + FROM_ADVISORY_LOCKS).query(Boolean.class).list())
                    .as("끊은 잠금의 연결").containsExactly(true);
            throw original;
        };

        assertThatThrownBy(newRun(disconnecting, mailChannel, lookup)::run).isSameAs(original);

        run();
        expectMailsAndSent(1, true);
    }

    @Test
    @DisplayName("009/FR-013 009/US3-10: 채널이 준비되지 않은 실행은 행을 만들지도 보내지도 않고, 준비된 뒤의 실행에서 3일 안에 수집된 거래가 간다")
    void unreadyChannelCreatesNothing() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(2));
        TestChannel unready = new TestChannel(false);

        newRun(unready, lookup).run();

        assertThat(complexes.deliveries()).isEmpty();
        assertThat(unready.sent()).isEmpty();

        run();
        expectMailsAndSent(1, true);
    }

    /** 준비 여부를 정하고 발송 호출을 기록하는 채널. 첫 발송은 release까지 붙잡고, 보내기는 늘 성공한다. */
    private static final class TestChannel implements NotificationChannel {

        private final boolean ready;
        private final List<NotificationMessage> sent = new CopyOnWriteArrayList<>();
        private final AtomicBoolean first = new AtomicBoolean(true);
        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        TestChannel(boolean ready) {
            this.ready = ready;
        }

        @Override
        public boolean ready() {
            return ready;
        }

        @Override
        public boolean send(NotificationMessage message) {
            sent.add(message);
            if (first.compareAndSet(true, false)) {
                entered.countDown();
                await(released);
            }
            return true;
        }

        List<NotificationMessage> sent() {
            return sent;
        }

        void awaitFirstSend() {
            await(entered);
        }

        void release() {
            released.countDown();
        }

        private static void await(CountDownLatch latch) {
            try {
                if (!latch.await(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("기다린 일이 일어나지 않았다");
                }
            } catch (InterruptedException e) {
                throw new IllegalStateException(e);
            }
        }
    }

    private NotificationRun newRun(NotificationChannel channel, AlertLookup lookup) {
        return newRun(source, channel, lookup);
    }

    private NotificationRun newRun(TradeChangeSource source, NotificationChannel channel, AlertLookup lookup) {
        Deliveries deliveries = new Deliveries(jdbc, clock, channel, lookup);
        return new NotificationRun(channel, source, new TradeAlertJudge(lookup, deliveries), deliveries, clock, dataSource);
    }

    /** channel로 만든 실행을 다른 스레드에서 시작하고 첫 발송에서 붙잡힐 때까지 기다린다. */
    private Future<?> startHeldRun() {
        Future<?> run = pool.submit(newRun(channel, lookup)::run);
        channel.awaitFirstSend();
        return run;
    }

    /** 붙잡은 발송을 놓고 실행이 예외 없이 끝날 때까지 기다린다. */
    private void finish(Future<?> run) throws Exception {
        channel.release();
        run.get(TIMEOUT_SECONDS, TimeUnit.SECONDS);
    }

    private void expectOnlyOwnerSent() {
        assertThat(channel.sent()).extracting(NotificationMessage::userId).containsExactly(owner.userId());
        assertThat(complexes.deliveries()).extracting(Delivery::userId, row -> row.sentAt() != null)
                .containsExactly(tuple(owner.userId(), true), tuple(member.userId(), false));
    }

    private int leaveMember() throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/household/membership"), member)).andReturn().getResponse().getStatus();
    }

    private int withdrawMember() throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/me"), member)).andReturn().getResponse().getStatus();
    }

    /** 이 거래를 처음 읽을 때 한 번만 실패하고 나머지는 주입받은 조회에 맡긴다. */
    private AlertLookup failingOnce(long unreadableTradeId) {
        AtomicBoolean failed = new AtomicBoolean();
        return new AlertLookup() {
            @Override
            public List<Recipient> recipients(long complexId) {
                return lookup.recipients(complexId);
            }

            @Override
            public TradeDetail trade(long tradeId) {
                if (tradeId == unreadableTradeId && failed.compareAndSet(false, true)) {
                    throw new IllegalStateException("거래를 읽지 못함");
                }
                return lookup.trade(tradeId);
            }

            @Override
            public byte[] loginEmail(long userId) {
                return lookup.loginEmail(userId);
            }
        };
    }

    /** 하루 전에 수집된 거래의 메일이 member에게만 거절된 상태. 메일 서버를 되살려 받은 메일은 비어 있다. 거래 번호를 준다. */
    private long leaveMemberUnsent() {
        long trade = complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        FakeMailServer.willDo(MEMBER_EMAIL, Behavior.REJECT);
        run();
        assertThat(complexes.deliveries()).extracting(Delivery::userId, row -> row.sentAt() != null)
                .containsExactly(tuple(owner.userId(), true), tuple(member.userId(), false));
        FakeMailServer.reset();
        return trade;
    }

    /** 만든 시각이 같은 보내지 못한 알림 셋을 번호가 큰 것부터 삽입한다. 번호 순서로 owner 10,000만원, member 20,000만원, member 30,000만원이다. */
    private void unsentInsertedFromLargestId() {
        List<Long> ids = jdbc.sql("select nextval('notification_delivery_id_seq') from generate_series(1, 3)").query(Long.class).list();
        for (int i = 2; i >= 0; i--) {
            long trade = complexes.changedTrade(complex, "신규", 10000 * (i + 1), daysAgo(4));
            jdbc.sql("insert into notification_delivery (id, user_id, kind, trade_id, created_at)"
                            + " values (:id, :user, '거래 신규', :trade, cast(:created as timestamptz))")
                    .param("id", ids.get(i)).param("user", (i == 0 ? owner : member).userId()).param("trade", trade)
                    .param("created", daysAgo(1).toString()).update();
        }
    }

    /** 이 사람의 발송 기록 삽입을 거절하는 제약. 이미 있는 행은 보지 않는다. */
    private void refuseDeliveriesOf(Person person) {
        jdbc.sql("alter table notification_delivery add constraint test_refuse_user check (user_id <> " + person.userId() + ") not valid").update();
    }

    /** 테스트가 notification_delivery에 둔 제약, 트리거, 함수, 테이블을 없앤다. 없으면 아무것도 하지 않는다. */
    private void dropTestObstacles() {
        jdbc.sql("drop trigger if exists test_refuse_sent_at on notification_delivery").update();
        jdbc.sql("drop function if exists test_refuse_sent_at()").update();
        jdbc.sql("alter table notification_delivery drop constraint if exists test_refuse_user").update();
        jdbc.sql("alter table notification_delivery drop constraint if exists test_other_fkey").update();
        jdbc.sql("drop table if exists test_empty_parent").update();
    }

    private long advisoryLocks() {
        return jdbc.sql("select count(*)" + FROM_ADVISORY_LOCKS).query(Long.class).single();
    }

    /** 실행하고 그 실행의 로그만 준다. */
    private String runLog(CapturedOutput output) {
        int logStart = output.getAll().length();
        run();
        return logSince(logStart, output);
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
        return amounts(FakeMailServer.receivedBy(email));
    }

    /** 받은 순서로 메일마다 금액 줄. */
    private static List<String> amounts(List<Mail> mails) {
        return mails.stream().flatMap(mail -> mail.body().lines()).filter(line -> line.startsWith("금액: ")).toList();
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
