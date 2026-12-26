package estate.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import estate.notification.application.TradeAlertRule;
import estate.notification.port.Recipient;
import estate.notification.port.TradeChange;

/** 거래 알림 판정 규칙의 경계값(FR-002~FR-005, US1-10, research R4). */
class TradeAlertRuleTest {

    static final Instant NOW = Instant.parse("2026-12-14T03:00:00.123456Z");
    /** 이력의 수집 시각. */
    static final Instant OBSERVED = NOW.minus(Duration.ofDays(1));
    static final Instant DAY_BEFORE = OBSERVED.minus(Duration.ofDays(1));

    @Test
    @DisplayName("009/FR-002: 신규와 해제 이력만 후보이고 등기와 사라짐 이력은 후보가 아니다")
    void onlyNewAndCanceledAreCandidates() {
        assertThat(candidate("신규", OBSERVED, OBSERVED)).as("신규").isTrue();
        assertThat(candidate("해제", OBSERVED, OBSERVED)).as("해제").isTrue();
        assertThat(candidate("등기", OBSERVED, OBSERVED)).as("등기").isFalse();
        assertThat(candidate("사라짐", OBSERVED, OBSERVED)).as("사라짐").isFalse();
    }

    @Test
    @DisplayName("009/FR-002: 수집 시각이 처음 발견한 시각과 1마이크로초라도 다르면 후보가 아니다")
    void observedAtMustEqualFirstSeenAt() {
        assertThat(candidate("신규", OBSERVED, OBSERVED)).as("같음").isTrue();
        assertThat(candidate("신규", OBSERVED, microBefore(OBSERVED))).as("처음 발견이 1마이크로초 앞").isFalse();
        assertThat(candidate("신규", OBSERVED, OBSERVED.plus(1, ChronoUnit.MICROS))).as("처음 발견이 1마이크로초 뒤").isFalse();
    }

    @Test
    @DisplayName("009/FR-004: 수집된 지 정확히 3일인 이력은 후보이고 그보다 1마이크로초 오래된 이력은 후보가 아니다")
    void candidateUntilExactlyThreeDays() {
        Instant threeDaysAgo = NOW.minus(Duration.ofDays(3));

        assertThat(candidate("신규", threeDaysAgo, threeDaysAgo)).as("정확히 3일").isTrue();
        assertThat(candidate("신규", microBefore(threeDaysAgo), microBefore(threeDaysAgo))).as("1마이크로초 더 오래됨").isFalse();
    }

    @Test
    @DisplayName("009/FR-003: 관심 단지로 둔 시각이 수집 시각과 같으면 받지 않고 1마이크로초 앞서면 받는다")
    void addedAtMustBeBeforeObservedAt() {
        assertThat(receives(true, DAY_BEFORE, OBSERVED, DAY_BEFORE)).as("같음").isFalse();
        assertThat(receives(true, DAY_BEFORE, microBefore(OBSERVED), DAY_BEFORE)).as("1마이크로초 앞").isTrue();
    }

    @Test
    @DisplayName("009/FR-003: 가구에 들어온 시각이 수집 시각과 같으면 받지 않고 1마이크로초 앞서면 받는다")
    void joinedAtMustBeBeforeObservedAt() {
        assertThat(receives(true, OBSERVED, DAY_BEFORE, DAY_BEFORE)).as("같음").isFalse();
        assertThat(receives(true, microBefore(OBSERVED), DAY_BEFORE, DAY_BEFORE)).as("1마이크로초 앞").isTrue();
    }

    @Test
    @DisplayName("009/FR-003: 거래 알림을 켠 시각이 수집 시각과 같으면 받지 않고 1마이크로초 앞서면 받는다")
    void tradeAlertOnAtMustBeBeforeObservedAt() {
        assertThat(receives(true, DAY_BEFORE, DAY_BEFORE, OBSERVED)).as("같음").isFalse();
        assertThat(receives(true, DAY_BEFORE, DAY_BEFORE, microBefore(OBSERVED))).as("1마이크로초 앞").isTrue();
    }

    @Test
    @DisplayName("009/FR-003: 거래 알림이 꺼져 켠 시각이 비었으면 받지 않는다")
    void turnedOffDoesNotReceive() {
        assertThat(receives(true, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE)).as("켜짐").isTrue();
        assertThat(receives(true, DAY_BEFORE, DAY_BEFORE, null)).as("꺼짐").isFalse();
    }

    @Test
    @DisplayName("009/FR-005: 로그인 이메일이 검증되지 않은 사람은 받지 않는다")
    void unverifiedDoesNotReceive() {
        assertThat(receives(true, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE)).as("검증됨").isTrue();
        assertThat(receives(false, DAY_BEFORE, DAY_BEFORE, DAY_BEFORE)).as("검증되지 않음").isFalse();
    }

    @Test
    @DisplayName("009/US1-10 009/FR-004: 이메일이 나중에 검증된 사람은 수집된 지 이틀인 거래의 대상이고 나흘인 거래의 대상은 아니다")
    void verifiedLaterReceivesOnlyWithinDeadline() {
        Instant twoDaysAgo = NOW.minus(Duration.ofDays(2));
        Instant fourDaysAgo = NOW.minus(Duration.ofDays(4));
        Instant before = NOW.minus(Duration.ofDays(5));
        Recipient verifiedLater = new Recipient(1, true, before, before);

        assertThat(TradeAlertRule.receives(verifiedLater, before, twoDaysAgo)).as("이틀 전 거래의 받는 조건").isTrue();
        assertThat(candidate("신규", twoDaysAgo, twoDaysAgo)).as("이틀 전 거래").isTrue();
        assertThat(TradeAlertRule.receives(verifiedLater, before, fourDaysAgo)).as("나흘 전 거래의 받는 조건").isTrue();
        assertThat(candidate("신규", fourDaysAgo, fourDaysAgo)).as("나흘 전 거래").isFalse();
    }

    private static boolean candidate(String changeType, Instant observedAt, Instant firstSeenAt) {
        return TradeAlertRule.candidate(new TradeChange(1, 1, changeType, observedAt, firstSeenAt), NOW);
    }

    private static boolean receives(boolean emailVerified, Instant joinedAt, Instant addedAt, Instant tradeAlertOnAt) {
        return TradeAlertRule.receives(new Recipient(1, emailVerified, joinedAt, addedAt), tradeAlertOnAt, OBSERVED);
    }

    private static Instant microBefore(Instant at) {
        return at.minus(1, ChronoUnit.MICROS);
    }
}
