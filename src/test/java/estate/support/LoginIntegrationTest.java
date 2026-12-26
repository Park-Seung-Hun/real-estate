package estate.support;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import org.junit.jupiter.api.extension.AfterEachCallback;
import org.junit.jupiter.api.extension.BeforeEachCallback;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.extension.ExtensionContext;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.junit.jupiter.SpringExtension;

/**
 * {@code @IntegrationTest}에 가짜 구글 서버, 옮길 수 있는 Clock, SessionRows를 더한다. MockMvc는 {@code @AutoConfigureMockMvc}를 직접 붙인다.
 * 테스트마다 Clock, 가짜 서버 예약, 삭제 실패 트리거를 되돌리고 notification_delivery, visit_photo, visit_log_check, visit_log, asking_price, listing, interest_complex 행을 이 순서로 모두 삭제한 뒤
 * {@code Complexes}가 기록한 거래의 trade_history, trade, complex 행을 삭제하고, checklist_item, invitation, household_member, household, spring_session 행을 이 순서로 모두 삭제한다(사용자 행과 그 알림 설정 행은 그대로).
 * 가짜 지오코더가 정한 응답과 받은 요청도 테스트마다 비운다(사용자별 상한 횟수는 비우지 않는다).
 * 메모리 사진 저장소는 짝 표식까지 비운다.
 * 가짜 메일 서버가 받은 메일과 정한 동작도 비운다.
 * 가짜 서버: {@code FakeGoogleServer.willReturn(...)}, 로그인: {@code new LoginClient(mockMvc)}.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@IntegrationTest
@Import(TestSupportConfiguration.class)
@ExtendWith(LoginIntegrationTest.Reset.class)
public @interface LoginIntegrationTest {

    class Reset implements BeforeEachCallback, AfterEachCallback {
        @Override
        public void beforeEach(ExtensionContext context) {
            reset(context);
        }

        @Override
        public void afterEach(ExtensionContext context) {
            reset(context);
        }

        private void reset(ExtensionContext context) {
            var ctx = SpringExtension.getApplicationContext(context);
            ctx.getBean(MutableClock.class).reset();
            FakeGoogleServer.reset();
            FakeGeocoderServer.reset();
            FakeMailServer.reset();
            ctx.getBean(FakePhotoStore.class).reset();
            ctx.getBean(SessionRows.class).clearDeleteFailures();
            // 자식 행부터 지운다(세션 행 삭제보다 먼저)
            var jdbc = ctx.getBean(JdbcClient.class);
            jdbc.sql("delete from notification_delivery").update();
            jdbc.sql("delete from visit_photo").update();
            jdbc.sql("delete from visit_log_check").update();
            jdbc.sql("delete from visit_log").update();
            jdbc.sql("delete from asking_price").update();
            jdbc.sql("delete from listing").update();
            jdbc.sql("delete from interest_complex").update();
            Complexes.deleteRecorded(jdbc);
            jdbc.sql("delete from checklist_item").update();
            jdbc.sql("delete from invitation").update();
            jdbc.sql("delete from household_member").update();
            jdbc.sql("delete from household").update();
            ctx.getBean(SessionRows.class).deleteAll();
        }
    }
}
