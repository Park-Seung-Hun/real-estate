package estate.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.temporal.ChronoUnit;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import estate.notification.application.VisitAlertRule;
import estate.notification.application.VisitAlertRule.VisitSetting;

/** 방문 알림 판정 규칙의 경계값(010 research R3). */
class VisitAlertRuleTest {

    static final Instant VISIT_AT = at("2026-12-26T14:30+09:00");
    /** 어느 시점을 골라도 보낼 때인 시각. 경계와 관계없는 조건을 볼 때 사용한다. */
    static final Instant HOUR_BEFORE = at("2026-12-26T13:30+09:00");

    @ParameterizedTest(name = "{0}시간 전")
    @ValueSource(ints = {3, 24, 48})
    @DisplayName("010/FR-002 010/US1-2: 정확히 고른 시점부터 보낼 때이고 그보다 1마이크로초 앞이면 아니다")
    void dueFromExactlyTheChosenTime(int leadHours) {
        Instant chosen = chosen(leadHours);

        assertThat(VisitAlertRule.due(VISIT_AT, leadHours, microBefore(chosen))).as("1마이크로초 앞").isFalse();
        assertThat(VisitAlertRule.due(VISIT_AT, leadHours, chosen)).as("정확히 고른 시점").isTrue();
        assertThat(VisitAlertRule.due(VISIT_AT, leadHours, microAfter(chosen))).as("1마이크로초 뒤").isTrue();
    }

    @ParameterizedTest(name = "{0}시간 전")
    @ValueSource(ints = {3, 24, 48})
    @DisplayName("010/FR-002: 방문 일시보다 1마이크로초 앞까지 보낼 때이고 정확히 방문 일시와 그 뒤에는 아니다")
    void dueUntilJustBeforeTheVisit(int leadHours) {
        assertThat(VisitAlertRule.due(VISIT_AT, leadHours, microBefore(VISIT_AT))).as("1마이크로초 앞").isTrue();
        assertThat(VisitAlertRule.due(VISIT_AT, leadHours, VISIT_AT)).as("정확히 방문 일시").isFalse();
        assertThat(VisitAlertRule.due(VISIT_AT, leadHours, microAfter(VISIT_AT))).as("1마이크로초 뒤").isFalse();
    }

    @Test
    @DisplayName("010/FR-002: 하루 전은 한국 시간으로 전날 같은 시각이다")
    void oneDayBeforeIsTheSameKoreanTimeOnTheDayBefore() {
        Instant dayBefore = at("2026-12-25T14:30+09:00");

        assertThat(VisitAlertRule.due(VISIT_AT, 24, microBefore(dayBefore))).as("1마이크로초 앞").isFalse();
        assertThat(VisitAlertRule.due(VISIT_AT, 24, dayBefore)).as("전날 같은 시각").isTrue();
    }

    @ParameterizedTest(name = "{0}시간 전")
    @ValueSource(ints = {3, 24, 48})
    @DisplayName("010/FR-001 010/FR-002: 검증되었고 알림을 켠 사람은 고른 시점부터 방문 일시 전까지만 받는다")
    void receivesFromTheChosenTimeUntilTheVisit(int leadHours) {
        VisitSetting on = new VisitSetting(true, leadHours);

        assertThat(VisitAlertRule.receives(true, on, VISIT_AT, chosen(leadHours))).as("고른 시점").isTrue();
        assertThat(VisitAlertRule.receives(true, on, VISIT_AT, microBefore(chosen(leadHours)))).as("고른 시점 전").isFalse();
        assertThat(VisitAlertRule.receives(true, on, VISIT_AT, VISIT_AT)).as("방문 일시").isFalse();
    }

    @ParameterizedTest(name = "{0}시간 전")
    @ValueSource(ints = {3, 24, 48})
    @DisplayName("010/FR-001: 방문 알림을 껐거나 설정이 없는 사람은 받지 않는다")
    void turnedOffOrMissingSettingDoesNotReceive(int leadHours) {
        assertThat(VisitAlertRule.receives(true, new VisitSetting(true, leadHours), VISIT_AT, HOUR_BEFORE)).as("켜짐").isTrue();
        assertThat(VisitAlertRule.receives(true, new VisitSetting(false, leadHours), VISIT_AT, HOUR_BEFORE)).as("꺼짐").isFalse();
        assertThat(VisitAlertRule.receives(true, null, VISIT_AT, HOUR_BEFORE)).as("설정 없음").isFalse();
    }

    @ParameterizedTest(name = "{0}시간 전")
    @ValueSource(ints = {3, 24, 48})
    @DisplayName("010/FR-005: 로그인 이메일이 검증되지 않은 사람은 받지 않는다")
    void unverifiedDoesNotReceive(int leadHours) {
        VisitSetting on = new VisitSetting(true, leadHours);

        assertThat(VisitAlertRule.receives(true, on, VISIT_AT, HOUR_BEFORE)).as("검증됨").isTrue();
        assertThat(VisitAlertRule.receives(false, on, VISIT_AT, HOUR_BEFORE)).as("검증되지 않음").isFalse();
    }

    @Test
    @DisplayName("010/FR-002: 판정이 읽을 방문 일시의 끝은 현재 시각에서 정확히 48시간 뒤다")
    void latestIsExactly48HoursLater() {
        assertThat(VisitAlertRule.latest(at("2026-12-24T14:30+09:00"))).isEqualTo(VISIT_AT);
    }

    @Test
    @DisplayName("010/FR-012: 고를 수 있는 시점은 3시간, 24시간, 48시간 전 셋뿐이다")
    void leadHoursAreThree() {
        assertThat(VisitAlertRule.LEAD_HOURS).containsExactlyInAnyOrder(3, 24, 48);
    }

    private static Instant at(String text) {
        return OffsetDateTime.parse(text).toInstant();
    }

    private static Instant chosen(int leadHours) {
        return VISIT_AT.minus(Duration.ofHours(leadHours));
    }

    private static Instant microBefore(Instant at) {
        return at.minus(1, ChronoUnit.MICROS);
    }

    private static Instant microAfter(Instant at) {
        return at.plus(1, ChronoUnit.MICROS);
    }
}
