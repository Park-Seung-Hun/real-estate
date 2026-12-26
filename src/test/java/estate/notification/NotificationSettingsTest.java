package estate.notification;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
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

/** 저장이 켠 시각을 바꾸는 규칙(FR-016, research R8). 켠 시각은 행을 잠그기 전에 읽은 그 요청의 시각이다. */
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
        now = clock.instant().truncatedTo(ChronoUnit.MICROS);
        dayBefore = now.minus(Duration.ofDays(1));
        clock.freezeAt(now);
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

        settings.save(person.userId(), true);

        expectOnAt(now);
    }

    @Test
    @DisplayName("009/FR-016: 켜진 채로 저장하면 켠 시각이 그대로다")
    void savingWhileOnKeepsTheTime() {
        households.tradeAlertOnAt(person, dayBefore);

        settings.save(person.userId(), true);

        expectOnAt(dayBefore);
    }

    @Test
    @DisplayName("009/FR-016: 끄고 저장하면 켠 시각이 비워진다")
    void turningOffClearsTheTime() {
        households.tradeAlertOnAt(person, dayBefore);

        settings.save(person.userId(), false);

        expectOnAt(null);
    }

    @Test
    @DisplayName("009/FR-016 009/US2-10: 꺼진 상태에서 켜는 저장 둘이 겹치면 켠 시각은 먼저 처리된 저장의 시각이다")
    void overlappingTurnOnsKeepTheFirstTime() throws Exception {
        households.tradeAlertOnAt(person, null);

        saveInLine(true, true);

        expectOnAt(now);
    }

    @Test
    @DisplayName("009/FR-016 009/US2-10: 켜진 상태에서 끄는 저장 뒤에 켜는 저장이 겹치면 켠 시각은 뒤에 처리된 저장의 시각이다")
    void turnOffThenOnTakesTheSecondTime() throws Exception {
        households.tradeAlertOnAt(person, dayBefore);

        saveInLine(false, true);

        expectOnAt(secondSavedAt());
    }

    @Test
    @DisplayName("009/FR-016 009/US2-10: 켜진 상태에서 켜는 저장 뒤에 끄는 저장이 겹치면 켠 시각이 비워진다")
    void turnOnThenOffClearsTheTime() throws Exception {
        households.tradeAlertOnAt(person, dayBefore);

        saveInLine(true, false);

        expectOnAt(null);
    }

    /**
     * 다른 연결이 설정 행을 잡은 동안 저장 둘을 차례로 기다리게 하고 놓는다. 첫 저장의 시각은 now, 둘째는 {@link #secondSavedAt()}이다.
     * 놓기 전에 시계를 한 번 더 옮겨, 잠근 뒤에 시각을 읽는 구현이면 둘 다 다른 시각이 된다.
     */
    private void saveInLine(boolean first, boolean second) throws Exception {
        Future<?> firstSave;
        Future<?> secondSave;
        try (HouseholdLock lock = HouseholdLock.holdingSetting(dataSource, person.userId())) {
            firstSave = executor.submit(() -> settings.save(person.userId(), first));
            lock.awaitWaiting(1);
            clock.freezeAt(secondSavedAt());
            secondSave = executor.submit(() -> settings.save(person.userId(), second));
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

    /** 설정 행의 켠 시각. null이면 꺼진 행이다. */
    private void expectOnAt(Instant at) {
        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(at));
    }
}
