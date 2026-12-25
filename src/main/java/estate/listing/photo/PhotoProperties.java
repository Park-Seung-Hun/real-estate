package estate.listing.photo;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.util.unit.DataSize;

/**
 * 사진 버킷(S3 호환 저장소) 설정(008 research R8). 형식이 틀리면 생성자가 던져 애플리케이션이 시작하지 않는다.
 * 예외 메시지에는 설정 이름만 넣고 저장소 키 값은 넣지 않는다.
 */
@ConfigurationProperties("estate.photos")
public record PhotoProperties(String endpoint, String region, String bucket, String accessKey, String secretKey,
        Duration timeout, DataSize maxUploadSize, int cleanupMaxDelete) {

    public PhotoProperties {
        requireText(endpoint, "estate.photos.endpoint");
        requireText(region, "estate.photos.region");
        requireText(bucket, "estate.photos.bucket");
        requireText(accessKey, "estate.photos.access-key");
        requireText(secretKey, "estate.photos.secret-key");
        if (timeout == null || timeout.isZero() || timeout.isNegative()) {
            throw new IllegalArgumentException("estate.photos.timeout은 양수여야 합니다");
        }
        if (maxUploadSize == null || maxUploadSize.toBytes() <= 0) {
            throw new IllegalArgumentException("estate.photos.max-upload-size는 양수여야 합니다");
        }
        if (cleanupMaxDelete < 1) {
            throw new IllegalArgumentException("estate.photos.cleanup-max-delete는 1 이상이어야 합니다");
        }
    }

    /** 로그나 단언 실패 출력에 저장소 키가 실리지 않게 한다. */
    @Override
    public String toString() {
        return "PhotoProperties[endpoint=" + endpoint + ", region=" + region + ", bucket=" + bucket
                + ", accessKey=***, secretKey=***, timeout=" + timeout + ", maxUploadSize=" + maxUploadSize
                + ", cleanupMaxDelete=" + cleanupMaxDelete + "]";
    }

    private static void requireText(String value, String name) {
        if (value == null || value.isBlank()) {
            throw new IllegalArgumentException(name + "이 비어 있습니다");
        }
    }
}
