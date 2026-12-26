package estate.notification.application;

import java.time.Clock;
import java.time.Instant;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import estate.notification.port.NotificationChannel;
import estate.notification.port.TradeChangeSource;

@Component
public class NotificationRun {

    private static final Logger log = LoggerFactory.getLogger(NotificationRun.class);

    private final NotificationChannel channel;
    private final TradeChangeSource source;
    private final TradeAlertJudge judge;
    private final Deliveries deliveries;
    private final Clock clock;

    public NotificationRun(NotificationChannel channel, TradeChangeSource source, TradeAlertJudge judge,
            Deliveries deliveries, Clock clock) {
        this.channel = channel;
        this.source = source;
        this.judge = judge;
        this.deliveries = deliveries;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${estate.notification.interval}",
            initialDelayString = "${estate.notification.interval}")
    public void run() {
        // 준비되지 않았으면 행도 만들지 않는다. 만들어 두면 설정한 뒤 밀린 알림이 한꺼번에 간다(research R5)
        if (!channel.ready()) {
            return;
        }
        Instant now = clock.instant();
        int created = judge.judge(source.changes(now), now);
        Deliveries.Sent result = deliveries.sendPending(now);
        if (created > 0 || result.sent() > 0 || result.failed() > 0) {
            log.info("알림 발송: 만듦 {}, 보냄 {}, 실패 {}", created, result.sent(), result.failed());
        }
    }
}
