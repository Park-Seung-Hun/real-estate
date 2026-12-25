package estate.listing.application;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.stream.Stream;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import estate.listing.geocoder.GeocoderProperties;
import estate.support.MutableClock;

/**
 * T031 B3(세는 규칙): 사용자마다 하루 위치 요청 상한(005 FR-008, SC-003, research R5, 결정 기록 0015).
 * 두 경로가 이 상한을 쓰는 것은 listing/security의 ListingLocationSecurityTest가 본다.
 */
class LocationLimiterTest {

    private static final int LIMIT = 3;
    private static final long USER = 1;
    private static final long OTHER_USER = 2;
    private static final int THREADS = 8;
    /** 잠금 없는 구현이 상한을 넘기는 순간이 짧아 여러 번 되풀이한다. */
    private static final int ROUNDS = 2000;

    private final MutableClock clock = new MutableClock();

    @Test
    @DisplayName("005/FR-008 005/SC-003 005/US3-1 005/US3-2: 상한 3에서 세 번은 되고 네 번째부터 거절되며, 다른 사용자는 그대로 세 번 된다")
    void allowsUpToTheLimitPerUser() {
        clock.freezeAt(korean("2026-12-24T12:00:00"));
        LocationLimiter limiter = limiter();

        assertThat(fourTries(limiter, USER)).containsExactly(true, true, true, false);
        assertThat(limiter.tryAcquire(USER)).isFalse();
        assertThat(fourTries(limiter, OTHER_USER)).containsExactly(true, true, true, false);
    }

    @Test
    @DisplayName("005/FR-008 005/SC-003 005/US3-4: 한 사용자의 요청이 상한의 여덟 배로 동시에 와도 정확히 상한만큼만 된다")
    void allowsExactlyTheLimitWhenRequestsRace() throws Exception {
        clock.freezeAt(korean("2026-12-24T12:00:00"));
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            for (int round = 0; round < ROUNDS; round++) {
                LocationLimiter limiter = limiter();
                CountDownLatch start = new CountDownLatch(THREADS);
                Callable<Long> requests = () -> {
                    start.countDown();
                    // 잠들었다 깨는 시간 차이로 출발이 흩어지지 않게 돌면서 기다린다
                    while (start.getCount() > 0) {
                        Thread.onSpinWait();
                    }
                    return Stream.generate(() -> limiter.tryAcquire(USER)).limit(LIMIT).filter(acquired -> acquired).count();
                };

                long acquired = 0;
                for (Future<Long> result : pool.invokeAll(Collections.nCopies(THREADS, requests))) {
                    acquired += result.get();
                }
                assertThat(acquired).as("%d번째 반복에서 된 요청 수", round).isEqualTo(LIMIT);
            }
        }
    }

    @Test
    @DisplayName("005/FR-008 005/US3-3: 한국 시간 23:59:59에 채운 상한은 00:00:00에 모든 사용자가 다시 시작하고, UTC 날짜가 바뀌는 09:00:00에는 다시 시작하지 않는다")
    void startsAgainAtKoreanMidnight() {
        LocationLimiter limiter = limiter();
        clock.freezeAt(korean("2026-12-24T23:59:59"));
        assertThat(fourTries(limiter, USER)).containsExactly(true, true, true, false);
        assertThat(fourTries(limiter, OTHER_USER)).containsExactly(true, true, true, false);

        clock.freezeAt(korean("2026-12-25T00:00:00"));
        assertThat(fourTries(limiter, USER)).containsExactly(true, true, true, false);
        assertThat(fourTries(limiter, OTHER_USER)).containsExactly(true, true, true, false);

        clock.freezeAt(korean("2026-12-25T08:59:59"));
        assertThat(limiter.tryAcquire(USER)).isFalse();
        clock.freezeAt(korean("2026-12-25T09:00:00"));
        assertThat(limiter.tryAcquire(USER)).isFalse();
    }

    private LocationLimiter limiter() {
        return new LocationLimiter(new GeocoderProperties("http://localhost/fake", "fake-geocoder-key", "fake-map-key", null, LIMIT,
                Duration.ofSeconds(1), Duration.ofSeconds(1)), clock);
    }

    private static List<Boolean> fourTries(LocationLimiter limiter, long userId) {
        return Stream.generate(() -> limiter.tryAcquire(userId)).limit(4).toList();
    }

    private static Instant korean(String dateTime) {
        return OffsetDateTime.parse(dateTime + "+09:00").toInstant();
    }
}
