package estate.channel.mail;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;

import estate.notification.port.VisitAlertMessage;

/** 방문 알림 메일의 문구(010 research R7). */
final class VisitAlertMail {

    private static final DateTimeFormatter VISIT_TIME =
            DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm").withZone(ZoneId.of("Asia/Seoul"));

    static String subject(VisitAlertMessage message) {
        return "[방문 알림] " + TradeAlertMail.oneLine(message.complexName()) + " " + VISIT_TIME.format(message.visitAt());
    }

    static String body(VisitAlertMessage message, String linkOrigin) {
        return String.join("\n",
                TradeAlertMail.oneLine(message.complexName()) + " 방문 일정이 있습니다.",
                "방문 일시: " + VISIT_TIME.format(message.visitAt()),
                "매물 상세: " + linkOrigin + "/complexes/" + message.complexId() + "/listings/" + message.listingId(),
                "방문 알림은 서비스의 알림 설정에서 끌 수 있습니다.");
    }
}
