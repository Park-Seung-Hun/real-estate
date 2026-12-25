package estate.common.storage;

import java.net.URI;
import java.time.Duration;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.checksums.RequestChecksumCalculation;
import software.amazon.awssdk.core.checksums.ResponseChecksumValidation;
import software.amazon.awssdk.http.urlconnection.UrlConnectionHttpClient;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.S3ClientBuilder;

/** S3 호환 저장소 클라이언트를 만든다. 원본 응답과 사진 어댑터가 함께 쓴다. */
public final class S3Clients {

    private S3Clients() {
    }

    /** timeout은 호출 하나의 전체 시간 상한(재시도 포함)이고 소켓 읽기 상한으로도 쓴다. null이면 둘 다 두지 않는다. */
    public static S3Client create(String endpoint, String region, String accessKey, String secretKey, Duration timeout) {
        S3ClientBuilder builder = S3Client.builder()
                .httpClient(timeout == null
                        ? UrlConnectionHttpClient.create()
                        : UrlConnectionHttpClient.builder().socketTimeout(timeout).build())
                .endpointOverride(URI.create(endpoint))
                .region(Region.of(region))
                .credentialsProvider(StaticCredentialsProvider.create(
                        AwsBasicCredentials.create(accessKey, secretKey)))
                .forcePathStyle(true)
                // 일부 S3 호환 저장소가 SDK 기본 체크섬(CRC32)을 거절해, 필요할 때만 쓴다(003 research R4)
                .requestChecksumCalculation(RequestChecksumCalculation.WHEN_REQUIRED)
                .responseChecksumValidation(ResponseChecksumValidation.WHEN_REQUIRED);
        if (timeout != null) {
            builder.overrideConfiguration(config -> config.apiCallTimeout(timeout));
        }
        return builder.build();
    }
}
