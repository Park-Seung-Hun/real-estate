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

/** 알림 설정 조회와 저장의 시나리오(009 US2, 010 US2). 확인 순서와 틀린 본문의 pointer와 문구는 NotificationSettingSecurityTest가 본다. */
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
        expectSettings(person, true, true, 24, true);

        save(person, false, true, 24);

        expectSettings(person, false, true, 24, true);
    }

    @Test
    @DisplayName("010/US2-3 010/US2-4: 시점을 3으로 저장하고 다시 조회하면 3이고, 방문 알림을 끄고 48로 저장하고 다시 조회하면 꺼짐과 48이다")
    void savedVisitAlertIsReadBack() throws Exception {
        save(person, true, true, 3);
        expectSettings(person, true, true, 3, true);

        save(person, true, false, 48);
        expectSettings(person, true, false, 48, true);
    }

    @Test
    @DisplayName("009/US2-5 009/FR-018: 이메일이 검증되지 않은 사람의 조회는 emailVerified가 false이고, 끄는 저장은 204이며 다시 조회하면 꺼져 있다")
    void unverifiedPersonCanSave() throws Exception {
        Person unverified = unverifiedPerson();
        expectSettings(unverified, true, true, 24, false);

        save(unverified, false, true, 24);

        expectSettings(unverified, false, true, 24, false);
    }

    @Test
    @DisplayName("010/US2-9: 이메일이 검증되지 않은 사람이 방문 알림을 끄고 시점을 바꾸는 저장도 204이고 다시 조회하면 바뀌어 있다")
    void unverifiedPersonCanSaveTheVisitAlert() throws Exception {
        Person unverified = unverifiedPerson();

        save(unverified, true, false, 3);

        expectSettings(unverified, true, false, 3, false);
    }

    @Test
    @DisplayName("009/FR-015: 설정 행이 없는 사람의 조회는 200에 켜짐이고 행을 만들지 않는다")
    void readWithoutRowDoesNotCreateIt() throws Exception {
        deleteSetting();

        expectSettings(person, true, true, 24, true);

        assertThat(households.alertSetting(person.userId())).isEmpty();
    }

    @Test
    @DisplayName("010/FR-012: 설정 행이 없는 사람의 조회는 200에 방문 알림 켜짐과 24이고 행을 만들지 않으며, 저장하면 보낸 값의 행이 생긴다")
    void visitAlertWithoutRow() throws Exception {
        deleteSetting();

        expectSettings(person, true, true, 24, true);
        assertThat(households.alertSetting(person.userId())).as("조회 뒤의 행").isEmpty();

        save(person, false, false, 3);
        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(null, false, 3));
    }

    @Test
    @DisplayName("009/FR-015: 설정 행이 없는 사람이 켜고 저장하면 204이고 켠 시각이 지금인 행이 생긴다")
    void turnOnWithoutRowCreatesIt() throws Exception {
        deleteSetting();
        Instant savedAt = clock.freezeLater(60);

        save(person, true, true, 24);

        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(savedAt));
    }

    @Test
    @DisplayName("009/FR-015: 설정 행이 없는 사람이 끄고 저장하면 204이고 꺼진 행이 생긴다")
    void turnOffWithoutRowCreatesIt() throws Exception {
        deleteSetting();

        save(person, false, true, 24);

        assertThat(households.alertSetting(person.userId())).contains(new AlertSetting(null));
    }

    /** 이메일이 검증되지 않은 채 가구를 만든 사람. */
    private Person unverifiedPerson() throws Exception {
        String id = "unverified-" + UUID.randomUUID();
        Person unverified = households.newPerson(GoogleAccount.of(id, id + "@example.com").withEmailVerified(false));
        households.createHousehold(unverified);
        return unverified;
    }

    private void expectSettings(Person who, boolean tradeAlertOn, boolean visitAlertOn, int visitAlertLeadHours, boolean emailVerified)
            throws Exception {
        ResultActions settings = mvc.perform(secure(get(PATH), who)).andExpect(status().isOk());
        settings.andExpect(jsonPath("$.tradeAlertOn").value(tradeAlertOn)).andExpect(jsonPath("$.visitAlertOn").value(visitAlertOn))
                .andExpect(jsonPath("$.visitAlertLeadHours").value(visitAlertLeadHours)).andExpect(jsonPath("$.emailVerified").value(emailVerified));
    }

    private void save(Person who, boolean tradeAlertOn, boolean visitAlertOn, int visitAlertLeadHours) throws Exception {
        String body = "{\"tradeAlertOn\": " + tradeAlertOn + ", \"visitAlertOn\": " + visitAlertOn
                + ", \"visitAlertLeadHours\": " + visitAlertLeadHours + "}";
        mvc.perform(write(put(PATH), who).contentType(MediaType.APPLICATION_JSON).content(body)).andExpect(status().isNoContent());
    }

    /** 로그인이 만든 설정 행을 SQL로 삭제한다. */
    private void deleteSetting() {
        assertThat(jdbc.sql("delete from notification_setting where user_id = :u").param("u", person.userId()).update())
                .as("로그인이 만든 설정 행").isEqualTo(1);
    }
}
