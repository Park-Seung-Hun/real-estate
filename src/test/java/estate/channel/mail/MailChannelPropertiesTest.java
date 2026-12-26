package estate.channel.mail;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

import estate.support.ApplicationYml;

/** 메일 설정의 검사, application.yml의 기본값, 발신 주소 가리기(009 research R1, R7). 주소는 모두 가짜다. */
class MailChannelPropertiesTest {

    private static final String HOST = "mail.example.com";
    private static final String FROM = "alerts@example.com";
    private static final String LINK_ORIGIN = "https://example.com";
    private static final String FROM_NAME = "estate.mail.from";
    private static final String LINK_ORIGIN_NAME = "estate.mail.link-origin";

    @ParameterizedTest(name = "[{0}]")
    @NullSource
    @ValueSource(strings = {"", "   "})
    @DisplayName("009/FR-013: 메일 서버 호스트가 비면 발신 주소와 서비스 주소가 비어도 만들어지고 준비되지 않은 상태다")
    void withoutHostIsNotReady(String host) {
        assertThat(new MailChannelProperties(host, "", "").ready()).isFalse();
    }

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"https://example.com", "https://example.com:1", "https://example.com:65535", "http://localhost:8080"})
    @DisplayName("009/FR-013: 호스트와 발신 주소가 있고 서비스 주소가 https://이거나 호스트가 localhost인 http://이면 준비된 상태다")
    void withAllSettingsIsReady(String linkOrigin) {
        assertThat(new MailChannelProperties(HOST, FROM, linkOrigin).ready()).isTrue();
    }

    @ParameterizedTest(name = "[{0}]")
    @NullSource
    @ValueSource(strings = {"", "   ", "alerts.example.com", "Alerts <alerts@example.com>"})
    @DisplayName("009/FR-013: 호스트가 있는데 발신 주소가 비었거나 주소 하나만 있는 메일 주소 형식이 아니면 그 설정의 이름을 알리는 예외다")
    void rejectsInvalidFrom(String from) {
        assertThatThrownBy(() -> new MailChannelProperties(HOST, from, LINK_ORIGIN))
                .isInstanceOf(IllegalArgumentException.class)
                .message().contains(FROM_NAME).doesNotContain(LINK_ORIGIN_NAME);
    }

    @ParameterizedTest(name = "[{0}]")
    @NullSource
    @ValueSource(strings = {"", "   ", "http://example.com", "http://localhost.example.com", "ftp://example.com",
            "https://example.com/", "https://example.com/app", "https://example.com?from=mail", "https://example.com#top",
            "https://user@example.com", "https://exam ple.com", "https://example.com:99999", "https://example.com:0"})
    @DisplayName("009/FR-013: 호스트가 있는데 서비스 주소가 비었거나, https://도 호스트가 localhost인 http://도 아니거나, 호스트와 포트 말고 다른 것(경로, 끝의 /, 질의, #, 사용자 정보, 범위 밖의 포트)이 있거나 주소로 읽을 수 없으면 그 설정의 이름을 알리는 예외다")
    void rejectsInvalidLinkOrigin(String linkOrigin) {
        assertThatThrownBy(() -> new MailChannelProperties(HOST, FROM, linkOrigin))
                .isInstanceOf(IllegalArgumentException.class)
                .message().contains(LINK_ORIGIN_NAME).doesNotContain(FROM_NAME);
    }

    @Test
    @DisplayName("009/FR-014 research R1: application.yml만으로 푼 메일 서버의 시간 제한은 접속 5초, 읽기 10초, 쓰기 10초이고, STARTTLS를 사용하고 요구하며 서버 인증서의 이름을 확인한다")
    void defaultTimeoutsAndEncryption() {
        Map.of("connectiontimeout", "5000", "timeout", "10000", "writetimeout", "10000",
                "starttls.enable", "true", "starttls.required", "true", "ssl.checkserveridentity", "true")
                .forEach((name, expected) -> assertThat(ApplicationYml.resolve("${spring.mail.properties.mail.smtp." + name + "}"))
                        .as("mail.smtp.%s", name).isEqualTo(expected));
    }

    @Test
    @DisplayName("009/FR-023: 발신 주소나 서비스 주소가 틀린 예외의 메시지에는 넣은 값이 없고 원인 예외도 없다")
    void exceptionHidesValues() {
        assertThatThrownBy(() -> new MailChannelProperties(HOST, "leak-check-from", LINK_ORIGIN))
                .isInstanceOf(IllegalArgumentException.class)
                .hasNoCause()
                .message().contains(FROM_NAME).doesNotContain("leak-check", HOST, LINK_ORIGIN);
        assertThatThrownBy(() -> new MailChannelProperties(HOST, FROM, "http://leak-check.example.com"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasNoCause()
                .message().contains(LINK_ORIGIN_NAME).doesNotContain("leak-check", HOST, FROM);
    }

    @Test
    @DisplayName("009/FR-023: toString은 발신 주소를 가리고 나머지 값은 보인다")
    void toStringHidesFrom() {
        MailChannelProperties properties = new MailChannelProperties(HOST, FROM, LINK_ORIGIN);

        assertThat(properties.from()).isEqualTo(FROM);
        assertThat(properties.toString()).contains(HOST, LINK_ORIGIN).doesNotContain(FROM);
    }
}
