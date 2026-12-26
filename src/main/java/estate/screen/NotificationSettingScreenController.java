package estate.screen;

import java.util.List;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import estate.common.web.Problem;
import estate.common.web.ProblemCode;
import estate.common.web.ProblemException;
import estate.household.authz.Access;
import estate.household.authz.Permission;
import estate.notification.application.NotificationSettings;
import estate.notification.application.VisitAlertRule;
import estate.user.application.UserProfiles;
import estate.user.security.SessionLoginInfo;
import tools.jackson.databind.JsonNode;

/** 내 알림 설정 조회와 저장(contracts `/api/v1/me/notification-settings`). 대상은 늘 세션의 사용자다. */
@RestController
class NotificationSettingScreenController {

    record Settings(boolean tradeAlertOn, boolean visitAlertOn, int visitAlertLeadHours, boolean emailVerified) {
    }

    // Jackson이 글자 "true"와 숫자를 참거짓으로 바꿔 받지 않게 노드로 받는다
    record UpdateSettings(JsonNode tradeAlertOn, JsonNode visitAlertOn, JsonNode visitAlertLeadHours) {
    }

    private final NotificationSettings settings;
    private final UserProfiles profiles;

    NotificationSettingScreenController(NotificationSettings settings, UserProfiles profiles) {
        this.settings = settings;
        this.profiles = profiles;
    }

    @GetMapping("/api/v1/me/notification-settings")
    @Access(Permission.NOTIFICATION_SETTING_READ)
    Settings get(SessionLoginInfo login) {
        boolean emailVerified = profiles.find(List.of(login.userId())).get(login.userId()).emailVerified();
        NotificationSettings.Settings saved = settings.find(login.userId());
        return new Settings(saved.tradeAlertOn(), saved.visitAlertOn(), saved.visitAlertLeadHours(), emailVerified);
    }

    @PutMapping("/api/v1/me/notification-settings")
    @Access(Permission.NOTIFICATION_SETTING_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(SessionLoginInfo login, @RequestBody UpdateSettings request) {
        boolean tradeAlertOn = toBoolean(request.tradeAlertOn(), "#/tradeAlertOn", "거래 알림을 켤지 끌지 골라 주세요.");
        boolean visitAlertOn = toBoolean(request.visitAlertOn(), "#/visitAlertOn", "방문 알림을 켤지 끌지 골라 주세요.");
        JsonNode leadHours = request.visitAlertLeadHours();
        // isInt()는 글자 "24"와 24.0을 거절한다
        if (leadHours == null || !leadHours.isInt() || !VisitAlertRule.LEAD_HOURS.contains(leadHours.intValue())) {
            throw invalid("#/visitAlertLeadHours", "방문 알림을 보낼 시점을 골라 주세요.");
        }
        settings.save(login.userId(), tradeAlertOn, visitAlertOn, leadHours.intValue());
    }

    private static boolean toBoolean(JsonNode node, String pointer, String detail) {
        if (node == null || !node.isBoolean()) {
            throw invalid(pointer, detail);
        }
        return node.booleanValue();
    }

    private static ProblemException invalid(String pointer, String detail) {
        return new ProblemException(ProblemCode.VALIDATION_FAILED, List.of(new Problem.FieldError(pointer, detail)));
    }
}
