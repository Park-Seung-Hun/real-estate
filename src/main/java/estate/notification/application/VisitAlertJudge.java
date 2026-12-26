package estate.notification.application;

import java.time.Instant;

import org.springframework.stereotype.Service;

import estate.notification.port.AlertLookup;
import estate.notification.port.VisitTarget;

@Service
public class VisitAlertJudge {

    private final AlertLookup lookup;
    private final Deliveries deliveries;

    public VisitAlertJudge(AlertLookup lookup, Deliveries deliveries) {
        this.lookup = lookup;
        this.deliveries = deliveries;
    }

    /** 새로 만든 행의 수. */
    public int judge(Instant now) {
        int created = 0;
        for (VisitTarget target : lookup.visitTargets(now, VisitAlertRule.latest(now))) {
            if (VisitAlertRule.receives(target.emailVerified(), deliveries.visitSetting(target.userId()),
                    target.visitAt(), now)
                    && deliveries.createVisit(target.userId(), target.listingId(), target.visitAt())) {
                created++;
            }
        }
        return created;
    }
}
