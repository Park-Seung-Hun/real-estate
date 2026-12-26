package estate.channel.mail;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.stereotype.Component;

import estate.notification.application.RecipientAddresses;
import estate.notification.port.NotificationChannel;
import estate.notification.port.NotificationMessage;
import estate.notification.port.TradeAlertMessage;
import estate.notification.port.VisitAlertMessage;

@Component
public class MailChannel implements NotificationChannel {

    private static final Logger log = LoggerFactory.getLogger(MailChannel.class);

    private final JavaMailSender sender;
    private final RecipientAddresses addresses;
    private final MailChannelProperties properties;

    public MailChannel(JavaMailSender sender, RecipientAddresses addresses, MailChannelProperties properties) {
        this.sender = sender;
        this.addresses = addresses;
        this.properties = properties;
        if (!properties.ready()) {
            log.warn("메일 서버가 설정되지 않아 알림을 보내지 않습니다");
        }
    }

    @Override
    public boolean ready() {
        return properties.ready();
    }

    @Override
    public boolean send(NotificationMessage message) {
        try {
            SimpleMailMessage mail = new SimpleMailMessage();
            mail.setFrom(properties.from());
            mail.setTo(addresses.emailOf(message.userId()));
            switch (message) {
                case TradeAlertMessage trade -> {
                    mail.setSubject(TradeAlertMail.subject(trade));
                    mail.setText(TradeAlertMail.body(trade, properties.linkOrigin()));
                }
                case VisitAlertMessage visit -> {
                    mail.setSubject(VisitAlertMail.subject(visit));
                    mail.setText(VisitAlertMail.body(visit, properties.linkOrigin()));
                }
            }
            sender.send(mail);
            return true;
        } catch (Exception e) {
            // 접수한 뒤 연결을 닫다 실패해도 Spring은 예외를 던지고, 이때는 실패한 메일 목록이 비어 있다(research R7)
            if (e instanceof MailSendException failure && failure.getFailedMessages().isEmpty()) {
                return true;
            }
            // 메일 예외의 메시지와 원인에는 수신 주소가 들어가므로 클래스 이름만 남긴다(research R7)
            log.warn("알림 발송 실패: 발송 기록={}, 예외={}", message.deliveryId(), e.getClass().getSimpleName());
            return false;
        }
    }
}
