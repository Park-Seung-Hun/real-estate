package estate.notification.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

import estate.support.Complexes;
import estate.support.Complexes.Delivery;
import estate.support.Households;
import estate.support.Households.AlertSetting;
import estate.support.Households.Person;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * B3(탈퇴 몫): 탈퇴는 그 사람의 알림 설정과 발송 기록만 사용자 행과 함께 삭제하고, 거절된 탈퇴와 가구 나가기, 구성원 제거, 가구 삭제는
 * 두 테이블을 바꾸지 않는다(FR-021, FR-022, US3-8, US3-9, 데이터 모델의 "삭제와 보존", C4 컴포넌트의 "삭제 연쇄").
 * 준비한 상태: 관심 단지가 있는 가구의 owner와 member에게 로그인이 만든 설정 행(켠 시각은 서로 다른 과거로 바꿈)과 보낸 발송 기록, 보내지 못한 발송 기록이 하나씩 있다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class NotificationCascadeSecurityTest {

    static final Instant OWNER_ON_AT = Instant.parse("2026-12-01T00:30:00.123456Z");
    static final Instant MEMBER_ON_AT = Instant.parse("2026-12-02T00:30:00.654321Z");
    static final Instant COLLECTED_AT = Instant.parse("2026-12-11T00:10:00.123456Z");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    Households households;
    Complexes complexes;
    Person owner;
    Person member;

    @BeforeEach
    void setUp() throws Exception {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        owner = households.newPerson();
        long household = households.createHousehold(owner);
        member = households.addMember(owner);
        for (Person person : List.of(owner, member)) {
            assertThat(households.alertSetting(person.userId())).as("로그인이 만든 알림 설정 행").isPresent();
        }
        households.tradeAlertOnAt(owner, OWNER_ON_AT);
        households.tradeAlertOnAt(member, MEMBER_ON_AT);

        long complex = complexes.complex("예시마을 1단지");
        complexes.interest(household, complex);
        long added = complexes.changedTrade(complex, "신규", 90000, COLLECTED_AT);
        long canceled = complexes.changedTrade(complex, "해제", 80000, COLLECTED_AT);
        for (Person person : List.of(owner, member)) {
            complexes.delivery(person.userId(), added, "거래 신규", COLLECTED_AT.plusSeconds(60), COLLECTED_AT.plusSeconds(61));
            complexes.delivery(person.userId(), canceled, "거래 해제", COLLECTED_AT.plusSeconds(60), null);
        }
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 탈퇴하면 그 사람의 알림 설정, 보낸 발송 기록과 보내지 못한 발송 기록, 사용자 행이 없고 다른 사람의 행은 값까지 그대로다")
    void withdrawDeletesOnlyOwnRows() throws Exception {
        leave(member).andExpect(status().isNoContent());
        Rows memberBefore = rowsOf(member);
        Rows ownerBefore = rowsOf(owner);
        expectPrepared(memberBefore, MEMBER_ON_AT);
        expectPrepared(ownerBefore, OWNER_ON_AT);

        withdraw(member).andExpect(status().isNoContent());

        assertThat(rowsOf(member)).isEqualTo(new Rows(Optional.empty(), Optional.empty(), List.of()));
        assertThat(rowsOf(owner)).isEqualTo(ownerBefore);
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 가구 구성원이라 409로 거절된 탈퇴는 알림 설정, 발송 기록, 사용자 행을 바꾸지 않는다")
    void withdrawRejectedByHouseholdChangesNothing() throws Exception {
        expectKept(() -> withdraw(member).andExpect(status().isConflict()).andExpect(jsonPath("$.code").value("HAS_HOUSEHOLD")));
    }

    @Test
    @DisplayName("009/FR-021 009/US3-8: 마지막 구글 인증이 5분을 넘어 401 REAUTH_REQUIRED로 거절된 탈퇴는 알림 설정, 발송 기록, 사용자 행을 바꾸지 않는다")
    void withdrawRejectedByReauthChangesNothing() throws Exception {
        leave(member).andExpect(status().isNoContent());
        clock.advance(Duration.ofMinutes(5).plusSeconds(1));

        expectKept(() -> withdraw(member).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.code").value("REAUTH_REQUIRED")));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 가구를 나가면 나간 사람과 남은 사람의 알림 설정과 발송 기록이 값까지 그대로다")
    void leaveKeepsRows() throws Exception {
        expectKept(() -> leave(member).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 구성원을 제거하면 제거된 사람과 owner의 알림 설정과 발송 기록이 값까지 그대로다")
    void removeKeepsRows() throws Exception {
        expectKept(() -> mvc.perform(Households.write(delete("/api/v1/household/members/" + member.userId()), owner))
                .andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 가구를 삭제하면 owner와 member였던 사람의 알림 설정과 발송 기록이 값까지 그대로다")
    void householdDeletionKeepsRows() throws Exception {
        expectKept(() -> mvc.perform(Households.write(delete("/api/v1/household"), owner)).andExpect(status().isNoContent()));
    }

    @Test
    @DisplayName("009/FR-022 009/US3-9: 가구를 나간 사람이 다른 가구의 초대를 수락해도 알림 설정과 발송 기록이 값까지 그대로다")
    void joiningAnotherHouseholdKeepsRows() throws Exception {
        leave(member).andExpect(status().isNoContent());
        Person otherOwner = households.newPerson();
        long otherHousehold = households.createHousehold(otherOwner);
        String token = households.invite(otherOwner, 3);

        expectKept(() -> households.accept(member, token));

        assertThat(households.householdIdOf(member)).isEqualTo(otherHousehold);
    }

    /** 한 사람의 사용자 행 전체, 알림 설정, 발송 기록. */
    private record Rows(Optional<String> user, Optional<AlertSetting> setting, List<Delivery> deliveries) {
    }

    private interface Action {
        void run() throws Exception;
    }

    /** 준비한 행이 있음을 먼저 확인하고, 동작의 앞뒤로 두 사람의 행이 값까지 같은지 본다. */
    private void expectKept(Action action) throws Exception {
        Rows memberBefore = rowsOf(member);
        Rows ownerBefore = rowsOf(owner);
        expectPrepared(memberBefore, MEMBER_ON_AT);
        expectPrepared(ownerBefore, OWNER_ON_AT);

        action.run();

        assertThat(rowsOf(member)).isEqualTo(memberBefore);
        assertThat(rowsOf(owner)).isEqualTo(ownerBefore);
    }

    private static void expectPrepared(Rows rows, Instant onAt) {
        assertThat(rows.user()).as("사용자 행").isPresent();
        assertThat(rows.setting()).as("알림 설정").isEqualTo(Optional.of(new AlertSetting(onAt)));
        assertThat(rows.deliveries()).as("보낸 것 하나와 보내지 못한 것 하나").extracting(Delivery::sentAt)
                .containsExactly(COLLECTED_AT.plusSeconds(61), null);
    }

    private Rows rowsOf(Person person) {
        return new Rows(
                jdbc.sql("select row_to_json(u)::text from \"user\" u where id = :u").param("u", person.userId())
                        .query(String.class).optional(),
                households.alertSetting(person.userId()),
                complexes.deliveries().stream().filter(row -> row.userId() == person.userId()).toList());
    }

    private ResultActions withdraw(Person person) throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/me"), person));
    }

    private ResultActions leave(Person person) throws Exception {
        return mvc.perform(Households.write(delete("/api/v1/household/membership"), person));
    }
}
