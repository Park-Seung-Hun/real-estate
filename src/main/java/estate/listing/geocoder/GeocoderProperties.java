package estate.listing.geocoder;

import java.time.Duration;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * 지오코더와 지도 표시 설정(research R2). 형식이 틀리면 생성자가 던져 애플리케이션이 시작하지 않는다.
 * 예외 메시지에는 설정 이름만 넣고 인증키 값은 넣지 않는다.
 */
@ConfigurationProperties("estate.geocoder")
public record GeocoderProperties(String baseUrl, String key, String mapKey, String domain,
        int dailyLimitPerUser, Duration connectTimeout, Duration readTimeout) {

    public GeocoderProperties {
        domain = domain == null || domain.isBlank() ? null : domain;
        if (baseUrl == null || baseUrl.isBlank()) {
            throw new IllegalArgumentException("estate.geocoder.base-url이 비어 있습니다");
        }
        if (dailyLimitPerUser < 1) {
            throw new IllegalArgumentException("estate.geocoder.daily-limit-per-user는 1 이상이어야 합니다");
        }
        requirePositive(connectTimeout, "estate.geocoder.connect-timeout");
        requirePositive(readTimeout, "estate.geocoder.read-timeout");
    }

    /** 키 둘 가운데 하나라도 비면 지오코더를 호출하지 않는다. */
    public boolean hasKeys() {
        return key != null && !key.isBlank() && mapKey != null && !mapKey.isBlank();
    }

    /** 로그나 단언 실패 출력에 인증키가 실리지 않게 한다. */
    @Override
    public String toString() {
        return "GeocoderProperties[baseUrl=" + baseUrl + ", key=***, mapKey=***, domain=" + domain
                + ", dailyLimitPerUser=" + dailyLimitPerUser + ", connectTimeout=" + connectTimeout
                + ", readTimeout=" + readTimeout + "]";
    }

    private static void requirePositive(Duration value, String name) {
        if (value == null || value.isZero() || value.isNegative()) {
            throw new IllegalArgumentException(name + "은 양수여야 합니다");
        }
    }
}
