package estate.trade.collect;

import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * 예약 실행을 켠다. 같은 작업은 앞 실행이 끝난 뒤에 다음을 예약하므로 한 서버에서 겹치지 않고,
 * 여러 서버의 수집과 알림 발송은 권고 잠금이 막는다(011 research R3).
 */
@Configuration(proxyBeanMethods = false)
@EnableScheduling
class SchedulingConfiguration {
}
