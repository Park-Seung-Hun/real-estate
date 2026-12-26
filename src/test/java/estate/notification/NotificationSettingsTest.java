package estate.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import javax.sql.DataSource;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;

import estate.notification.application.NotificationSettings;
import estate.support.HouseholdLock;
import estate.support.Households;
import estate.support.Households.AlertSetting;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * 저장이 켠 시각을 바꾸는 규칙(FR-016, research R8). 켠 시각은 행을 잠그기 전에 읽은 그 요청의 시각이다.
 * 방문 알림과 시점을 함께 저장하는 규칙(010 FR-012, FR-013)도 본다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class NotificationSettingsTest {

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    DataSource dataSource;
    @Autowired
    MutableClock clock;
    @Autowired
    NotificationSettings settings;

    Households households;
    Person person;
    Instant dayBefore;
    Instant now;
    ExecutorService executor;

    @BeforeEach
    void setUp() throws Exception {
        households = new Households(mvc, jdbc, sessions);
        person = households.newPerson();
        now = clock.freezeNow();
        dayBefore = now.minus(Duration.ofDays(1));
        executor = Executors.newFixedThreadPool(2);
    }

    @AfterEach
    void tearDown() throws InterruptedException {
        executor.shutdownNow();
        assertThat(executor.awaitTermination(10, TimeUnit.SECONDS)).as("저장 스레드가 끝나야 한다").isTrue();
    }

    @Test
    @DisplayName("009/FR-016: 꺼진 상태에서 켜고 저장하면 켠 시각이 지금이다")
    void turningOnSetsNow() {
        households.tradeAlertOnAt(person, null);

        settings.save(person.userId(), true, true, 24);

        expectOnAt(now);
    }

    @Test
    @DisplayName("009/FR-016: 켜진 채로 저장하면 켠 시각이 그대로다")
    void savingWhileOnKeepsTheTime() {
        households.tradeAlertOnAt(person, dayBefore);

        settings.save(person.userId(), true, true, 24);

        expectOnAt(dayBefore);
    }

    @Test
    @DisplayName("009/FR-016: 끄고 저장하면 켠 시각이 비워진다")
    void turningOffClearsTheTime() {
        households.tradeAlertOnAt(person, dayBefore);

        settings.save(person.userId(), false, true, 24);

        expectOnAt(null);
    }

    @Test
    @DisplayName("009/FR-016 009/US2-10: 꺼진 상태에서 켜는 저장 둘이 겹치면 켠 시각은 먼저 처리된 저장의 시각이다")
    void overlappingTurnOnsKeepTheFirstTime() throws Exception {
        households.tradeAlertOnAt(person, null);

        saveInLine(saving(true, 24), saving(true, 24));

        expectOnAt(now);
    }

    @Test
    @DisplayName("009/FR-016 009/US2-10: 켜진 상태에서 끄는 저장 뒤에 켜는 저장이 겹치면 켠 시각은 뒤에 처리된 저장의 시각이다")
    void turnOffThenOnTakesTheSecondTime() throws Exception {
        households.tradeAlertOnAt(person, dayBefore);

        saveInLine(saving(false, 24), saving(true, 24));

        expectOnAt(secondSavedAt());
    }

    @Test
    @DisplayName("009/FR-016 009/US2-10: 켜진 상태에서 켜는 저장 뒤에 끄는 저장이 겹치면 켠 시각이 비워진다")
    void turnOnThenOffClearsTheTime() throws Exception {
        households.tradeAlertOnAt(person, dayBefore);

        saveInLine(saving(true, 24), saving(false, 24));

        expectOnAt(null);
    }

    @Test
    @DisplayName("010/FR-013 010/US2-6: 거래 알림이 켜진 사람이 방문 알림과 시점만 바꿔 저장하면 두 값이 바뀌고 거래 알림의 켠 시각은 그대로다")
    void changingOnlyTheVisitAlertKeepsTheTime() {
        households.tradeAlertOnAt(person, dayBefore);
        clock.freezeAt(now.plusSeconds(60));

        settings.save(person.userId(), true, false, 3);

        expectSetting(new AlertSetting(dayBefore, false, 3));
    }

    @Test
    @DisplayName("010/FR-012 010/FR-013 010/US2-4: 방문 알림을 끄고 시점을 48로 저장하면 꺼진 채 48이 저장되고, 그 뒤 켜기만 해도 48이다")
    void leadHoursAreSavedWhileOff() {
        households.tradeAlertOnAt(person, dayBefore);

        settings.save(person.userId(), true, false, 48);
        expectSetting(new AlertSetting(dayBefore, false, 48));

        settings.save(person.userId(), true, true, 48);
        expectSetting(new AlertSetting(dayBefore, true, 48));
    }

    @Test
    @DisplayName("010/FR-013 010/US2-13: 시점이 24인 사람의 3을 저장하는 요청 뒤에 24를 저장하는 요청이 겹치면 나중에 처리된 24가 남는다")
    void overlappingSavesKeepTheLastLeadHours() throws Exception {
        households.tradeAlertOnAt(person, dayBefore);
        households.visitAlert(person, true, 24);

        // 뒤 요청의 값이 처음 저장된 값과 같아야, 잠그지 않고 읽어 바뀐 것이 없다고 보는 구현에서 3이 남는다
        saveInLine(saving(true, 3), saving(true, 24));

        expectSetting(new AlertSetting(dayBefore, true, 24));
    }

    /** 방문 알림을 켠 채로 거래 알림의 켜짐과 시점을 저장하는 동작. */
    private Runnable saving(boolean tradeAlertOn, int visitAlertLeadHours) {
        return () -> settings.save(person.userId(), tradeAlertOn, true, visitAlertLeadHours);
    }

    /**
     * 다른 연결이 설정 행을 잡은 동안 저장 둘을 차례로 기다리게 하고 놓는다. 첫 저장의 시각은 now, 둘째는 {@link #secondSavedAt()}이다.
     * 놓기 전에 시계를 한 번 더 옮겨, 잠근 뒤에 시각을 읽는 구현이면 둘 다 다른 시각이 된다.
     */
    private void saveInLine(Runnable first, Runnable second) throws Exception {
        Future<?> firstSave;
        Future<?> secondSave;
        try (HouseholdLock lock = HouseholdLock.holdingSetting(dataSource, person.userId())) {
            firstSave = executor.submit(first);
            lock.awaitWaiting(1);
            clock.freezeAt(secondSavedAt());
            secondSave = executor.submit(second);
            lock.awaitWaiting(2);
            clock.freezeAt(now.plusSeconds(120));
            lock.rollback();
        }
        firstSave.get(10, TimeUnit.SECONDS);
        secondSave.get(10, TimeUnit.SECONDS);
    }

    private Instant secondSavedAt() {
        return now.plusSeconds(60);
    }

    /** 설정 행의 켠 시각. null이면 꺼진 행이다. 방문 알림은 처음 값이다. */
    private void expectOnAt(Instant at) {
        expectSetting(new AlertSetting(at));
    }

    private void expectSetting(AlertSetting expected) {
        assertThat(households.alertSetting(person.userId())).contains(expected);
    }
}
