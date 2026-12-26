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
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;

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

import estate.listing.domain.ListingColumns;
import estate.notification.application.Deliveries;
import estate.notification.application.NotificationRun;
import estate.notification.application.NotificationSettings;
import estate.notification.application.TradeAlertJudge;
import estate.notification.application.VisitAlertJudge;
import estate.notification.port.AlertLookup;
import estate.notification.port.NotificationChannel;
import estate.notification.port.NotificationMessage;
import estate.notification.port.Recipient;
import estate.notification.port.TradeChangeSource;
import estate.notification.port.TradeDetail;
import estate.notification.port.VisitAlertMessage;
import estate.notification.port.VisitDetail;
import estate.notification.port.VisitTarget;
import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.Complexes.VisitDelivery;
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
 * 방문 일시가 있는 매물의 알림이 사람마다 고른 시점에 가는 시나리오(010 US1)와 방문 알림과 시점을 바꿔 저장한 뒤의 발송(010 US2), 일정이나 조건이 바뀌거나 발송이 실패한 뒤의 발송(010 US3)도 본다.
 * 준비한 상태: 엿새 전부터 모든 조건을 만족하는 owner와 member가 있는 가구와 그 관심 단지 하나.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class NotificationRunTest {

    static final String OWNER_EMAIL = "run-owner@example.com";
    static final String MEMBER_EMAIL = "run-member@example.com";
    static final long TIMEOUT_SECONDS = 30;
    /** 보내는 동안 바꿀 둘째 행의 방문까지 남은 시간. 고를 수 있는 시점 3과 24의 사이다. */
    static final int SECOND_VISIT_HOURS = 16;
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
    @Autowired
    ListingColumns columns;

    Households households;
    Complexes complexes;
    Instant now;
    Person owner;
    GoogleAccount memberAccount;
    Person member;
    long household;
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
        household = households.createHousehold(owner);
        memberAccount = account(MEMBER_EMAIL);
        member = households.newPerson(memberAccount);
        households.accept(member, households.invite(owner, 3));
        for (Person person : List.of(owner, member)) {
            households.receivesSince(person, daysAgo(6));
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
        settings.save(member.userId(), false, true, 24);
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
        settings.save(member.userId(), false, true, 24);
        complexes.changedTrade(complex, "신규", 80000, hoursLater(2));
        clock.freezeAt(hoursLater(3));
        settings.save(member.userId(), true, true, 24);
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
        settings.save(member.userId(), true, true, 24);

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

        settings.save(member.userId(), false, true, 24);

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

    @Test
    @DisplayName("010/US1-1 010/US1-9 010/FR-006 010/SC-002: 설정을 바꾸지 않은 구성원 둘에게 방문 24시간 전이 되기 전에는 메일도 발송 기록도 없고, 된 뒤의 실행에서 로그인 이메일로 단지 이름, 방문 일시, 매물 상세 링크가 있는 메일이 한 통씩 간다")
    void visitAlertGoesToEveryMemberADayBefore(CapturedOutput output) {
        Instant visitAt = visitTime(30);
        long listing = visit(visitAt);

        clock.freezeAt(visitAt.minus(Duration.ofHours(24)).minus(Duration.ofMinutes(1)));
        run();

        assertThat(FakeMailServer.received()).as("고른 시점 전").isEmpty();
        assertThat(complexes.visitDeliveries()).as("고른 시점 전").isEmpty();

        Instant ranAt = visitAt.minus(Duration.ofHours(24)).plus(Duration.ofMinutes(1));
        clock.freezeAt(ranAt);
        expectRunSummary(runLog(output), "알림 발송: 만듦 2, 보냄 2, 실패 0, 건너뜀 0");

        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactlyInAnyOrder(OWNER_EMAIL, MEMBER_EMAIL);
        assertThat(FakeMailServer.received()).allSatisfy(mail -> assertThat(mail.body())
                .contains("예시마을 1단지", Complexes.visitAtText(visitAt))
                .containsPattern("https://example\\.com/complexes/" + complex + "/listings/" + listing + "(?!\\d)"));
        assertThat(complexes.visitDeliveries())
                .extracting(VisitDelivery::userId, VisitDelivery::listingId, VisitDelivery::visitAt, VisitDelivery::sentAt)
                .containsExactlyInAnyOrder(tuple(owner.userId(), listing, visitAt, ranAt), tuple(member.userId(), listing, visitAt, ranAt));

        assertThat(runLog(output)).as("할 일이 없는 실행").doesNotContain("알림 발송:");
    }

    @Test
    @DisplayName("010/US1-2: 같은 방문 일정이 이틀 전을 고른 사람에게는 48시간 전 뒤의 실행에서, 3시간 전을 고른 사람에게는 3시간 전 뒤의 실행에서 온다")
    void eachMemberIsAlertedAtTheirOwnLeadTime() {
        households.visitAlert(owner, true, 48);
        households.visitAlert(member, true, 3);
        Instant visitAt = visitTime(60);
        visit(visitAt);

        clock.freezeAt(visitAt.minus(Duration.ofHours(48)).plus(Duration.ofMinutes(1)));
        run();
        assertThat(FakeMailServer.received()).extracting(Mail::recipient).as("48시간 전 뒤").containsExactly(OWNER_EMAIL);

        clock.freezeAt(visitAt.minus(Duration.ofHours(3)).plus(Duration.ofMinutes(1)));
        run();
        assertThat(FakeMailServer.received()).extracting(Mail::recipient).as("3시간 전 뒤").containsExactly(OWNER_EMAIL, MEMBER_EMAIL);
    }

    @Test
    @DisplayName("010/US1-4 010/FR-003: 방문 일시까지 24시간보다 적게 남은 일정은 다음 실행에서 오고, 이미 지난 방문 일시는 메일도 발송 기록도 없다")
    void lateVisitIsSentAndPastVisitIsNot() {
        visit(visitTime(-1));
        long upcoming = visit(visitTime(5));

        run();

        expectOnlyAlertedOf(upcoming);
    }

    @Test
    @DisplayName("010/US1-5: 고른 시점에 멈춰 있다가 방문 일시 전에 처음 실행하면 메일이 오고, 방문 일시가 된 뒤에 처음 실행한 일정은 메일도 발송 기록도 없다")
    void firstRunAfterTheLeadTime() {
        Instant visitAt = visitTime(30);
        visit(visitAt.minus(Duration.ofHours(3)));
        long upcoming = visit(visitAt);

        clock.freezeAt(visitAt.minus(Duration.ofHours(2)));
        run();

        expectOnlyAlertedOf(upcoming);
    }

    @Test
    @DisplayName("010/US1-8 010/FR-004: 고른 시점이 지난 뒤 가구에 들어온 구성원과, 그 뒤에 단지를 뺐다 다시 추가한 가구의 구성원에게 메일이 온다")
    void joiningAndAddingAgainAfterTheLeadTime() throws Exception {
        String newcomerEmail = "run-newcomer@example.com";
        long listing = visit(visitTime(5));
        // 가구는 두 명까지라 member가 나간 자리에 들어온다
        assertThat(leaveMember()).isEqualTo(204);
        households.accept(households.newPerson(account(newcomerEmail)), households.invite(owner, 3));
        Complexes.removeInterest(mvc, owner, complex);
        Complexes.addInterest(mvc, owner, complex);

        run();

        for (String email : List.of(OWNER_EMAIL, newcomerEmail)) {
            assertThat(FakeMailServer.visitAlertListings(email)).as(email).containsExactly(listing);
        }
    }

    @Test
    @DisplayName("010/US1-10: 상태가 보류, 포기, 계약인 매물의 방문 알림도 온다")
    void listingStatusDoesNotMatter() {
        List<Long> listings = List.of(visit(visitTime(5), "보류"), visit(visitTime(5), "포기"), visit(visitTime(5), "계약"));

        run();

        assertThat(FakeMailServer.visitAlertListings(OWNER_EMAIL)).containsExactlyInAnyOrderElementsOf(listings);
    }

    @Test
    @DisplayName("010/US1-11: 같은 단지의 매물 둘을 같은 시각에 방문하면 한 사람에게 매물마다 한 통씩 두 통이 오고 링크가 서로 다르다")
    void eachListingIsItsOwnMail() {
        long first = visit(visitTime(5));
        long second = visit(visitTime(5));

        run();

        assertThat(FakeMailServer.visitAlertListings(OWNER_EMAIL)).containsExactlyInAnyOrder(first, second);
    }

    @Test
    @DisplayName("010/FR-002: 이틀 전을 고른 사람에게는 정확히 48시간 뒤인 방문의 메일이 온다")
    void visitExactlyTwoDaysAheadIsSent() {
        households.visitAlert(owner, true, 48);
        Instant visitAt = visitTime(50);
        long listing = visit(visitAt);

        clock.freezeAt(visitAt.minus(Duration.ofHours(48)));
        run();

        assertThat(FakeMailServer.visitAlertListings(OWNER_EMAIL)).containsExactly(listing);
    }

    @Test
    @DisplayName("010/FR-011: 한 실행이 거래 알림을 방문 알림보다 먼저 정해, 거래 알림의 번호가 더 작고 메일도 먼저 도착한다")
    void tradeAlertsComeBeforeVisitAlerts() {
        visit(visitTime(5));
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));

        run();

        assertThat(complexes.deliveries()).hasSize(2);
        assertThat(complexes.visitDeliveries()).hasSize(2);
        assertThat(complexes.deliveries().getLast().id()).isLessThan(complexes.visitDeliveries().getFirst().id());
        assertThat(FakeMailServer.received()).extracting(mail -> mail.subject().startsWith("[방문 알림]"))
                .containsExactly(false, false, true, true);
    }

    @Test
    @DisplayName("010/US2-2: 한 사람만 방문 알림을 끄면 그 사람에게는 거래 알림만 오고 같은 가구의 다른 구성원에게는 거래 알림과 방문 알림이 온다")
    void turnedOffVisitAlertLeavesTheTradeAlert() {
        settings.save(member.userId(), true, false, 24);
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        long listing = visit(visitTime(5));

        run();

        assertThat(FakeMailServer.receivedBy(MEMBER_EMAIL)).as("끈 구성원의 메일").hasSize(1);
        assertThat(amountsSentTo(MEMBER_EMAIL)).containsExactly("금액: 92,000만원");
        assertThat(FakeMailServer.receivedBy(OWNER_EMAIL)).as("켜 둔 구성원의 메일").hasSize(2);
        assertThat(amountsSentTo(OWNER_EMAIL)).containsExactly("금액: 92,000만원");
        assertThat(FakeMailServer.visitAlertListings(OWNER_EMAIL)).containsExactly(listing);
    }

    @Test
    @DisplayName("010/US2-3: 하루 전에서 3시간 전으로 바꿔 저장하면 24시간 전 뒤의 실행에는 메일도 발송 기록도 없고 3시간 전 뒤의 실행에서 온다")
    void changedLeadTimeIsUsed() {
        Instant visitAt = visitTime(30);
        long listing = visit(visitAt);
        settings.save(member.userId(), true, true, 3);

        clock.freezeAt(visitAt.minus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        run();
        assertThat(FakeMailServer.visitAlertListings(OWNER_EMAIL)).as("하루 전을 그대로 둔 구성원").containsExactly(listing);
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("24시간 전 뒤").isEmpty();
        assertThat(visitDeliveriesOf(member)).as("24시간 전 뒤").isEmpty();

        clock.freezeAt(visitAt.minus(Duration.ofHours(3)).plus(Duration.ofMinutes(1)));
        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("3시간 전 뒤").containsExactly(listing);
    }

    @Test
    @DisplayName("010/US2-5: 방문 알림을 끈 동안 고른 시점이 지난 방문은 끈 동안의 실행에는 오지 않고 방문 일시 전에 켠 뒤의 실행에서 온다")
    void turningOnAfterTheLeadTime() {
        long listing = visit(visitTime(5));
        settings.save(member.userId(), true, false, 24);

        run();
        assertThat(FakeMailServer.visitAlertListings(OWNER_EMAIL)).as("켜 둔 구성원").containsExactly(listing);
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("끈 동안").isEmpty();

        settings.save(member.userId(), true, true, 24);
        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("켠 뒤").containsExactly(listing);
    }

    @Test
    @DisplayName("010/US2-6: 거래가 수집된 뒤 방문 알림 시점만 바꿔 저장해도 그 거래의 메일은 온다")
    void changingTheLeadTimeKeepsTheTradeMail() {
        complexes.changedTrade(complex, "신규", 92000, daysAgo(1));
        clock.freezeAt(hoursLater(1));
        settings.save(member.userId(), true, true, 3);

        run();

        assertThat(amountsSentTo(MEMBER_EMAIL)).containsExactly("금액: 92,000만원");
    }

    @Test
    @DisplayName("010/US2-7 010/FR-008: 방문 알림을 보낸 뒤 시점을 이틀 전으로, 다시 3시간 전으로 바꿔도 같은 방문의 메일은 다시 오지 않고 발송 기록은 하나다")
    void changingTheLeadTimeAfterSendingDoesNotResend() {
        Instant visitAt = visitTime(30);
        long listing = visit(visitAt);
        clock.freezeAt(visitAt.minus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("시점을 바꾸기 전").containsExactly(listing);

        settings.save(member.userId(), true, true, 48);
        settings.save(member.userId(), true, true, 3);
        clock.freezeAt(visitAt.minus(Duration.ofHours(3)).plus(Duration.ofMinutes(1)));
        run();

        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("시점을 바꾼 뒤").containsExactly(listing);
        assertThat(visitDeliveriesOf(member)).hasSize(1);
    }

    @Test
    @DisplayName("010/US2-8 010/US3-4 010/FR-002 010/FR-009 010/FR-010: 이틀 전으로 만든 알림을 보내지 못한 사이 3시간 전으로 늦추면 그 전의 실행에는 오지 않고 3시간 전 뒤의 실행에서 같은 발송 기록으로 한 통 온다")
    void postponedLeadTimeHoldsTheUnsentAlert() {
        // 방문까지 24시간보다 적게 남아야, 지금 설정의 시점 대신 기본값 24를 보는 구현이 바로 보내 드러난다
        Instant visitAt = visitTime(20);
        long listing = visit(visitAt);
        settings.save(member.userId(), true, true, 48);
        FakeMailServer.willDo(MEMBER_EMAIL, Behavior.REJECT);
        run();
        assertThat(visitDeliveriesOf(member)).as("보내지 못한 발송 기록").singleElement().extracting(VisitDelivery::sentAt).isNull();
        long unsent = visitDeliveriesOf(member).getFirst().id();
        settings.save(member.userId(), true, true, 3);
        FakeMailServer.reset();

        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("3시간 전이 되기 전").isEmpty();

        Instant ranAt = visitAt.minus(Duration.ofHours(3)).plus(Duration.ofMinutes(1));
        clock.freezeAt(ranAt);
        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("3시간 전 뒤").containsExactly(listing);
        assertThat(visitDeliveriesOf(member)).extracting(VisitDelivery::id, VisitDelivery::sentAt).containsExactly(tuple(unsent, ranAt));
    }

    @Test
    @DisplayName("010/US2-8: 3시간 전을 고른 사람이 이틀 전으로 앞당겨 고른 시점이 이미 지났으면 다음 실행에서 온다")
    void advancedLeadTimeIsSentOnTheNextRun() {
        settings.save(member.userId(), true, true, 3);
        long listing = visit(visitTime(30));

        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("앞당기기 전").isEmpty();

        settings.save(member.userId(), true, true, 48);
        run();
        assertThat(FakeMailServer.visitAlertListings(MEMBER_EMAIL)).as("앞당긴 뒤").containsExactly(listing);
    }

    @Test
    @DisplayName("010/US3-1 010/SC-003: 방문 알림을 보낸 뒤 여러 번 다시 실행해도 한 사람에게 한 통이고 발송 기록은 하나이며 보낸 시각은 첫 실행의 시각이다")
    void repeatedRunsSendTheVisitOnce() {
        Instant visitAt = visitTime(5);
        long listing = visit(visitAt);

        Instant firstRanAt = run();
        clock.freezeAt(hoursLater(1));
        run();
        clock.freezeAt(hoursLater(2));
        run();

        expectVisitMails(visitAt);
        assertThat(complexes.visitDeliveries())
                .extracting(VisitDelivery::userId, VisitDelivery::listingId, VisitDelivery::visitAt, VisitDelivery::sentAt)
                .containsExactlyInAnyOrder(tuple(owner.userId(), listing, visitAt, firstRanAt), tuple(member.userId(), listing, visitAt, firstRanAt));
    }

    @Test
    @DisplayName("010/US3-2 010/FR-008: 방문 알림을 보낸 뒤 방문 일시를 이틀 뒤로 바꾸면 새 고른 시점 전의 실행에는 오지 않고 뒤의 실행에서 새 일시가 적힌 메일이 한 통 온다")
    void changedVisitIsAlertedAtItsOwnLeadTime() {
        Instant first = visitTime(5);
        long listing = visit(first);
        run();
        expectVisitMails(first);

        Instant changed = first.plus(Duration.ofDays(2));
        complexes.visitAt(listing, changed);
        clock.freezeAt(changed.minus(Duration.ofHours(24)).minus(Duration.ofMinutes(1)));
        run();
        expectVisitMails(first);

        clock.freezeAt(changed.minus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        run();
        expectVisitMails(first, changed);
    }

    @Test
    @DisplayName("010/US3-2 010/FR-008: 바꾼 방문 일시의 알림까지 보낸 뒤 아직 지나지 않은 처음 방문 일시로 되돌려도 처음 일시의 메일은 다시 오지 않는다")
    void restoredVisitIsNotSentAgain() {
        // 두 일시 모두 고른 시점이 지났고 방문 전이라, 되돌린 일시를 막는 것은 이미 보낸 발송 기록뿐이다
        Instant first = visitTime(20);
        Instant changed = visitTime(22);
        long listing = visit(first);
        run();
        complexes.visitAt(listing, changed);
        run();
        expectVisitMails(first, changed);

        complexes.visitAt(listing, first);
        run();

        expectVisitMails(first, changed);
        assertThat(visitDeliveriesOf(member)).extracting(VisitDelivery::visitAt).containsExactly(first, changed);
    }

    @Test
    @DisplayName("010/US3-3: 보내지 못한 사이에 방문 일시를 바꾸면 앞의 일시가 적힌 메일은 없고 새 일시의 메일만 한 통 온다")
    void changedVisitReplacesTheUnsentAlert() {
        long listing = visit(visitTime(20));
        leaveVisitsUnsent();
        // 바꾼 일시도 고른 시점이 지난 값이라, 방문 일시를 비교하지 않는 구현은 앞의 행까지 보낸다
        Instant changed = visitTime(22);
        complexes.visitAt(listing, changed);

        run();

        expectVisitMails(changed);
    }

    @Test
    @DisplayName("010/FR-008 010/FR-002: 보내지 못한 방문 일시를 바꾼 채 실행한 뒤 되돌리면 다음 실행에서 같은 발송 기록으로 한 통 온다")
    void restoredUnsentVisitIsSent() {
        Instant visitAt = visitTime(20);
        long listing = visit(visitAt);
        leaveVisitsUnsent();
        List<Long> unsent = complexes.visitDeliveries().stream().map(VisitDelivery::id).toList();
        // 바꾼 일시는 고른 시점 전이라, 이 실행은 처음 일시의 행을 건너뛰기만 한다
        complexes.visitAt(listing, visitTime(40));
        run();
        expectVisitMails();

        complexes.visitAt(listing, visitAt);
        run();

        expectVisitMails(visitAt);
        assertThat(complexes.visitDeliveries()).extracting(VisitDelivery::id).containsExactlyElementsOf(unsent);
    }

    @Test
    @DisplayName("010/FR-008 010/FR-002: 고른 시점 전에 방문 일시를 바꿨다가 되돌리면 그 실행에는 오지 않고 고른 시점 뒤의 실행에서 한 통 온다")
    void restoredVisitBeforeTheLeadTime() {
        Instant visitAt = visitTime(30);
        long listing = visit(visitAt);
        complexes.visitAt(listing, visitTime(40));
        complexes.visitAt(listing, visitAt);

        expectVisitMailsOnlyAfterLeadTime(visitAt);
    }

    @Test
    @DisplayName("010/US3-4 010/FR-009: 거절하던 메일 서버가 방문 일시 전에 되살아나면 다음 실행에서 한 통 온다")
    void unsentVisitIsSentWhenTheServerRecovers() {
        Instant visitAt = visitTime(5);
        visit(visitAt);
        leaveVisitsUnsent();

        clock.freezeAt(hoursLater(4));
        run();

        expectVisitMails(visitAt);
        assertThat(complexes.visitDeliveries()).hasSize(2).allMatch(row -> row.sentAt() != null);
    }

    @Test
    @DisplayName("010/US3-4 010/FR-009 010/FR-002: 거절하던 메일 서버가 방문 일시가 된 뒤에 되살아나면 메일이 오지 않고 보낸 시각이 빈 채 남으며, 지난 방문은 실행의 요약 로그도 남기지 않는다")
    void unsentVisitExpiresAtTheVisit(CapturedOutput output) {
        Instant visitAt = visitTime(5);
        visit(visitAt);
        leaveVisitsUnsent();

        clock.freezeAt(visitAt.plus(Duration.ofMinutes(1)));
        String log = runLog(output);

        expectVisitMails();
        assertThat(complexes.visitDeliveries()).hasSize(2).allMatch(row -> row.sentAt() == null);
        assertThat(log).as("할 일이 없는 실행").doesNotContain("알림 발송:");
    }

    @Test
    @DisplayName("010/FR-009: 보내지 못한 거래 알림과 방문 알림은 종류와 방문 일시에 관계없이 번호가 작은 것부터 온다")
    void unsentVisitAndTradeAlertsAreSentInIdOrder() {
        Instant later = visitTime(6);
        Instant sooner = visitTime(5);
        complexes.visitDelivery(member.userId(), visit(later), later, now, null);
        complexes.delivery(member.userId(), complexes.changedTrade(complex, "신규", 92000, daysAgo(4)), "거래 신규", now, null);
        complexes.visitDelivery(member.userId(), visit(sooner), sooner, now, null);

        run();

        assertThat(FakeMailServer.receivedBy(MEMBER_EMAIL).stream().flatMap(mail -> mail.body().lines())
                .filter(line -> line.startsWith("방문 일시: ") || line.startsWith("금액: ")))
                .containsExactly(visitLine(later), "금액: 92,000만원", visitLine(sooner));
    }

    @Test
    @DisplayName("010/US3-6: 고른 시점이 된 뒤 보내지 못한 사이에 방문 알림을 껐다 켜면 다음 실행에서 한 통 온다")
    void turnedOffAndOnWhileUnsent() {
        Instant visitAt = visitTime(5);
        visit(visitAt);
        leaveVisitsUnsent();
        turnVisitAlertOffAndOn();

        run();

        expectVisitMails(visitAt);
    }

    @Test
    @DisplayName("010/US3-6: 고른 시점이 된 뒤 보내지 못한 사이에 단지를 뺐다 다시 추가하면 다음 실행에서 한 통 온다")
    void interestRemovedAndAddedWhileUnsent() throws Exception {
        Instant visitAt = visitTime(5);
        visit(visitAt);
        leaveVisitsUnsent();
        Complexes.removeInterest(mvc, owner, complex);
        Complexes.addInterest(mvc, owner, complex);

        run();

        expectVisitMails(visitAt);
    }

    @Test
    @DisplayName("010/US3-6: 고른 시점이 된 뒤 보내지 못한 사이에 같은 가구를 나갔다 다시 들어오면 다음 실행에서 한 통 온다")
    void leftAndJoinedAgainWhileUnsent() throws Exception {
        Instant visitAt = visitTime(5);
        visit(visitAt);
        leaveVisitsUnsent();
        assertThat(leaveMember()).isEqualTo(204);
        households.accept(member, households.invite(owner, 3));

        run();

        expectVisitMails(visitAt);
    }

    @Test
    @DisplayName("010/US3-6 010/FR-002: 고른 시점 전에 방문 알림을 껐다 켜면 그 실행에는 메일도 발송 기록도 없고 고른 시점 뒤의 실행에서 한 통 온다")
    void turnedOffAndOnBeforeTheLeadTime() {
        Instant visitAt = visitTime(30);
        visit(visitAt);
        turnVisitAlertOffAndOn();

        expectVisitMailsOnlyAfterLeadTime(visitAt);
    }

    @Test
    @DisplayName("010/US3-6 010/FR-002: 고른 시점 전에 단지를 뺐다 다시 추가하면 그 실행에는 메일도 발송 기록도 없고 고른 시점 뒤의 실행에서 한 통 온다")
    void interestRemovedAndAddedBeforeTheLeadTime() throws Exception {
        Instant visitAt = visitTime(30);
        visit(visitAt);
        Complexes.removeInterest(mvc, owner, complex);
        Complexes.addInterest(mvc, owner, complex);

        expectVisitMailsOnlyAfterLeadTime(visitAt);
    }

    @Test
    @DisplayName("010/US3-10: 채널이 준비되지 않은 실행은 방문 알림 행을 만들지 않고, 준비된 뒤의 실행에서 그사이 지난 일정은 빼고 남은 일정의 메일만 온다")
    void unreadyChannelCreatesNoVisitRows() {
        Instant passed = visitTime(2);
        visit(passed);
        long upcoming = visit(visitTime(5));

        newRun(new TestChannel(false), lookup).run();
        assertThat(complexes.visitDeliveries()).as("준비되지 않은 실행").isEmpty();

        clock.freezeAt(passed.plus(Duration.ofMinutes(1)));
        run();
        expectOnlyAlertedOf(upcoming);
    }

    @Test
    @DisplayName("010/FR-011: 거래 알림 판정이 예외로 멈춘 실행은 방문 알림 행을 만들지 않고, 다음 실행이 만들어 보낸다")
    void errorWhileJudgingTradesStopsTheVisitAlerts() {
        Instant visitAt = visitTime(5);
        visit(visitAt);

        failWhileJudgingTrades();
        assertThat(complexes.visitDeliveries()).as("예외로 멈춘 실행").isEmpty();

        run();
        expectVisitMails(visitAt);
    }

    @Test
    @DisplayName("010/FR-011: 거래 알림 판정의 예외가 방문 일시까지 이어지면 그 뒤의 정상 실행에서 그 방문 일정은 메일도 발송 기록도 없고 남은 일정만 온다")
    void errorsUntilTheVisitLoseTheAlert() {
        Instant passed = visitTime(5);
        visit(passed);
        long upcoming = visit(visitTime(10));

        failWhileJudgingTrades();
        clock.freezeAt(passed.minus(Duration.ofMinutes(1)));
        failWhileJudgingTrades();
        clock.freezeAt(passed.plus(Duration.ofMinutes(1)));
        run();

        expectOnlyAlertedOf(upcoming);
    }

    @Test
    @DisplayName("010/FR-011: 보낼 방문을 읽다 오류가 나면 그 행만 보낸 시각이 비고 다음 메일이 가며, 다음 실행이 그 행만 보낸다")
    void errorWhileReadingTheVisitLeavesOnlyThatRow() {
        Instant visitAt = visitTime(5);
        visit(visitAt);

        newRun(mailChannel, failingOnFirstVisit()).run();

        assertThat(visitLinesSentTo(OWNER_EMAIL)).as("첫 행").isEmpty();
        assertThat(visitLinesSentTo(MEMBER_EMAIL)).as("다음 행").containsExactly(visitLine(visitAt));
        assertThat(complexes.visitDeliveries()).extracting(VisitDelivery::userId, row -> row.sentAt() != null)
                .containsExactly(tuple(owner.userId(), false), tuple(member.userId(), true));

        run();
        expectVisitMails(visitAt);
        assertThat(complexes.visitDeliveries()).hasSize(2).allMatch(row -> row.sentAt() != null);
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 방문 일시를 바꾸면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void visitChangedWhileAnEarlierMailIsSent() throws Exception {
        // 바꾼 일시도 고른 시점이 지난 값이다. 아니면 방문 일시를 비교하지 않는 구현도 시점 때문에 보내지 않아 통과한다
        expectSecondVisitHeldBack(second -> complexes.visitAt(second, visitTime(17)));
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 방문 일시를 비우면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void visitClearedWhileAnEarlierMailIsSent() throws Exception {
        expectSecondVisitHeldBack(second -> complexes.visitAt(second, null));
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 매물을 삭제하면 삭제가 기다리지 않고 끝나고 뒤 메일을 보내지 않으며 발송 기록도 없다")
    void listingDeletedWhileAnEarlierMailIsSent() throws Exception {
        long second = changeSecondVisitWhileFirstIsSent(listing -> assertThat(
                mvc.perform(Households.write(delete("/api/v1/household/listings/" + listing), owner)).andReturn().getResponse().getStatus())
                .isEqualTo(204));

        assertThat(complexes.visitDeliveries()).extracting(VisitDelivery::listingId).doesNotContain(second);
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 뒤 메일의 수신자가 방문 알림을 끄면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void visitAlertTurnedOffWhileAnEarlierMailIsSent() throws Exception {
        expectSecondVisitHeldBack(second -> settings.save(member.userId(), true, false, 24));
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 뒤 메일의 수신자가 시점을 이틀 전에서 3시간 전으로 늦추면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void leadTimePostponedWhileAnEarlierMailIsSent() throws Exception {
        settings.save(member.userId(), true, true, 48);

        // 방문까지 24시간보다 적게 남아, 지금 설정의 시점 대신 기본값 24를 보는 구현은 보내서 드러난다
        expectSecondVisitHeldBack(second -> settings.save(member.userId(), true, true, 3));
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 뒤 메일의 수신자가 가구를 나가면 나가기가 기다리지 않고 끝나고 뒤 메일을 보내지 않으며 보낸 시각이 빈 채 남는다")
    void recipientLeftWhileAnEarlierMailIsSent() throws Exception {
        expectSecondVisitHeldBack(second -> assertThat(leaveMember()).isEqualTo(204));
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 뒤 매물의 단지를 관심 단지에서 빼면 빼기가 기다리지 않고 끝나고 뒤 메일을 보내지 않으며 보낸 시각이 빈 채 남는다")
    void interestRemovedWhileAnEarlierMailIsSent() throws Exception {
        expectSecondVisitHeldBack(second -> Complexes.removeInterest(mvc, member, complex));
    }

    @Test
    @DisplayName("010/US3-7 010/FR-010 010/SC-004: 첫 메일을 보내는 동안 뒤 알림의 방문 일시가 되면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void visitTimeReachedWhileAnEarlierMailIsSent() throws Exception {
        expectSecondVisitHeldBack(second -> clock.freezeAt(visitTime(SECOND_VISIT_HOURS)));
    }

    @Test
    @DisplayName("010/FR-010 010/SC-004: 첫 메일을 보내는 동안 뒤 메일의 수신자의 로그인 이메일이 검증되지 않은 것으로 바뀌면 뒤 메일을 보내지 않고 보낸 시각이 빈 채 남는다")
    void recipientUnverifiedWhileAnEarlierMailIsSent() throws Exception {
        expectSecondVisitHeldBack(second -> assertThat(households.newPerson(memberAccount.withEmailVerified(false)).userId())
                .as("검증되지 않은 같은 사람").isEqualTo(member.userId()));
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
        return new NotificationRun(channel, source, new TradeAlertJudge(lookup, deliveries), new VisitAlertJudge(lookup, deliveries),
                deliveries, clock, dataSource);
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

    /** 구성원 둘에게 이 매물의 방문 알림이 한 통씩 갔고, 다른 매물은 메일도 발송 기록도 없다. */
    private void expectOnlyAlertedOf(long listing) {
        for (String email : List.of(OWNER_EMAIL, MEMBER_EMAIL)) {
            assertThat(FakeMailServer.visitAlertListings(email)).as(email).containsExactly(listing);
        }
        assertThat(complexes.visitDeliveries()).extracting(VisitDelivery::listingId).containsExactly(listing, listing);
    }

    /** 두 구성원의 메일을 거절한 실행으로 방문 알림을 보내지 못한 상태를 만들고 메일 서버를 되살린다. */
    private void leaveVisitsUnsent() {
        List.of(OWNER_EMAIL, MEMBER_EMAIL).forEach(email -> FakeMailServer.willDo(email, Behavior.REJECT));
        run();
        assertThat(complexes.visitDeliveries()).as("보내지 못한 발송 기록").extracting(VisitDelivery::userId, VisitDelivery::sentAt)
                .containsExactly(tuple(owner.userId(), null), tuple(member.userId(), null));
        FakeMailServer.reset();
    }

    private void turnVisitAlertOffAndOn() {
        settings.save(member.userId(), true, false, 24);
        settings.save(member.userId(), true, true, 24);
    }

    /** 거래 변경을 읽다 예외가 나는 실행. */
    private void failWhileJudgingTrades() {
        IllegalStateException original = new IllegalStateException("거래 변경을 읽지 못함");
        TradeChangeSource failing = at -> {
            throw original;
        };
        assertThatThrownBy(newRun(failing, mailChannel, lookup)::run).isSameAs(original);
    }

    /** 지금 실행하면 메일도 발송 기록도 없고, 고른 시점(하루 전) 뒤에 실행하면 구성원 둘에게 한 통씩 온다. */
    private void expectVisitMailsOnlyAfterLeadTime(Instant visitAt) {
        run();
        expectVisitMails();
        assertThat(complexes.visitDeliveries()).as("고른 시점 전").isEmpty();

        clock.freezeAt(visitAt.minus(Duration.ofHours(24)).plus(Duration.ofMinutes(1)));
        run();
        expectVisitMails(visitAt);
    }

    /** 구성원 둘이 저마다 받은 방문 알림이 이 방문 일시들의 것뿐이다(받은 순서). */
    private void expectVisitMails(Instant... visitAts) {
        for (String email : List.of(OWNER_EMAIL, MEMBER_EMAIL)) {
            assertThat(visitLinesSentTo(email)).as(email).containsExactlyElementsOf(Stream.of(visitAts).map(NotificationRunTest::visitLine).toList());
        }
    }

    /** 받은 순서로 메일마다 방문 일시 줄. */
    private static List<String> visitLinesSentTo(String email) {
        return FakeMailServer.receivedBy(email).stream().flatMap(mail -> mail.body().lines()).filter(line -> line.startsWith("방문 일시: ")).toList();
    }

    private static String visitLine(Instant visitAt) {
        return "방문 일시: " + Complexes.visitAtText(visitAt);
    }

    private interface Change {
        void apply(long listing) throws Exception;
    }

    /** {@link #changeSecondVisitWhileFirstIsSent}에 더해, 둘째 행이 보낸 시각이 빈 채 남는지 본다. */
    private void expectSecondVisitHeldBack(Change change) throws Exception {
        long second = changeSecondVisitWhileFirstIsSent(change);

        assertThat(complexes.visitDeliveries()).filteredOn(row -> row.listingId() == second).as("둘째 행")
                .singleElement().extracting(VisitDelivery::sentAt).isNull();
    }

    /**
     * 방문 알림 셋을 보내는 실행을 첫 발송에서 붙잡고, 둘째 행의 조건을 바꾼 뒤 놓는다. 바꾸기는 보내기를 기다리지 않고 끝나고, 발송 호출은 첫째와 셋째뿐이다.
     * 둘째는 member 혼자 받는 매물이고, 첫째와 셋째는 다른 단지를 보는 다른 가구의 매물이라 바뀐 조건과 관계가 없다. 둘째의 매물 번호를 준다.
     */
    private long changeSecondVisitWhileFirstIsSent(Change change) throws Exception {
        households.visitAlert(owner, false, 24);
        long otherHousehold = households.createHousehold(households.newPerson(account("run-other@example.com")));
        long otherComplex = complexes.complex("예시마을 2단지");
        complexes.interest(otherHousehold, otherComplex);
        long first = complexes.listing(columns, otherHousehold, otherComplex, visitTime(SECOND_VISIT_HOURS - 1), "검토 중");
        long second = visit(visitTime(SECOND_VISIT_HOURS));
        long third = complexes.listing(columns, otherHousehold, otherComplex, visitTime(SECOND_VISIT_HOURS + 2), "검토 중");
        Future<?> run = startHeldRun();
        assertThat(complexes.visitDeliveries()).as("보낼 행 셋").extracting(VisitDelivery::listingId).containsExactly(first, second, third);

        Callable<Void> changing = () -> {
            change.apply(second);
            return null;
        };
        pool.submit(changing).get(5, TimeUnit.SECONDS);

        assertThat(run.isDone()).as("아직 보내는 중").isFalse();
        finish(run);
        assertThat(channel.sent()).as("발송 호출").extracting(message -> ((VisitAlertMessage) message).listingId()).containsExactly(first, third);
        assertThat(complexes.visitDeliveries()).as("바꾸지 않은 두 행").filteredOn(row -> row.listingId() != second)
                .extracting(VisitDelivery::listingId, row -> row.sentAt() != null).containsExactly(tuple(first, true), tuple(third, true));
        return second;
    }

    private List<VisitDelivery> visitDeliveriesOf(Person person) {
        return complexes.visitDeliveries().stream().filter(row -> row.userId() == person.userId()).toList();
    }

    /** 방문 일시가 있는 검토 중인 매물. 매물 번호를 준다. */
    private long visit(Instant visitAt) {
        return visit(visitAt, "검토 중");
    }

    private long visit(Instant visitAt, String status) {
        return complexes.listing(columns, household, complex, visitAt, status);
    }

    /** 지금부터 이만큼 뒤의 시각을 분 단위로 자른 방문 일시. */
    private Instant visitTime(int hours) {
        return hoursLater(hours).truncatedTo(ChronoUnit.MINUTES);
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
        return new DelegatingLookup() {
            @Override
            public TradeDetail trade(long tradeId) {
                if (tradeId == unreadableTradeId && failed.compareAndSet(false, true)) {
                    throw new IllegalStateException("거래를 읽지 못함");
                }
                return super.trade(tradeId);
            }
        };
    }

    /** 보낼 방문을 처음 읽을 때 한 번만 실패하고 나머지는 주입받은 조회에 맡긴다. */
    private AlertLookup failingOnFirstVisit() {
        AtomicBoolean failed = new AtomicBoolean();
        return new DelegatingLookup() {
            @Override
            public Optional<VisitDetail> visit(long listingId, long userId) {
                if (failed.compareAndSet(false, true)) {
                    throw new IllegalStateException("방문을 읽지 못함");
                }
                return super.visit(listingId, userId);
            }
        };
    }

    /** 모두 주입받은 조회에 맡긴다. */
    private class DelegatingLookup implements AlertLookup {

        @Override
        public List<Recipient> recipients(long complexId) {
            return lookup.recipients(complexId);
        }

        @Override
        public TradeDetail trade(long tradeId) {
            return lookup.trade(tradeId);
        }

        @Override
        public byte[] loginEmail(long userId) {
            return lookup.loginEmail(userId);
        }

        @Override
        public List<VisitTarget> visitTargets(Instant after, Instant until) {
            return lookup.visitTargets(after, until);
        }

        @Override
        public Optional<VisitDetail> visit(long listingId, long userId) {
            return lookup.visit(listingId, userId);
        }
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
        Instant at = clock.freezeNow();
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
