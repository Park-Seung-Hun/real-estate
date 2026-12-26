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
import estate.user.application.UserProfiles;
import estate.user.security.SessionLoginInfo;
import tools.jackson.databind.JsonNode;

/** 내 알림 설정 조회와 저장(contracts `/api/v1/me/notification-settings`). 대상은 늘 세션의 사용자다. */
@RestController
class NotificationSettingScreenController {

    record Settings(boolean tradeAlertOn, boolean emailVerified) {
    }

    // Jackson이 글자 "true"와 숫자를 참거짓으로 바꿔 받지 않게 노드로 받는다
    record UpdateSettings(JsonNode tradeAlertOn) {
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
        return new Settings(settings.tradeAlertOn(login.userId()), emailVerified);
    }

    @PutMapping("/api/v1/me/notification-settings")
    @Access(Permission.NOTIFICATION_SETTING_WRITE)
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void save(SessionLoginInfo login, @RequestBody UpdateSettings request) {
        JsonNode node = request.tradeAlertOn();
        if (node == null || !node.isBoolean()) {
            throw new ProblemException(ProblemCode.VALIDATION_FAILED,
                    List.of(new Problem.FieldError("#/tradeAlertOn", "거래 알림을 켤지 끌지 골라 주세요.")));
        }
        settings.save(login.userId(), node.booleanValue());
    }
}
