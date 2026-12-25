package estate.listing.application;

import java.time.Clock;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.HashMap;
import java.util.Map;

import org.springframework.stereotype.Component;

import estate.listing.geocoder.GeocoderProperties;

/** 사용자마다 하루 위치 요청 상한(research R5). 메모리에 세므로 서버를 다시 띄우면 비워진다. */
@Component
public class LocationLimiter {

    private static final ZoneId SEOUL = ZoneId.of("Asia/Seoul");

    private final int limit;
    private final Clock clock;
    private final Map<Long, Integer> counts = new HashMap<>();
    private LocalDate date;

    public LocationLimiter(GeocoderProperties properties, Clock clock) {
        this.limit = properties.dailyLimitPerUser();
        this.clock = clock;
    }

    /** 오늘(한국 날짜)의 횟수가 상한보다 작으면 1 올리고 true, 아니면 올리지 않고 false다. */
    public synchronized boolean tryAcquire(long userId) {
        LocalDate today = LocalDate.ofInstant(clock.instant(), SEOUL);
        if (!today.equals(date)) {
            counts.clear();
            date = today;
        }
        int count = counts.getOrDefault(userId, 0);
        if (count >= limit) {
            return false;
        }
        counts.put(userId, count + 1);
        return true;
    }
}
