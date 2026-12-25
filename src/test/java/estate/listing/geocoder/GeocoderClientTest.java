package estate.listing.geocoder;

import static estate.support.FakeGeocoderServer.DOMAIN;
import static estate.support.FakeGeocoderServer.KEY;
import static estate.support.FakeGeocoderServer.MAP_KEY;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Duration;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import estate.listing.geocoder.GeocodeResult.Status;
import estate.support.FakeGeocoderServer;
import estate.support.FakeGeocoderServer.Reply;
import estate.support.FakeGeocoderServer.Request;
import tools.jackson.databind.ObjectMapper;

/** T006: 지오코더 어댑터와 설정(research R2, R4). 가짜 지오코더로 확인한다. 주소, 좌표, 키는 모두 가짜다. */
class GeocoderClientTest {

    private static final String ADDRESS = "예시동 1-2";
    private static final String MATCHED = "가상시 가상구 예시동 1-2";
    /** 뒤바뀌면 위도 범위를 넘는 값이다. */
    private static final double LNG = 127.25;
    private static final double LAT = 37.5;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);

    @BeforeEach
    void resetServer() {
        FakeGeocoderServer.reset();
    }

    private static GeocoderProperties properties(String key, String domain, Duration readTimeout) {
        return new GeocoderProperties(FakeGeocoderServer.baseUrl(), key, MAP_KEY, domain, 100, TIMEOUT, readTimeout);
    }

    private static GeocoderClient client(GeocoderProperties properties) {
        return new GeocoderClient(properties, new ObjectMapper());
    }

    private static GeocodeResult geocode(String address) {
        return client(properties(KEY, DOMAIN, TIMEOUT)).geocode(address);
    }

    private static GeocodeResult found(String matchedAddress) {
        return new GeocodeResult(Status.FOUND, LAT, LNG, matchedAddress);
    }

    private static GeocodeResult without(Status status) {
        return new GeocodeResult(status, null, null, null);
    }

    private static void assertOnlyParcelRequested() {
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL");
    }

    @Test
    @DisplayName("005/FR-004: 지번과 도로명 요청의 파라미터가 정한 값이고, 한글과 공백과 &, +, %가 든 주소와 키는 디코딩하면 원문과 같다")
    void sendsTheParametersOfTheGuide() {
        String address = "예시동 1-2 가&나+다%라";
        String key = "가짜 키&a+b%c";

        client(properties(key, DOMAIN, TIMEOUT)).geocode(address);

        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
        assertThat(FakeGeocoderServer.requests()).allSatisfy(request -> assertThat(request.query())
                .containsEntry("service", "address")
                .containsEntry("version", "2.0")
                .containsEntry("request", "GetCoord")
                .containsEntry("format", "json")
                .containsEntry("crs", "EPSG:4326")
                .containsEntry("refine", "true")
                .containsEntry("simple", "false")
                .containsEntry("address", address)
                .containsEntry("key", key));
    }

    @Test
    @DisplayName("005/FR-004: 등록한 서비스 주소가 있으면 지번과 도로명 요청 둘 다 domain이 그 값이다")
    void sendsTheRegisteredDomain() {
        client(properties(KEY, DOMAIN, TIMEOUT)).geocode(ADDRESS);

        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
        assertThat(FakeGeocoderServer.requests())
                .allSatisfy(request -> assertThat(request.query()).containsEntry("domain", DOMAIN));
    }

    @Test
    @DisplayName("005/FR-004: 등록한 서비스 주소가 비면 지번과 도로명 요청 둘 다 domain을 보내지 않는다")
    void omitsTheEmptyDomain() {
        client(properties(KEY, "", TIMEOUT)).geocode(ADDRESS);

        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
        assertThat(FakeGeocoderServer.requests())
                .allSatisfy(request -> assertThat(request.query()).doesNotContainKey("domain"));
    }

    @Test
    @DisplayName("005/FR-004: 지번으로 찾으면 한 번만 요청하고 point.x가 경도, point.y가 위도다")
    void findsParcelAddressWithOneRequest() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok(LNG, LAT, MATCHED)));

        assertThat(geocode(ADDRESS)).isEqualTo(found(MATCHED));
        assertOnlyParcelRequested();
    }

    @Test
    @DisplayName("005/FR-004: 좌표가 숫자 문자열로 와도 찾는다")
    void acceptsCoordinatesAsStrings() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok("127.25", "37.5", MATCHED)));

        assertThat(geocode(ADDRESS)).isEqualTo(found(MATCHED));
    }

    @Test
    @DisplayName("005/FR-004: 지번으로 못 찾으면 도로명으로 한 번 더 요청해 찾는다")
    void triesRoadAddressAfterParcelNotFound() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.notFound()));
        FakeGeocoderServer.willReturn(ADDRESS, "ROAD", Reply.body(FakeGeocoderServer.ok(LNG, LAT, MATCHED)));

        assertThat(geocode(ADDRESS)).isEqualTo(found(MATCHED));
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
    }

    @Test
    @DisplayName("005/FR-004: 지번과 도로명 모두 못 찾으면 NOT_FOUND이고 요청은 두 번이다")
    void isNotFoundWhenBothTypesAreNotFound() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.notFound()));
        FakeGeocoderServer.willReturn(ADDRESS, "ROAD", Reply.body(FakeGeocoderServer.notFound()));

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.NOT_FOUND));
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {
            "{\"response\":{\"status\":\"OK\",\"result\":{\"point\":{\"x\":127.25,\"y\":37.5}}}}",
            "{\"response\":{\"status\":\"OK\",\"refined\":{},\"result\":{\"point\":{\"x\":127.25,\"y\":37.5}}}}",
            "{\"response\":{\"status\":\"OK\",\"refined\":{\"text\":\"\"},\"result\":{\"point\":{\"x\":127.25,\"y\":37.5}}}}"})
    @DisplayName("005/FR-004: refined.text가 없거나 비면 좌표는 찾고 찾은 주소는 null이다")
    void hasNoMatchedAddressWhenRefinedTextIsMissing(String body) {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(body));

        assertThat(geocode(ADDRESS)).isEqualTo(found(null));
    }

    @Test
    @DisplayName("005/FR-010: 지오코더의 OVER_REQUEST_LIMIT는 LIMIT_EXCEEDED이고 도로명을 시도하지 않는다")
    void isLimitExceededWhenTheGeocoderLimitIsOver() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL",
                Reply.body(FakeGeocoderServer.error("OVER_REQUEST_LIMIT", "가짜 오류 문장")));

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.LIMIT_EXCEEDED));
        assertOnlyParcelRequested();
    }

    @Test
    @DisplayName("005/FR-010: 그 밖의 ERROR는 UNAVAILABLE이고 도로명을 시도하지 않는다")
    void isUnavailableOnOtherErrors() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL",
                Reply.body(FakeGeocoderServer.error("SYSTEM_ERROR", "가짜 오류 문장")));

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.UNAVAILABLE));
        assertOnlyParcelRequested();
    }

    @ParameterizedTest(name = "[{index}] HTTP {0}")
    @ValueSource(ints = {500, 302})
    @DisplayName("005/FR-010: HTTP 200이 아니면 본문에 좌표가 있어도 UNAVAILABLE이고 도로명을 시도하지 않는다")
    void isUnavailableWhenStatusIsNotOk(int status) {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL",
                Reply.status(status, FakeGeocoderServer.ok(LNG, LAT, MATCHED)));

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.UNAVAILABLE));
        assertOnlyParcelRequested();
    }

    @Test
    @DisplayName("005/FR-010: 연결이 끊기면 UNAVAILABLE이고 도로명을 시도하지 않는다")
    void isUnavailableWhenConnectionIsDropped() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.disconnect());

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.UNAVAILABLE));
        // JDK HttpClient는 응답 없이 끊긴 GET을 한 번 더 보내므로 받은 수를 1로 보지 않는다
        assertThat(FakeGeocoderServer.requests()).isNotEmpty().extracting(Request::type).containsOnly("PARCEL");
    }

    @Test
    @DisplayName("005/FR-010: 응답이 읽기 시간 제한보다 늦으면 UNAVAILABLE이고 도로명을 시도하지 않는다")
    void isUnavailableOnReadTimeout() {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL",
                Reply.body(FakeGeocoderServer.ok(LNG, LAT, MATCHED)).after(Duration.ofMillis(1500)));

        assertThat(client(properties(KEY, DOMAIN, Duration.ofMillis(200))).geocode(ADDRESS))
                .isEqualTo(without(Status.UNAVAILABLE));
        assertOnlyParcelRequested();
    }

    @ParameterizedTest(name = "[{index}] {0}")
    @ValueSource(strings = {
            "<html>not json</html>",
            "{}",
            "{\"response\":{\"status\":\"OK\"}}",
            "{\"response\":{\"status\":\"OK\",\"result\":{\"point\":{\"y\":37.5}}}}",
            "{\"response\":{\"status\":\"OK\",\"result\":{\"point\":{\"x\":127.25}}}}",
            // 좌표는 정상이지만 상태가 OK가 아닌 본문: 상태를 보지 않는 구현이면 찾음이 된다
            "{\"response\":{\"result\":{\"point\":{\"x\":127.25,\"y\":37.5}}}}",
            "{\"response\":{\"status\":\"MAYBE\",\"result\":{\"point\":{\"x\":127.25,\"y\":37.5}}}}"})
    @DisplayName("005/FR-010: JSON이 아니거나 response나 좌표가 없거나 상태가 OK가 아니면 UNAVAILABLE이고 도로명을 시도하지 않는다")
    void isUnavailableWhenBodyCannotBeRead(String body) {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(body));

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.UNAVAILABLE));
        assertOnlyParcelRequested();
    }

    @ParameterizedTest(name = "[{index}] 경도 {0}, 위도 {1}")
    @CsvSource({"180, 90", "-180, -90"})
    @DisplayName("005/FR-004: 경도 180과 -180, 위도 90과 -90은 범위 안이라 찾음이다")
    void findsCoordinatesAtTheEdgeOfTheRange(double lng, double lat) {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok(lng, lat, MATCHED)));

        assertThat(geocode(ADDRESS)).isEqualTo(new GeocodeResult(Status.FOUND, lat, lng, MATCHED));
    }

    @ParameterizedTest(name = "[{index}] 경도 {0}, 위도 {1}")
    @CsvSource({"180.1, 37.5", "-180.1, 37.5", "127.25, 90.1", "127.25, -90.1", "NaN, 37.5", "127.25, NaN"})
    @DisplayName("005/FR-010: 좌표가 범위 밖이거나 숫자가 아니면 UNAVAILABLE이고 도로명을 시도하지 않는다")
    void isUnavailableWhenCoordinatesAreOutOfRange(String lng, String lat) {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok(lng, lat, MATCHED)));

        assertThat(geocode(ADDRESS)).isEqualTo(without(Status.UNAVAILABLE));
        assertOnlyParcelRequested();
    }

    @Test
    @DisplayName("005/FR-013: 사용자별 상한은 1부터이고 0이면 설정 이름만 알리고 키 없이 거절한다")
    void rejectsDailyLimitBelowOne() {
        assertThat(settings("http://localhost/fake", 1, TIMEOUT, TIMEOUT).dailyLimitPerUser()).isEqualTo(1);

        assertRejected("daily-limit-per-user", () -> settings("http://localhost/fake", 0, TIMEOUT, TIMEOUT));
    }

    @Test
    @DisplayName("005/FR-013: 연결 시간이나 읽기 시간이 0이면 설정 이름만 알리고 키 없이 거절한다")
    void rejectsZeroTimeouts() {
        assertRejected("connect-timeout", () -> settings("http://localhost/fake", 1, Duration.ZERO, TIMEOUT));
        assertRejected("read-timeout", () -> settings("http://localhost/fake", 1, TIMEOUT, Duration.ZERO));
    }

    @Test
    @DisplayName("005/FR-013: base-url이 비면 설정 이름만 알리고 키 없이 거절한다")
    void rejectsEmptyBaseUrl() {
        assertRejected("base-url", () -> settings("", 1, TIMEOUT, TIMEOUT));
    }

    @ParameterizedTest(name = "[{index}] key={0}, mapKey={1}")
    @CsvSource(nullValues = "null", value = {"'', '', false", "fake-geocoder-key, '', false", "'', fake-map-key, false",
            "' ', fake-map-key, false", "null, fake-map-key, false", "fake-geocoder-key, fake-map-key, true"})
    @DisplayName("005/FR-010: 키가 비어도 설정은 만들어지고, 키 둘이 다 있을 때만 hasKeys가 참이다")
    void hasKeysOnlyWhenBothKeysExist(String key, String mapKey, boolean expected) {
        GeocoderProperties properties = new GeocoderProperties("http://localhost/fake", key, mapKey, DOMAIN, 1,
                TIMEOUT, TIMEOUT);

        assertThat(properties.hasKeys()).isEqualTo(expected);
    }

    @ParameterizedTest(name = "[{index}] \"{0}\"")
    @ValueSource(strings = {"", " "})
    @DisplayName("005/FR-004: 등록한 서비스 주소가 비거나 공백만이면 null이다")
    void blankDomainIsNull(String domain) {
        assertThat(properties(KEY, domain, TIMEOUT).domain()).isNull();
    }

    @Test
    @DisplayName("005/FR-013: 설정의 toString은 키 둘을 가리고 나머지 값은 보인다")
    void toStringHidesBothKeys() {
        assertThat(properties(KEY, DOMAIN, TIMEOUT).toString()).contains(FakeGeocoderServer.baseUrl(), DOMAIN, "***")
                .doesNotContain(KEY, MAP_KEY);
    }

    private static GeocoderProperties settings(String baseUrl, int dailyLimit, Duration connectTimeout,
            Duration readTimeout) {
        return new GeocoderProperties(baseUrl, KEY, MAP_KEY, DOMAIN, dailyLimit, connectTimeout, readTimeout);
    }

    private static void assertRejected(String setting, Runnable create) {
        assertThatThrownBy(create::run).isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("estate.geocoder." + setting)
                .message().doesNotContain(KEY, MAP_KEY);
    }
}
