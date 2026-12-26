package estate.channel.mail;

import java.math.RoundingMode;
import java.util.Locale;

import estate.notification.port.AlertKind;
import estate.notification.port.NotificationMessage;

/** 거래 알림 메일의 문구(009 research R7). */
final class TradeAlertMail {

    static String subject(NotificationMessage message) {
        return "[거래 알림] " + complexName(message)
                + (message.kind() == AlertKind.TRADE_NEW ? " 새 거래" : " 거래 해제");
    }

    static String body(NotificationMessage message, String linkOrigin) {
        boolean isNew = message.kind() == AlertKind.TRADE_NEW;
        return String.join("\n",
                complexName(message) + (isNew ? "에 새 거래가 신고되었습니다." : "의 거래가 해제되었습니다."),
                "알림 종류: " + (isNew ? "새 거래" : "해제"),
                "계약일: " + message.dealDate(),
                "전용면적: " + message.exclusiveArea().setScale(2, RoundingMode.HALF_UP).toPlainString() + "m2",
                "층: " + message.floor() + "층",
                "금액: " + String.format(Locale.KOREA, "%,d", message.amount()) + "만원",
                "단지 상세: " + linkOrigin + "/complexes/" + message.complexId(),
                "거래 알림은 서비스의 알림 설정에서 끌 수 있습니다.");
    }

    // 단지 이름은 외부 API의 값이라 줄바꿈이 제목에 들어가면 메일 머리글이 늘 수 있다
    private static String complexName(NotificationMessage message) {
        return message.complexName().replaceAll("\\p{Cc}", " ");
    }
}
