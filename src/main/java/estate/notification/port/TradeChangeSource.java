package estate.notification.port;

import java.time.Instant;
import java.util.List;

public interface TradeChangeSource {

    List<TradeChange> changes(Instant now);
}
