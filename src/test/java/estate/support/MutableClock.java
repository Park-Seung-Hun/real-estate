package estate.support;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * {@code @Autowired MutableClock clock}(Clock으로 받아도 같은 객체). {@code advance(Duration)}, {@code setTo(Instant)}는 옮긴 뒤에도 시간이 흐르고
 * {@code freezeAt(Instant)}는 멈춘다. {@code reset()}은 시스템 시각으로 되돌린다.
 * @LoginIntegrationTest는 테스트마다 reset을 부른다.
 */
public final class MutableClock extends Clock {

    /** frozen이 있으면 그 시각에 멈춘 것이고, 없으면 시스템 시각에 offset을 더한다. */
    private record State(Instant frozen, Duration offset) {
    }

    private final AtomicReference<State> state = new AtomicReference<>(new State(null, Duration.ZERO));

    @Override
    public Instant instant() {
        State s = state.get();
        return s.frozen() != null ? s.frozen() : Instant.now().plus(s.offset());
    }

    public void advance(Duration d) {
        state.updateAndGet(s -> s.frozen() != null ? new State(s.frozen().plus(d), s.offset()) : new State(null, s.offset().plus(d)));
    }

    public void setTo(Instant t) {
        state.set(new State(null, Duration.between(Instant.now(), t)));
    }

    public void freezeAt(Instant t) {
        state.set(new State(t, Duration.ZERO));
    }

    /** 지금을 마이크로초로 자른 시각에 멈추고 그 시각을 준다(데이터베이스에 저장한 값과 비교할 수 있게). */
    public Instant freezeNow() {
        Instant now = instant().truncatedTo(ChronoUnit.MICROS);
        freezeAt(now);
        return now;
    }

    /** 지금 시각에 멈추고 그 한국 날짜를 준다(테스트 도중 날짜가 넘어가지 않게). */
    public LocalDate freezeToday() {
        Instant now = instant();
        freezeAt(now);
        return LocalDate.ofInstant(now, ZoneId.of("Asia/Seoul"));
    }

    /** 앞으로 옮겨 초 단위 시각에 멈춘다(세션 만료 계산 때문에 뒤로 옮기지 않는다). */
    public Instant freezeLater(long seconds) {
        Instant at = instant().plusSeconds(seconds).truncatedTo(ChronoUnit.SECONDS);
        freezeAt(at);
        return at;
    }

    public void reset() {
        state.set(new State(null, Duration.ZERO));
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    // shortcut: 시간대를 바꾸지 않는다(서버 코드는 Instant만 쓴다), 시간대 변환이 필요해지면 복사본을 돌려주게 바꾼다
    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }
}
