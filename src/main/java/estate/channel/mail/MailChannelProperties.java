package estate.channel.mail;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 메일 발송 설정. 호스트가 있는데 발신 주소나 서비스 주소가 틀리면 생성자가 던져 애플리케이션이 시작하지 않는다.
 * 예외에는 설정 이름만 넣는다. 주소 해석 예외의 메시지에는 값이 들어가므로 원인으로도 붙이지 않는다.
 */
@ConfigurationProperties("estate.mail")
public record MailChannelProperties(String host, String from, String linkOrigin) {

    public MailChannelProperties {
        if (hasText(host)) {
            if (!isAddress(from)) {
                throw new IllegalArgumentException("estate.mail.from은 메일 주소 하나여야 합니다");
            }
            if (!isOrigin(linkOrigin)) {
                throw new IllegalArgumentException(
                        "estate.mail.link-origin은 https:// 주소이거나 호스트가 localhost인 http:// 주소여야 하고 경로가 없어야 합니다");
            }
        }
    }

    public boolean ready() {
        return hasText(host);
    }

    /** 로그나 단언 실패 출력에 발신 주소가 실리지 않게 한다. */
    @Override
    public String toString() {
        return "MailChannelProperties[host=" + host + ", from=***, linkOrigin=" + linkOrigin + "]";
    }

    private static boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    private static boolean isAddress(String value) {
        if (!hasText(value)) {
            return false;
        }
        try {
            InternetAddress address = new InternetAddress(value, true);
            // 표시 이름이 붙으면 해석한 주소가 넣은 글자와 달라진다
            return !address.isGroup() && value.equals(address.getAddress());
        } catch (AddressException e) {
            return false;
        }
    }

    private static boolean isOrigin(String value) {
        if (!hasText(value)) {
            return false;
        }
        try {
            URI uri = new URI(value);
            boolean allowed = "https".equals(uri.getScheme())
                    || "http".equals(uri.getScheme()) && "localhost".equals(uri.getHost());
            String port = uri.getPort() == -1 ? "" : ":" + uri.getPort();
            // 경로, 질의, #, 사용자 정보가 있으면 다시 조립한 글자와 달라진다
            return allowed && uri.getHost() != null
                    && (uri.getPort() == -1 || uri.getPort() >= 1 && uri.getPort() <= 65535)
                    && value.equals(uri.getScheme() + "://" + uri.getHost() + port);
        } catch (URISyntaxException e) {
            return false;
        }
    }
}
