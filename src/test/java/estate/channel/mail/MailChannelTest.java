package estate.channel.mail;

import static estate.support.LogCapture.DELIVERY_FAILED;
import static estate.support.LogCapture.expectDeliveryFailure;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import jakarta.mail.MessagingException;
import jakarta.mail.internet.MimeMessage;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.javamail.JavaMailSenderImpl;

import estate.common.crypto.ColumnCipher;
import estate.notification.application.RecipientAddresses;
import estate.notification.port.AlertKind;
import estate.notification.port.AlertLookup;
import estate.notification.port.NotificationMessage;
import estate.notification.port.Recipient;
import estate.notification.port.TradeAlertMessage;
import estate.notification.port.TradeDetail;
import estate.notification.port.VisitAlertMessage;
import estate.notification.port.VisitDetail;
import estate.notification.port.VisitTarget;
import estate.support.FakeMailServer;
import estate.support.FakeMailServer.Mail;

/** 메일 어댑터가 가짜 메일 서버로 보낸 메일의 수신자, 제목, 본문과 준비 여부(009 research R7, 010 research R7). 값은 모두 가짜다. */
@ExtendWith(OutputCaptureExtension.class)
class MailChannelTest {

    private static final long USER_ID = 7;
    private static final long DELIVERY_ID = 31;
    private static final String RECIPIENT = "member@example.com";
    private static final String FROM = "alerts@example.com";
    private static final String COMPLEX_NAME = "예시마을 1단지";
    private static final BigDecimal AREA = new BigDecimal("84.97");
    private static final String NOT_READY = "메일 서버가 설정되지 않아 알림을 보내지 않습니다";

    @BeforeEach
    @AfterEach
    void resetServer() {
        FakeMailServer.reset();
    }

    @Test
    @DisplayName("009/FR-007 009/US4-1: 새 거래 메일의 제목과 본문이 정한 문구와 글자까지 같고 링크는 그 단지의 단지 상세다")
    void newTradeMail() {
        Mail mail = sent(message(AlertKind.TRADE_NEW, COMPLEX_NAME, AREA, 7, 92000));

        assertThat(mail.from()).isEqualTo(FROM);
        assertThat(mail.subject()).isEqualTo("[거래 알림] 예시마을 1단지 새 거래");
        assertThat(mail.body()).isEqualTo("""
                예시마을 1단지에 새 거래가 신고되었습니다.
                알림 종류: 새 거래
                계약일: 2026-12-10
                전용면적: 84.97m2
                층: 7층
                금액: 92,000만원
                단지 상세: https://example.com/complexes/11
                거래 알림은 서비스의 알림 설정에서 끌 수 있습니다.""");
    }

    @Test
    @DisplayName("009/FR-007: 해제 메일의 제목과 본문이 정한 문구와 글자까지 같다")
    void canceledTradeMail() {
        Mail mail = sent(message(AlertKind.TRADE_CANCELED, COMPLEX_NAME, AREA, 7, 92000));

        assertThat(mail.subject()).isEqualTo("[거래 알림] 예시마을 1단지 거래 해제");
        assertThat(mail.body()).isEqualTo("""
                예시마을 1단지의 거래가 해제되었습니다.
                알림 종류: 해제
                계약일: 2026-12-10
                전용면적: 84.97m2
                층: 7층
                금액: 92,000만원
                단지 상세: https://example.com/complexes/11
                거래 알림은 서비스의 알림 설정에서 끌 수 있습니다.""");
    }

    @ParameterizedTest(name = "{0} -> {1}")
    @CsvSource({"84.9750, 84.98m2", "59.9, 59.90m2"})
    @DisplayName("009/FR-007: 전용면적은 소수 둘째 자리로 반올림한다")
    void areaHasTwoDecimals(BigDecimal area, String expected) {
        assertThat(sent(message(AlertKind.TRADE_NEW, COMPLEX_NAME, area, 7, 92000)).body().lines())
                .contains("전용면적: " + expected);
    }

    @Test
    @DisplayName("009/FR-007: 지하층은 음수로, 여섯 자리 금액은 쉼표를 붙여 적는다")
    void negativeFloorAndLargeAmount() {
        assertThat(sent(message(AlertKind.TRADE_NEW, COMPLEX_NAME, AREA, -1, 125000)).body().lines())
                .contains("층: -1층", "금액: 125,000만원");
    }

    @Test
    @DisplayName("009/FR-007: 단지 이름의 줄바꿈은 하나하나 공백이 되어 메일 머리글과 수신자를 늘리지 않는다")
    void lineBreakInComplexNameAddsNoHeader() {
        Mail plain = sent(message(AlertKind.TRADE_NEW, COMPLEX_NAME, AREA, 7, 92000));
        FakeMailServer.reset();

        // sent가 받은 메일이 수신자 한 명의 한 통뿐임을 확인한다
        Mail mail = sent(message(AlertKind.TRADE_NEW, "예시마을\r\nBcc: other@example.com", AREA, 7, 92000));

        assertThat(mail.subject()).isEqualTo("[거래 알림] 예시마을  Bcc: other@example.com 새 거래");
        assertThat(mail.body().lines()).hasSize(8).startsWith("예시마을  Bcc: other@example.com에 새 거래가 신고되었습니다.");
        assertThat(mail.headerNames()).isEqualTo(plain.headerNames());
    }

    @Test
    @DisplayName("010/FR-007: 방문 알림의 제목과 본문이 정한 문구와 글자까지 같고 링크는 그 매물의 매물 상세다")
    void visitMail() {
        Mail mail = sent(visitMessage(COMPLEX_NAME, "2026-12-26T05:30:00Z"));

        assertThat(mail.subject()).isEqualTo("[방문 알림] 예시마을 1단지 2026-12-26 14:30");
        assertThat(mail.body()).isEqualTo("""
                예시마을 1단지 방문 일정이 있습니다.
                방문 일시: 2026-12-26 14:30
                매물 상세: https://example.com/complexes/11/listings/501
                방문 알림은 서비스의 알림 설정에서 끌 수 있습니다.""");
    }

    @Test
    @DisplayName("010/FR-007: 방문 일시는 한국 시간이라 UTC로 전날인 시각이 제목과 본문에 다음 날로 적힌다")
    void visitTimeIsInKoreanTime() {
        Mail mail = sent(visitMessage(COMPLEX_NAME, "2026-12-25T16:05:00Z"));

        assertThat(mail.subject()).isEqualTo("[방문 알림] 예시마을 1단지 2026-12-26 01:05");
        assertThat(mail.body()).isEqualTo("""
                예시마을 1단지 방문 일정이 있습니다.
                방문 일시: 2026-12-26 01:05
                매물 상세: https://example.com/complexes/11/listings/501
                방문 알림은 서비스의 알림 설정에서 끌 수 있습니다.""");
    }

    @Test
    @DisplayName("010/FR-007: 방문 알림에서도 단지 이름의 줄바꿈은 하나하나 공백이 되어 메일 머리글과 수신자를 늘리지 않는다")
    void lineBreakInComplexNameAddsNoHeaderToVisitMail() {
        Mail plain = sent(visitMessage(COMPLEX_NAME, "2026-12-26T05:30:00Z"));
        FakeMailServer.reset();

        // sent가 받은 메일이 수신자 한 명의 한 통뿐임을 확인한다
        Mail mail = sent(visitMessage("예시마을\r\nBcc: other@example.com", "2026-12-26T05:30:00Z"));

        assertThat(mail.subject()).isEqualTo("[방문 알림] 예시마을  Bcc: other@example.com 2026-12-26 14:30");
        assertThat(mail.body().lines()).hasSize(4).startsWith("예시마을  Bcc: other@example.com 방문 일정이 있습니다.");
        assertThat(mail.headerNames()).isEqualTo(plain.headerNames());
    }

    @Test
    @DisplayName("010/FR-007: 거래 알림 메시지는 거래의 두 종류로만 만들어지고 방문 종류는 거절한다")
    void tradeMessageRejectsVisitKind() {
        assertThat(message(AlertKind.TRADE_NEW, COMPLEX_NAME, AREA, 7, 92000)).as("거래 신규").isNotNull();
        assertThat(message(AlertKind.TRADE_CANCELED, COMPLEX_NAME, AREA, 7, 92000)).as("거래 해제").isNotNull();

        assertThatIllegalArgumentException().as("방문")
                .isThrownBy(() -> message(AlertKind.VISIT, COMPLEX_NAME, AREA, 7, 92000));
    }

    @Test
    @DisplayName("009/FR-013: 메일 서버 호스트가 비면 준비되지 않은 상태이고 만들 때만 WARN 한 줄을 남긴다")
    void withoutHostWarnsOnce(CapturedOutput output) {
        MailChannel channel = channel(new MailChannelProperties("", "", ""));
        assertThat(notReadyLines(output)).singleElement().asString().contains("WARN");

        assertThat(channel.ready()).isFalse();
        assertThat(channel.ready()).isFalse();
        assertThat(channel.ready()).isFalse();

        assertThat(notReadyLines(output)).as("준비 여부를 물어도 늘지 않는다").hasSize(1);
    }

    @Test
    @DisplayName("009/FR-013: 메일 서버 호스트가 있으면 준비된 상태이고 설정되지 않았다는 로그가 없다")
    void withHostIsReady(CapturedOutput output) {
        assertThat(channel().ready()).isTrue();

        assertThat(notReadyLines(output)).isEmpty();
    }

    @Test
    @DisplayName("009/FR-011 009/FR-023: 받을 주소를 읽지 못하면 예외 없이 보내지 못한 것으로 답하고 메일이 가지 않는다")
    void unreadableRecipientIsNotSent(CapturedOutput output) {
        MailChannel channel = channel(properties(), addresses("user.login_email:" + (USER_ID + 1)));

        assertThat(channel.send(message(AlertKind.TRADE_NEW, COMPLEX_NAME, AREA, 7, 92000))).isFalse();

        assertThat(FakeMailServer.received()).isEmpty();
        expectDeliveryFailure(output.getAll(), DELIVERY_ID);
        assertThat(output.getAll()).doesNotContain(RECIPIENT);
    }

    @Test
    @DisplayName("009/FR-008 009/SC-003: 메일을 접수한 뒤 연결을 닫다 실패하면(실패한 메일 목록이 빈 MailSendException) 보낸 것으로 답하고 실패 로그가 없다")
    void closeFailureAfterAcceptanceIsSent(CapturedOutput output) {
        assertThat(sendThrowing(new MailSendException("닫다 실패", new MessagingException("연결 끊김"), Map.of()))).isTrue();

        assertThat(output.getAll()).doesNotContain(DELIVERY_FAILED);
    }

    @Test
    @DisplayName("009/FR-009 009/SC-003: 실패한 메일 목록이 있는 MailSendException과 인증 실패는 보내지 못한 것으로 답한다")
    void failedMessageAndAuthenticationFailureAreNotSent() {
        MessagingException rejected = new MessagingException("거절");

        assertThat(sendThrowing(new MailSendException("거절", rejected, Map.of("실패한 메일", rejected)))).as("실패한 메일 있음").isFalse();
        assertThat(sendThrowing(new MailAuthenticationException("인증 실패"))).as("인증 실패").isFalse();
    }

    /** 메일 서버와 통신하는 자리에서 이 예외를 던지는 발송기로 보낸 결과. */
    private static boolean sendThrowing(MailException failure) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl() {
            @Override
            protected void doSend(MimeMessage[] mimeMessages, Object[] originalMessages) {
                throw failure;
            }
        };
        return new MailChannel(sender, addresses("user.login_email:" + USER_ID), properties())
                .send(message(AlertKind.TRADE_NEW, COMPLEX_NAME, AREA, 7, 92000));
    }

    private static List<String> notReadyLines(CapturedOutput output) {
        return output.getAll().lines().filter(line -> line.contains(NOT_READY)).toList();
    }

    private static NotificationMessage message(AlertKind kind, String complexName, BigDecimal area, int floor, long amount) {
        return new TradeAlertMessage(DELIVERY_ID, USER_ID, kind, 11, complexName, LocalDate.of(2026, 12, 10), area, floor, amount);
    }

    private static NotificationMessage visitMessage(String complexName, String visitAt) {
        return new VisitAlertMessage(DELIVERY_ID, USER_ID, 11, complexName, 501, Instant.parse(visitAt));
    }

    /** 보내기가 참이고 받은 메일이 수신자의 한 통뿐임을 확인한 뒤 그 메일을 준다. */
    private static Mail sent(NotificationMessage message) {
        assertThat(channel().send(message)).as("send").isTrue();
        assertThat(FakeMailServer.received()).extracting(Mail::recipient).containsExactly(RECIPIENT);
        return FakeMailServer.received().getFirst();
    }

    private static MailChannel channel() {
        return channel(properties());
    }

    private static MailChannelProperties properties() {
        return new MailChannelProperties("localhost", FROM, "https://example.com");
    }

    private static MailChannel channel(MailChannelProperties properties) {
        return channel(properties, addresses("user.login_email:" + USER_ID));
    }

    private static MailChannel channel(MailChannelProperties properties, RecipientAddresses addresses) {
        JavaMailSenderImpl sender = new JavaMailSenderImpl();
        sender.setHost("localhost");
        sender.setPort(FakeMailServer.port());
        sender.setDefaultEncoding("UTF-8");
        return new MailChannel(sender, addresses, properties);
    }

    /** 무작위 키로 암호화한 수신자의 주소를 돌려주는 조회. aad는 암호화할 때 넣는 추가 인증 데이터이고, 001이 정한 글자가 아니면 복호화에 실패한다. */
    private static RecipientAddresses addresses(String aad) {
        byte[] key = new byte[32];
        new SecureRandom().nextBytes(key);
        ColumnCipher cipher = new ColumnCipher("1:" + Base64.getEncoder().encodeToString(key), "1");
        return new RecipientAddresses(new AlertLookup() {
            @Override
            public List<Recipient> recipients(long complexId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public TradeDetail trade(long tradeId) {
                throw new UnsupportedOperationException();
            }

            @Override
            public byte[] loginEmail(long userId) {
                return cipher.encrypt(RECIPIENT, aad);
            }

            @Override
            public List<VisitTarget> visitTargets(Instant after, Instant until) {
                throw new UnsupportedOperationException();
            }

            @Override
            public Optional<VisitDetail> visit(long listingId, long userId) {
                throw new UnsupportedOperationException();
            }
        }, cipher);
    }
}
