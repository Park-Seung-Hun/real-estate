package estate.notification.application;

import java.time.Instant;
import java.util.List;

import org.springframework.stereotype.Service;

import estate.notification.port.AlertKind;
import estate.notification.port.AlertLookup;
import estate.notification.port.Recipient;
import estate.notification.port.TradeChange;

@Service
public class TradeAlertJudge {

    private final AlertLookup lookup;
    private final Deliveries deliveries;

    public TradeAlertJudge(AlertLookup lookup, Deliveries deliveries) {
        this.lookup = lookup;
        this.deliveries = deliveries;
    }

    /** 새로 만든 행의 수. */
    public int judge(List<TradeChange> changes, Instant now) {
        int created = 0;
        for (TradeChange change : changes) {
            if (!TradeAlertRule.candidate(change, now)) {
                continue;
            }
            AlertKind kind = AlertKind.ofChange(change.changeType());
            for (Recipient recipient : lookup.recipients(change.complexId())) {
                Instant onAt = deliveries.tradeAlertOnAt(recipient.userId());
                if (TradeAlertRule.receives(recipient, onAt, change.observedAt())
                        && deliveries.create(recipient.userId(), change.tradeId(), kind)) {
                    created++;
                }
            }
        }
        return created;
    }
}
