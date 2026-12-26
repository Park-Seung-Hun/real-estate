package estate.listing.photo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import estate.support.ApplicationYml;
import java.time.Duration;
import java.util.Arrays;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.convert.DurationStyle;
import org.springframework.util.unit.DataSize;

/** 사진 설정의 형식 검증, application.yml의 기본값, 비밀값 가리기(research R8). */
class PhotoPropertiesTest {

    private static final String ENDPOINT = "http://localhost:3900";
    private static final String REGION = "fake-region";
    private static final String BUCKET = "photos-fake";
    private static final String ACCESS_KEY = "fake-access-value";
    private static final String SECRET_KEY = "fake-secret-value";
    private static final Duration TIMEOUT = Duration.ofSeconds(10);
    private static final DataSize MAX_UPLOAD_SIZE = DataSize.ofMegabytes(5);

    @ParameterizedTest(name = "{0}")
    @ValueSource(strings = {"endpoint", "region", "bucket", "access-key", "secret-key"})
    @DisplayName("008/FR-014: 저장소 설정 다섯 가운데 하나가 없거나 비었거나 공백뿐이면 그 설정의 이름만 알리고 두 키의 값은 알리지 않는 예외다")
    void rejectsMissingStorageSetting(String missing) {
        assertThat(withStorage(missing, "filled")).as("모두 채운 설정").isNotNull();

        for (String value : Arrays.asList(null, "", "   ")) {
            assertThatThrownBy(() -> withStorage(missing, value))
                    .as("%s=[%s]", missing, value)
                    .isInstanceOf(IllegalArgumentException.class)
                    .message()
                    .contains("estate.photos." + missing)
                    .containsOnlyOnce("estate.photos.")
                    .doesNotContain(ACCESS_KEY, SECRET_KEY);
        }
    }

    @Test
    @DisplayName("008/FR-020: 저장소 호출의 시간 상한이 없거나 0이거나 음수면 설정 이름을 알리는 예외다")
    void rejectsNonPositiveTimeout() {
        assertThat(withLimits(Duration.ofMillis(1), MAX_UPLOAD_SIZE, 100).timeout()).isEqualTo(Duration.ofMillis(1));

        for (Duration value : Arrays.asList(null, Duration.ZERO, Duration.ofMillis(-1))) {
            assertRejected(value, MAX_UPLOAD_SIZE, 100, "estate.photos.timeout");
        }
    }

    @Test
    @DisplayName("008/FR-006: 업로드 용량 상한이 없거나 0이거나 음수면 설정 이름을 알리는 예외다")
    void rejectsNonPositiveMaxUploadSize() {
        assertThat(withLimits(TIMEOUT, DataSize.ofBytes(1), 100).maxUploadSize()).isEqualTo(DataSize.ofBytes(1));

        for (DataSize value : Arrays.asList(null, DataSize.ofBytes(0), DataSize.ofBytes(-1))) {
            assertRejected(TIMEOUT, value, 100, "estate.photos.max-upload-size");
        }
    }

    @Test
    @DisplayName("008/FR-023: 정리가 한 번에 삭제할 수 있는 수는 1이면 되고 0이나 음수면 설정 이름을 알리는 예외다")
    void rejectsCleanupMaxDeleteBelowOne() {
        assertThat(withLimits(TIMEOUT, MAX_UPLOAD_SIZE, 1).cleanupMaxDelete()).isEqualTo(1);

        assertRejected(TIMEOUT, MAX_UPLOAD_SIZE, 0, "estate.photos.cleanup-max-delete");
        assertRejected(TIMEOUT, MAX_UPLOAD_SIZE, -1, "estate.photos.cleanup-max-delete");
    }

    @Test
    @DisplayName("008/FR-006 008/FR-020: application.yml만으로 푼 업로드 용량 상한은 5MB이고 저장소 호출의 시간 상한은 10초다")
    void defaultLimitsAreFiveMegabytesAndTenSeconds() {
        assertThat(DataSize.parse(ApplicationYml.resolve("${estate.photos.max-upload-size}"))).isEqualTo(MAX_UPLOAD_SIZE);
        assertThat(DurationStyle.detectAndParse(ApplicationYml.resolve("${estate.photos.timeout}"))).isEqualTo(TIMEOUT);
    }

    @Test
    @DisplayName("008/FR-011 008/FR-012: application.yml만으로 푼 max-swallow-size는 업로드 용량 상한보다 크다. 작으면 본문을 읽기 전에 거절한 업로드의 연결이 끊긴다")
    void swallowsMoreThanTheUploadLimit() {
        assertThat(DataSize.parse(ApplicationYml.resolve("${server.tomcat.max-swallow-size}")))
                .isGreaterThan(DataSize.parse(ApplicationYml.resolve("${estate.photos.max-upload-size}")));
    }

    @Test
    @DisplayName("008/FR-014: toString은 두 키를 ***로 가리고 나머지 값은 보인다")
    void toStringHidesKeys() {
        assertThat(withLimits(TIMEOUT, MAX_UPLOAD_SIZE, 100).toString())
                .contains(ENDPOINT, REGION, BUCKET, TIMEOUT.toString(), MAX_UPLOAD_SIZE.toString(), "100", "***")
                .doesNotContain(ACCESS_KEY, SECRET_KEY);
    }

    /** 저장소 설정 하나만 바꾸고 나머지는 모두 채운다. */
    private static PhotoProperties withStorage(String name, String value) {
        return new PhotoProperties(
                name.equals("endpoint") ? value : ENDPOINT,
                name.equals("region") ? value : REGION,
                name.equals("bucket") ? value : BUCKET,
                name.equals("access-key") ? value : ACCESS_KEY,
                name.equals("secret-key") ? value : SECRET_KEY,
                TIMEOUT, MAX_UPLOAD_SIZE, 100);
    }

    private static PhotoProperties withLimits(Duration timeout, DataSize maxUploadSize, int cleanupMaxDelete) {
        return new PhotoProperties(ENDPOINT, REGION, BUCKET, ACCESS_KEY, SECRET_KEY,
                timeout, maxUploadSize, cleanupMaxDelete);
    }

    private static void assertRejected(Duration timeout, DataSize maxUploadSize, int cleanupMaxDelete, String name) {
        assertThatThrownBy(() -> withLimits(timeout, maxUploadSize, cleanupMaxDelete))
                .as("%s: %s, %s, %s", name, timeout, maxUploadSize, cleanupMaxDelete)
                .isInstanceOf(IllegalArgumentException.class)
                .message()
                .contains(name)
                .doesNotContain(ACCESS_KEY, SECRET_KEY);
    }
}
