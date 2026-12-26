package estate.support;

import java.time.Clock;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * {@code @LoginIntegrationTest}가 가져오는 설정. 메인의 {@code clock} 빈과 이름이 같으면 Boot가 덮어쓰기를 막아 컨텍스트가 죽으므로
 * 다른 이름의 {@code @Primary} 빈을 더한다(Clock을 받는 곳은 이 빈을 받음. 메인 빈이 아직 없어도 동작함).
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestSupportConfiguration {

    @Bean
    @Primary
    MutableClock mutableClock() {
        return new MutableClock();
    }

    /** 메인의 photoStore 빈(S3)도 뜨지만 {@code PhotoStore}를 받는 곳은 이 빈을 받는다. */
    @Bean
    @Primary
    FakePhotoStore fakePhotoStore(MutableClock clock) {
        return new FakePhotoStore(clock);
    }

    /** Spring이 시작할 때 discovery 문서를 읽으므로 issuer 주소를 컨텍스트 시작 때 넣는다. */
    @Bean
    static DynamicPropertyRegistrar fakeGoogleProperties() {
        return registry -> {
            registry.add("spring.security.oauth2.client.provider.google.issuer-uri", FakeGoogleServer::issuer);
            registry.add("estate.oidc.allowed-issuers[0]", FakeGoogleServer::issuer);
            registry.add("estate.oidc.allowed-issuers[1]", () -> "accounts.google.com");
        };
    }

    /** 지오코더 설정을 한 곳에서 채워 테스트 클래스마다 컨텍스트를 새로 띄우지 않는다(005 research R9). */
    @Bean
    static DynamicPropertyRegistrar fakeGeocoderProperties() {
        return registry -> {
            registry.add("estate.geocoder.base-url", FakeGeocoderServer::baseUrl);
            registry.add("estate.geocoder.key", () -> FakeGeocoderServer.KEY);
            registry.add("estate.geocoder.map-key", () -> FakeGeocoderServer.MAP_KEY);
            registry.add("estate.geocoder.domain", () -> FakeGeocoderServer.DOMAIN);
            registry.add("estate.geocoder.daily-limit-per-user", () -> "3");
            registry.add("estate.geocoder.read-timeout", () -> "1s");
        };
    }

    /** 메일 설정을 한 곳에서 채워 테스트 클래스마다 컨텍스트를 새로 띄우지 않는다(009 research R11). */
    @Bean
    static DynamicPropertyRegistrar fakeMailProperties() {
        return registry -> {
            registry.add("estate.mail.host", () -> "localhost");
            registry.add("spring.mail.port", FakeMailServer::port);
            registry.add("estate.mail.from", () -> "alerts@example.com");
            registry.add("estate.mail.link-origin", () -> "https://example.com");
            registry.add("spring.mail.properties.mail.smtp.starttls.enable", () -> "false");
            registry.add("spring.mail.properties.mail.smtp.starttls.required", () -> "false");
            registry.add("spring.mail.properties.mail.smtp.timeout", () -> "1000");
        };
    }

    @Bean
    SessionRows sessionRows(JdbcClient jdbc) {
        return new SessionRows(jdbc);
    }
}
