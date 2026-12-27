package estate.notification.application;

import java.time.Clock;
import java.time.Instant;

import javax.sql.DataSource;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import estate.common.AdvisoryLock;
import estate.notification.port.NotificationChannel;
import estate.notification.port.TradeChangeSource;

@Component
public class NotificationRun {

    private static final Logger log = LoggerFactory.getLogger(NotificationRun.class);

    /** 알림 실행의 권고 잠금 번호. */
    private static final long LOCK_KEY = 9_001L;

    private final NotificationChannel channel;
    private final TradeChangeSource source;
    private final TradeAlertJudge judge;
    private final VisitAlertJudge visitJudge;
    private final Deliveries deliveries;
    private final Clock clock;
    private final DataSource dataSource;

    public NotificationRun(NotificationChannel channel, TradeChangeSource source, TradeAlertJudge judge,
            VisitAlertJudge visitJudge, Deliveries deliveries, Clock clock, DataSource dataSource) {
        this.channel = channel;
        this.source = source;
        this.judge = judge;
        this.visitJudge = visitJudge;
        this.deliveries = deliveries;
        this.clock = clock;
        this.dataSource = dataSource;
    }

    @Scheduled(fixedDelayString = "${estate.notification.interval}",
            initialDelayString = "${estate.notification.interval}")
    public void run() {
        // 준비되지 않았으면 행도 만들지 않는다. 만들어 두면 설정한 뒤 밀린 알림이 한꺼번에 간다(research R5)
        if (!channel.ready()) {
            return;
        }
        // 판정과 보내기는 잠금과 다른 연결을 사용하고 행마다 커밋한다(research R5)
        AdvisoryLock.runIfFree(dataSource, LOCK_KEY, this::judgeAndSend);
    }

    private void judgeAndSend() {
        Instant now = clock.instant();
        int created = judge.judge(source.changes(now), now) + visitJudge.judge(now);
        Deliveries.Sent result = deliveries.sendPending(now);
        if (created > 0 || result.sent() > 0 || result.failed() > 0 || result.skipped() > 0) {
            log.info("알림 발송: 만듦 {}, 보냄 {}, 실패 {}, 건너뜀 {}", created, result.sent(), result.failed(),
                    result.skipped());
        }
    }
}
