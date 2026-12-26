package estate.screen;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import estate.support.GoogleAccount;
import estate.support.Households;
import estate.support.Households.AlertSetting;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/** 알림 설정 조회와 저장의 시나리오(009 US2). 확인 순서와 틀린 본문의 pointer는 NotificationSettingSecurityTest가 본다. */
@LoginIntegrationTest
@AutoConfigureMockMvc
class NotificationSettingsApiTest {

    private static final String PATH = "/api/v1/me/notification-settings";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    Households households;
    Person person;

    @BeforeEach
    void setUp() throws Exception {
        households = new Households(mvc, jdbc, sessions);
        person = households.newPerson();
        households.createHousehold(person);
    }

    @Test
    @DisplayName("009/US2-2: 켜진 사람이 끄고 저장한 뒤 다시 조회하면 꺼져 있다")
    void turnedOffStaysOff() throws Exception {
        expectSettings(person, true, true);

        save(person, false);

        expectSettings(person, false, true);
    }

    @Test
    @DisplayName("009/US2-5 009/FR-018: 이메일이 검증되지 않은 사람의 조회는 emailVerified가 false이고, 끄는 저장은 204이며 다시 조회하면 꺼져 있다")
    void unverifiedPersonCanSave() throws Exception {
        String id = "unverified-" + UUID.randomUUID();
        Person unverified = households.newPerson(GoogleAccount.of(id, id + "@example.com").withEmailVerified(false));
        households.createHousehold(unverified);
        expectSettings(unverified, true, false);

        save(unverified, false);

        expectSettings(unverified, false, false);
    }

    @Test
    @DisplayName("009/FR-019: 켬과 끔이 아닌 값의 저장은 400이고 거래 알림을 켤지 끌지 골라 달라는 문구를 준다")
    void invalidValueMessage() throws Exception {
        mvc.perform(write(put(PATH), person).contentType(MediaType.APPLICATION_JSON).content("{\"tradeAlertOn\": \"on\"}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.errors[0].detail").value("거래 알림을 켤지 끌지 골라 주세요."));
    }

    @Test
    @DisplayName("009/FR-015: 설정 행이 없는 사람의 조회는 200에 켜짐이고 행을 만들지 않는다")
    void readWithoutRowDoesNotCreateIt() throws Exception {
        deleteSetting();

        expectSettings(person, true, true);

        assertThat(households.alertSetting(person.userId())).isEmpty();
    }

    @Test
    @DisplayName("009/FR-015: 설정 행이 없는 사람이 켜고 저장하면 204이고 켠 시각이 지금인 행이 생긴다")
    void turnOnWithoutRowCreatesIt() throws Exception {
        deleteSetting();
        Instant savedAt = clock.freezeLater(60);

        save(person, true);

        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(savedAt));
    }

    @Test
    @DisplayName("009/FR-015: 설정 행이 없는 사람이 끄고 저장하면 204이고 꺼진 행이 생긴다")
    void turnOffWithoutRowCreatesIt() throws Exception {
        deleteSetting();

        save(person, false);

        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(null));
    }

    private void expectSettings(Person who, boolean tradeAlertOn, boolean emailVerified) throws Exception {
        ResultActions settings = mvc.perform(secure(get(PATH), who)).andExpect(status().isOk());
        settings.andExpect(jsonPath("$.tradeAlertOn").value(tradeAlertOn)).andExpect(jsonPath("$.emailVerified").value(emailVerified));
    }

    private void save(Person who, boolean tradeAlertOn) throws Exception {
        mvc.perform(write(put(PATH), who).contentType(MediaType.APPLICATION_JSON).content("{\"tradeAlertOn\": " + tradeAlertOn + "}"))
                .andExpect(status().isNoContent());
    }

    /** 로그인이 만든 설정 행을 SQL로 삭제한다. */
    private void deleteSetting() {
        assertThat(jdbc.sql("delete from notification_setting where user_id = :u").param("u", person.userId()).update())
                .as("로그인이 만든 설정 행").isEqualTo(1);
    }
}
