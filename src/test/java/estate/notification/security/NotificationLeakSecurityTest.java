package estate.notification.security;

import static estate.support.LogCapture.atDebugLevel;
import static estate.support.LogCapture.logSince;
import static org.assertj.core.api.Assertions.assertThat;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import jakarta.mail.AuthenticationFailedException;
import jakarta.mail.internet.MimeMessage;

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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.javamail.JavaMailSenderImpl;
import org.springframework.test.web.servlet.MockMvc;

import estate.channel.mail.MailChannel;
import estate.channel.mail.MailChannelProperties;
import estate.notification.application.NotificationRun;
import estate.notification.application.RecipientAddresses;
import estate.notification.port.AlertKind;
import estate.notification.port.NotificationMessage;
import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.FakeMailServer;
import estate.support.FakeMailServer.Behavior;
import estate.support.FakeMailServer.Mail;
import estate.support.GoogleAccount;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * B4: 거래 알림 메일에 매물의 주소, 동, 호가 없고(FR-007, SC-005, US1-3), 보내기의 로그에 수신 주소, 발신 주소, 메일 서버 비밀번호가 없다
 * (FR-023, SC-005, US3-11, 결정 기록 0012). 실패는 발송 기록 번호와 예외 클래스 이름만 있는 WARN 한 줄이다(009 research R7).
 * 준비한 상태: 관심 단지에 하루 전에 수집된 새 거래가 있고 모든 조건을 만족하는 사람 하나. 주소와 비밀번호는 모두 가짜다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class NotificationLeakSecurityTest {

    private static final String RECIPIENT = "leak-check-recipient@example.com";
    /** TestSupportConfiguration이 정한 발신 주소. */
    private static final String FROM = "alerts@example.com";
    private static final String PASSWORD = "leak-check-mail-password";
    private static final List<String> LOGGERS = List.of("estate", "org.springframework.mail");
    private static final String FAILED = "알림 발송 실패";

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
    RecipientAddresses addresses;
    @Autowired
    MailChannelProperties properties;

    Complexes complexes;
    Person person;
    long complex;

    @BeforeEach
    void setUp() throws Exception {
        Households households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        Instant observed = clock.instant().truncatedTo(ChronoUnit.MICROS).minus(Duration.ofDays(1));
        Instant dayBefore = observed.minus(Duration.ofDays(1));
        person = households.newPerson(GoogleAccount.of("leak-check-" + UUID.randomUUID(), RECIPIENT));
        long household = households.createHousehold(person);
        households.joinedAt(person, dayBefore);
        households.tradeAlertOnAt(person, dayBefore);
        complex = complexes.complex("예시마을 1단지");
        complexes.interest(household, complex, dayBefore);
        complexes.changedTrade(complex, "신규", 90000, observed);
        clock.freezeAt(clock.instant().truncatedTo(ChronoUnit.MICROS));
    }

    @Test
    @DisplayName("009/FR-007 009/SC-005 009/US1-3: 관심 단지에 매물이 있는 가구의 거래 알림 메일 제목과 본문에 매물의 주소, 동, 호가 없다")
    void mailHasNoListingLocation() throws Exception {
        Map<String, Object> listing = ListingWrite.createBody(complex);
        listing.put("address", "유출주소QZ 987-6");
        listing.put("dong", "유출동QZ");
        listing.put("ho", "유출호QZ");
        ListingWrite.registered(mvc, person.cookie(), listing);

        notificationRun.run();

        assertThat(FakeMailServer.receivedBy(RECIPIENT)).hasSize(1);
        Mail mail = FakeMailServer.receivedBy(RECIPIENT).getFirst();
        assertThat(mail.subject() + "\n" + mail.body()).contains("예시마을 1단지")
                .doesNotContain("유출주소QZ", "987-6", "유출동QZ", "유출호QZ");
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource
    @DisplayName("009/FR-023 009/SC-005 009/US3-11: 접수, 거절, 접속 끊김, 시간 초과로 끝난 실행의 로그에 수신 주소와 발신 주소가 없고 실패는 발송 기록 번호와 예외 클래스 이름이 있는 WARN이다")
    void runLeaksNothing(Behavior behavior, CapturedOutput output) {
        expectRunWithoutLeak(behavior, output);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource
    @DisplayName("009/FR-023 009/SC-005 009/US3-11: estate와 메일 발송 로거를 DEBUG로 바꿔도 접수, 거절, 접속 끊김, 시간 초과로 끝난 실행의 로그에 수신 주소와 발신 주소가 없다")
    void runLeaksNothingAtDebugLevel(Behavior behavior, CapturedOutput output) throws Throwable {
        atDebugLevel(output, LOGGERS, () -> expectRunWithoutLeak(behavior, output));
    }

    @Test
    @DisplayName("009/FR-023 009/SC-005 009/US3-11: 비밀번호가 있는 메일 서버의 접수, 거절, 인증 실패 로그에 비밀번호, 수신 주소, 발신 주소가 없다")
    void passwordDoesNotLeak(CapturedOutput output) {
        expectSendsWithoutLeak(output);
    }

    @Test
    @DisplayName("009/FR-023 009/SC-005 009/US3-11: estate와 메일 발송 로거를 DEBUG로 바꿔도 접수, 거절, 인증 실패 로그에 비밀번호, 수신 주소, 발신 주소가 없다")
    void passwordDoesNotLeakAtDebugLevel(CapturedOutput output) throws Throwable {
        atDebugLevel(output, LOGGERS, () -> expectSendsWithoutLeak(output));
    }

    private void expectRunWithoutLeak(Behavior behavior, CapturedOutput output) {
        FakeMailServer.willDo(RECIPIENT, behavior);
        int logStart = output.getAll().length();

        notificationRun.run();

        String log = logSince(logStart, output);
        assertThat(complexes.deliveries()).hasSize(1);
        Delivery delivery = complexes.deliveries().getFirst();
        boolean accepted = behavior == Behavior.ACCEPT;
        assertThat(delivery.sentAt() != null).as("보낸 시각이 있음").isEqualTo(accepted);
        assertThat(FakeMailServer.receivedBy(RECIPIENT)).as("서버가 본문까지 받은 메일")
                .hasSize(accepted || behavior == Behavior.NO_REPLY ? 1 : 0);
        expectNoSecret(log);
        if (accepted) {
            assertThat(log).doesNotContain(FAILED);
        } else {
            expectFailure(log, delivery.id(), behavior == Behavior.REJECT ? "MailSendException" : "\\w+Exception");
        }
    }

    /** 비밀번호를 가진 발송기로 접수와 거절을, 비밀번호와 수신 주소가 든 예외를 던지는 발송기로 인증 실패를 한 번씩 보낸다. */
    private void expectSendsWithoutLeak(CapturedOutput output) {
        int logStart = output.getAll().length();
        assertThat(send(sender(), 4101)).as("접수").isTrue();
        assertThat(FakeMailServer.receivedBy(RECIPIENT)).hasSize(1);
        String log = logSince(logStart, output);
        expectNoSecret(log);
        assertThat(log).doesNotContain(FAILED);

        FakeMailServer.willDo(RECIPIENT, Behavior.REJECT);
        logStart = output.getAll().length();
        assertThat(send(sender(), 4102)).as("거절").isFalse();
        log = logSince(logStart, output);
        expectNoSecret(log);
        expectFailure(log, 4102, "MailSendException");

        logStart = output.getAll().length();
        assertThat(send(failingAuthentication(), 4103)).as("인증 실패").isFalse();
        log = logSince(logStart, output);
        expectNoSecret(log);
        expectFailure(log, 4103, "\\w+Exception");
    }

    private static void expectNoSecret(String log) {
        assertThat(log).doesNotContain(RECIPIENT, FROM, PASSWORD);
    }

    /** 실패의 로그는 WARN 한 줄이고 그 문장 뒤에 발송 기록 번호와 예외 클래스 이름이 있다. */
    private static void expectFailure(String log, long deliveryId, String exceptionName) {
        assertThat(log.lines().filter(line -> line.contains(FAILED))).singleElement().asString()
                .contains("WARN")
                .containsPattern(FAILED + ".*(?<!\\d)" + deliveryId + "(?!\\d)")
                .containsPattern(FAILED + ".*\\b" + exceptionName + "\\b");
    }

    private boolean send(JavaMailSenderImpl sender, long deliveryId) {
        return new MailChannel(sender, addresses, properties).send(new NotificationMessage(deliveryId, person.userId(),
                AlertKind.TRADE_NEW, complex, "예시마을 1단지", LocalDate.of(2026, 12, 10), new BigDecimal("84.97"), 7, 90000));
    }

    private static JavaMailSenderImpl sender() {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("localhost");
        sender.setPort(FakeMailServer.port());
        sender.setUsername("leak-check-user");
        sender.setPassword(PASSWORD);
        sender.setDefaultEncoding("UTF-8");
        return sender;
    }

    private static JavaMailSenderImpl failingAuthentication() {
        return new JavaMailSenderImpl() {
            @Override
            protected void doSend(MimeMessage[] mimeMessages, Object[] originalMessages) {
                String detail = "535 authentication failed for <" + RECIPIENT + "> with " + PASSWORD;
                throw new MailAuthenticationException(detail, new AuthenticationFailedException(detail));
            }
        };
    }
}
