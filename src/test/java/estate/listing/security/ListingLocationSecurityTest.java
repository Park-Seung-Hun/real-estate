package estate.listing.security;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static estate.support.Https.https;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.function.Executable;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.listing.application.ListingLocationService.MapLocation;
import estate.listing.geocoder.GeocodeResult;
import estate.support.Complexes;
import estate.support.FakeGeocoderServer;
import estate.support.FakeGeocoderServer.Reply;
import estate.support.FakeGeocoderServer.Request;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.Households.World;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.MutableClock;
import estate.support.SessionRows;

/**
 * T012 B1 B2: 저장된 매물의 위치 요청이 거절되는 순서와 본문(005 FR-011, FR-012). 거절된 요청은 지오코더를 부르지 않는다.
 * T022 B2: 입력한 주소의 위치 요청이 거절되는 순서와 본문(005 FR-011, contracts LocateAddress).
 * T032 B3: 두 경로가 함께 쓰는 하루 상한과 세지 않는 거절(005 FR-008, FR-009, research R5, 결정 기록 0015). 세는 규칙은 LocationLimiterTest가 본다.
 * T013 T023 B4: 위치 요청의 로그와 응답에 주소, 찾은 주소, 키가 새지 않음(005 FR-013, research R7, 결정 기록 0012).
 * 사용자별 상한(3)은 테스트 사이에 비우지 않으므로 사례마다 새 사용자이고, 지오코더가 받은 요청을 함께 본다. 주소와 키는 모두 가짜다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
@ExtendWith(OutputCaptureExtension.class)
class ListingLocationSecurityTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String INTEREST = "/api/v1/household/interest-complexes/";
    private static final String ADDRESS = "예시동 123-4";
    private static final String MATCHED = "가상시 가상구 예시동 123-4";
    private static final String FOUND = FakeGeocoderServer.ok(127.25, 37.5, MATCHED);
    /** 공백이 +인 모양. */
    private static final String ENCODED = URLEncoder.encode(ADDRESS, StandardCharsets.UTF_8);
    /** 없는 번호, 숫자가 아닌 값, long 범위를 넘는 값. */
    private static final List<String> MISSING = List.of(String.valueOf(Long.MAX_VALUE), "abc", "9223372036854775808");

    private static final String LOCATE = ListingWrite.LISTINGS + "location";
    /** 코드 포인트는 하나이고 UTF-16으로는 둘인 글자. 글자 수를 코드 포인트로 세는지도 함께 본다. */
    private static final String WIDE = "\uD842\uDFB7";
    // contracts/openapi.yaml components.responses의 Forbidden(originRejected), ValidationFailed 예시
    private static final String ORIGIN_REJECTED = """
            {"type": "https://example.com/problems/origin-rejected", "title": "허용하지 않은 요청입니다", "status": 403,
             "detail": "서비스 화면에서 다시 시도해 주세요.", "code": "ORIGIN_REJECTED"}""";
    private static final String VALIDATION_FAILED = """
            {"type": "https://example.com/problems/validation-failed", "title": "입력값이 올바르지 않습니다", "status": 400,
             "detail": "입력값 하나를 확인해 주세요.", "code": "VALIDATION_FAILED", "errors": [{"pointer": "%s", "detail": "%s"}]}""";
    private static final String INVALID_ADDRESS = VALIDATION_FAILED.formatted("#/address", "주소는 1자 이상 100자 이하로 입력해 주세요.");
    private static final String UNKNOWN_FIELD = VALIDATION_FAILED.formatted("#", "알 수 없는 필드가 있습니다.");
    private static final String UNREADABLE_BODY = VALIDATION_FAILED.formatted("#", "요청 본문을 읽을 수 없습니다.");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;
    @Autowired
    MutableClock clock;

    private Households households;
    private Complexes complexes;
    private long complex;

    @BeforeEach
    void setUp() {
        households = new Households(mvc, jdbc, sessions);
        complexes = new Complexes(jdbc);
        complex = complexes.complex("예시마을 1단지");
    }

    @Test
    @DisplayName("005/FR-012 005/SC-004 005/US1-7: 다른 가구의 매물은 그 가구가 같은 단지를 관심 단지로 두었든 아니든 없는 번호, 숫자가 아닌 값, long 범위를 넘는 값과 글자까지 같은 404이고 지오코더를 부르지 않는다")
    void otherHouseholdListingIsTheSameNotFound() throws Exception {
        World world = households.world();
        long id = registerFound(world.ownerA());
        List<String> ids = new ArrayList<>(MISSING);
        ids.add(String.valueOf(id));

        List<String> bodies = new ArrayList<>();
        for (boolean withInterest : new boolean[] {false, true}) {
            if (withInterest) {
                complexes.interest(world.householdB(), complex);
            }
            for (String target : ids) {
                MvcResult result = locate(world.ownerB(), target);
                expectExactProblem(result, 404, ResponseOrderSecurityTest.NOT_FOUND);
                bodies.add(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
            }
        }
        assertThat(bodies).as("모든 404 본문이 글자까지 같다").containsOnly(bodies.getFirst());
        assertThat(FakeGeocoderServer.requests()).isEmpty();

        expectFoundThroughGeocoder(world.memberA(), id);
    }

    @Test
    @DisplayName("005/FR-011 005/US1-9: 로그인 없음 401과 가구 없음 403 NO_HOUSEHOLD가 없는 번호와 다른 가구 매물의 404보다 먼저이고 지오코더를 부르지 않는다")
    void loginAndHouseholdComeBeforeNotFound() throws Exception {
        World world = households.world();
        long id = registerFound(world.ownerA());

        for (String target : List.of(String.valueOf(Long.MAX_VALUE), String.valueOf(id))) {
            expectExactProblem(mvc.perform(https(get(path(target)))).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
            expectExactProblem(locate(world.loner(), target), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        }
        assertThat(FakeGeocoderServer.requests()).isEmpty();

        expectFoundThroughGeocoder(world.ownerA(), id);
    }

    @Test
    @DisplayName("005/FR-011 005/US1-8: 관심 단지에서 뺀 단지의 매물은 409 COMPLEX_NOT_INTEREST이고 다른 가구 사람에게는 404이며 지오코더를 부르지 않는다")
    void removedComplexListingIsConflict() throws Exception {
        World world = households.world();
        long id = registerFound(world.ownerA());
        mvc.perform(write(delete(INTEREST + complex), world.ownerA())).andExpect(status().isNoContent());

        expectExactProblem(locate(world.ownerA(), String.valueOf(id)), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(locate(world.memberA(), String.valueOf(id)), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        expectExactProblem(locate(world.ownerB(), String.valueOf(id)), 404, ResponseOrderSecurityTest.NOT_FOUND);
        assertThat(FakeGeocoderServer.requests()).isEmpty();

        mvc.perform(write(put(INTEREST + complex), world.ownerA())).andExpect(status().isNoContent());
        expectFoundThroughGeocoder(world.ownerA(), id);
    }

    @Test
    @DisplayName("005/FR-011 005/US2-9: 입력한 주소가 101자여도 로그인 없음 401, 다른 Origin 403 ORIGIN_REJECTED, 가구 없음 403 NO_HOUSEHOLD가 차례로 400보다 먼저이고 지오코더를 부르지 않는다")
    void loginOriginAndHouseholdComeBeforeValidation() throws Exception {
        World world = households.world();
        String invalid = addressBody(WIDE.repeat(101));

        // 앞 단계에 걸리는 요청은 뒤 단계에도 걸린다. 순서가 바뀌면 본문이 달라진다
        expectExactProblem(locateAddress(https(post(LOCATE)).header(HttpHeaders.ORIGIN, "https://evil.example.com"), invalid), 401,
                ResponseOrderSecurityTest.UNAUTHENTICATED);
        expectExactProblem(locateAddress(secure(post(LOCATE), world.loner()).header(HttpHeaders.ORIGIN, "https://evil.example.com"), invalid),
                403, ORIGIN_REJECTED);
        expectExactProblem(locateAddress(write(post(LOCATE), world.loner()), invalid), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        expectExactProblem(locateAddress(write(post(LOCATE), world.memberA()), invalid), 400, INVALID_ADDRESS);
        assertThat(FakeGeocoderServer.requests()).isEmpty();
    }

    static Stream<Arguments> invalidBodies() {
        return Stream.of(
                Arguments.of("빈 글자", addressBody(""), INVALID_ADDRESS),
                Arguments.of("공백만", addressBody("   "), INVALID_ADDRESS),
                Arguments.of("101자", addressBody(WIDE.repeat(101)), INVALID_ADDRESS),
                Arguments.of("숫자", "{\"address\": 123}", INVALID_ADDRESS),
                Arguments.of("null", "{\"address\": null}", INVALID_ADDRESS),
                Arguments.of("배열", "{\"address\": [\"예시동 123-4\"]}", INVALID_ADDRESS),
                Arguments.of("address 없음", "{}", INVALID_ADDRESS),
                Arguments.of("알 수 없는 필드", "{\"address\": \"예시동 123-4\", \"complexId\": 1}", UNKNOWN_FIELD),
                Arguments.of("깨진 JSON", "{\"address\": ", UNREADABLE_BODY),
                Arguments.of("빈 본문", "", UNREADABLE_BODY));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("invalidBodies")
    @DisplayName("005/FR-011 005/US2-8: 입력한 주소의 본문이 계약과 다르면 정한 pointer와 문장의 400이고 지오코더를 부르지 않는다")
    void invalidBodyIsRejectedWithoutGeocoder(String label, String body, String expected) throws Exception {
        Person person = households.newPerson();
        households.createHousehold(person);

        expectExactProblem(locateAddress(write(post(LOCATE), person), body), 400, expected);
        assertThat(FakeGeocoderServer.requests()).isEmpty();
    }

    @Test
    @DisplayName("005/FR-011 005/US2-8: 앞뒤 공백을 뺀 1자와 100자 주소는 200이고 공백을 뺀 주소가 지오코더에 전달된다")
    void addressWithinTheRangeReachesTheGeocoder() throws Exception {
        Person person = households.newPerson();
        households.createHousehold(person);
        String longest = WIDE.repeat(100);
        for (String address : List.of("가", longest)) {
            FakeGeocoderServer.willReturn(address, "PARCEL", Reply.body(FOUND));
        }

        for (String address : List.of("가", longest, "  " + longest + "  ")) {
            MvcResult result = locateAddress(write(post(LOCATE), person), addressBody(address));
            assertThat(result.getResponse().getStatus()).isEqualTo(200);
            assertThat(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("result").asString()).isEqualTo("FOUND");
        }
        assertThat(FakeGeocoderServer.requests()).extracting(Request::address).containsExactly("가", longest, longest);
    }

    @Test
    @DisplayName("005/FR-008 005/FR-009 005/SC-003 005/US3-1 005/US3-2: 두 경로를 섞어 상한 3을 채우면 두 경로 모두 지오코더를 부르지 않고 200 LIMIT_EXCEEDED와 null 필드이고, 같은 가구의 다른 구성원은 FOUND다")
    void limitIsSharedByBothPathsAndCountedPerUser() throws Exception {
        clock.freezeToday();
        World world = households.world();
        long id = registerFound(world.ownerA());

        expectThreeFoundThenLimited(world.ownerA(), id);
        expectLimited(locateAddress(write(post(LOCATE), world.ownerA()), addressBody(ADDRESS)));
        assertThat(FakeGeocoderServer.requests()).hasSize(3);

        assertThat(resultOf(locate(world.memberA(), String.valueOf(id)))).isEqualTo("FOUND");
        assertThat(FakeGeocoderServer.requests()).hasSize(4);
    }

    @Test
    @DisplayName("005/FR-008: 로그인 없음 401로 거절된 요청은 상한에 세지 않는다")
    void unauthenticatedRequestsAreNotCounted() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();
        households.createHousehold(person);
        long id = registerFound(person);

        for (int i = 0; i < 4; i++) {
            expectExactProblem(mvc.perform(https(get(path(String.valueOf(id))))).andReturn(), 401, ResponseOrderSecurityTest.UNAUTHENTICATED);
        }
        expectThreeFoundThenLimited(person, id);
    }

    @Test
    @DisplayName("005/FR-008: 가구 없음 403으로 거절된 요청은 상한에 세지 않아 가구를 만든 뒤 세 번 된다")
    void requestsWithoutHouseholdAreNotCounted() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();

        for (int i = 0; i < 4; i++) {
            expectExactProblem(locateAddress(write(post(LOCATE), person), addressBody(ADDRESS)), 403, ResponseOrderSecurityTest.NO_HOUSEHOLD);
        }
        households.createHousehold(person);
        expectThreeFoundThenLimited(person, registerFound(person));
    }

    @Test
    @DisplayName("005/FR-008: 다른 가구의 매물이라 404로 거절된 요청은 상한에 세지 않는다")
    void notFoundRequestsAreNotCounted() throws Exception {
        clock.freezeToday();
        World world = households.world();
        long other = registerFound(world.ownerA());

        for (int i = 0; i < 4; i++) {
            expectExactProblem(locate(world.ownerB(), String.valueOf(other)), 404, ResponseOrderSecurityTest.NOT_FOUND);
        }
        expectThreeFoundThenLimited(world.ownerB(), registerFound(world.ownerB()));
    }

    @Test
    @DisplayName("005/FR-008: 입력한 주소가 101자라 400으로 거절된 요청은 상한에 세지 않는다")
    void invalidRequestsAreNotCounted() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();
        households.createHousehold(person);

        for (int i = 0; i < 4; i++) {
            expectExactProblem(locateAddress(write(post(LOCATE), person), addressBody(WIDE.repeat(101))), 400, INVALID_ADDRESS);
        }
        expectThreeFoundThenLimited(person, registerFound(person));
    }

    @Test
    @DisplayName("005/FR-008: 관심 단지에서 뺀 단지의 매물이라 409로 거절된 요청은 상한에 세지 않는다")
    void removedComplexRequestsAreNotCounted() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();
        households.createHousehold(person);
        long removed = registerFound(person);
        mvc.perform(write(delete(INTEREST + complex), person)).andExpect(status().isNoContent());

        for (int i = 0; i < 4; i++) {
            expectExactProblem(locate(person, String.valueOf(removed)), 409, RemovedComplexSecurityTest.COMPLEX_NOT_INTEREST);
        }
        expectThreeFoundThenLimited(person,
                ListingWrite.register(mvc, person.cookie(), complexes.complex("예시마을 2단지"), ADDRESS));
    }

    @Test
    @DisplayName("005/FR-008 005/US3-5: 지오코더 ERROR로 끝난 요청도 한 번으로 세어, 그 뒤 두 번 성공하면 네 번째는 지오코더를 부르지 않고 LIMIT_EXCEEDED다")
    void failedRequestIsCounted() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();
        households.createHousehold(person);
        String id = String.valueOf(registerFound(person));

        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.error("SYSTEM_ERROR", "가짜 오류 문장")));
        assertThat(resultOf(locate(person, id))).isEqualTo("UNAVAILABLE");
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FOUND));
        assertThat(resultOf(locate(person, id))).isEqualTo("FOUND");
        assertThat(resultOf(locate(person, id))).isEqualTo("FOUND");
        assertThat(FakeGeocoderServer.requests()).hasSize(3);

        expectLimited(locate(person, id));
        assertThat(FakeGeocoderServer.requests()).hasSize(3);
    }

    @Test
    @DisplayName("005/FR-008: 지번과 도로명으로 두 번 호출한 요청은 한 번으로 세어, 세 번 요청하면 지오코더 호출은 여섯 번이고 네 번째는 LIMIT_EXCEEDED다")
    void requestCallingTheGeocoderTwiceIsCountedOnce() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();
        households.createHousehold(person);

        // 응답을 정하지 않은 주소는 지번과 도로명 모두 NOT_FOUND다
        for (int i = 0; i < 3; i++) {
            assertThat(resultOf(locateAddress(write(post(LOCATE), person), addressBody(ADDRESS)))).isEqualTo("NOT_FOUND");
        }
        assertThat(FakeGeocoderServer.requests()).hasSize(6);

        expectLimited(locateAddress(write(post(LOCATE), person), addressBody(ADDRESS)));
        assertThat(FakeGeocoderServer.requests()).hasSize(6);
    }

    @Test
    @DisplayName("005/FR-006 005/US3-1: 상한에 도달해도 매물 등록, 수정, 상태 바꾸기, 삭제가 된다")
    void listingsAreStillManagedAtTheLimit() throws Exception {
        clock.freezeToday();
        Person person = households.newPerson();
        households.createHousehold(person);
        expectThreeFoundThenLimited(person, registerFound(person));

        long id = registerFound(person);
        for (ListingWrite op : List.of(ListingWrite.UPDATE, ListingWrite.STATUS)) {
            mvc.perform(op.mock(String.valueOf(id), op.validBody(0)).cookie(person.cookie())).andExpect(status().isNoContent());
        }
        JsonNode saved = ListingWrite.read(mvc, person.cookie(), id);
        assertThat(saved.path("address").asString()).isEqualTo("예시동 고친WR 7-7");
        assertThat(saved.path("status").asString()).isEqualTo("보류");
        mvc.perform(ListingWrite.DELETE.mock(String.valueOf(id), null).cookie(person.cookie())).andExpect(status().isNoContent());
    }

    /** 지번 요청에 지오코더가 보인 동작 하나와 그때의 result, 로그 문장(정규식). 못 찾음은 도로명까지 요청한다. logged가 null이면 어댑터가 로그를 남기지 않는다. */
    enum Outcome {
        SUCCESS(Reply.body(FOUND), "FOUND", null),
        NOT_FOUND(Reply.body(FakeGeocoderServer.notFound()), "NOT_FOUND", null),
        ERROR_ECHOES_ADDRESS(Reply.body(FakeGeocoderServer.error("INVALID_KEY", "입력한 값 " + ADDRESS + " " + FakeGeocoderServer.KEY)),
                "UNAVAILABLE", "지오코더 호출 실패: INVALID_KEY"),
        HTTP_500(Reply.status(500, ADDRESS + " " + ENCODED + " " + FakeGeocoderServer.KEY), "UNAVAILABLE", "지오코더 호출 실패: HTTP 500"),
        // 감싼 예외가 아니라 원인 예외의 이름이 남는다(research R7). 정확한 이름은 JDK마다 다를 수 있다
        DISCONNECTED(Reply.disconnect(), "UNAVAILABLE", "지오코더 호출 실패: (?!ResourceAccessException)\\w+Exception"),
        // 테스트 설정의 읽기 시간은 1초다
        TIMEOUT(Reply.body(FOUND).after(Duration.ofMillis(1500)), "UNAVAILABLE", "지오코더 호출 실패: \\w*Timeout\\w*Exception"),
        OVER_REQUEST_LIMIT(Reply.body(FakeGeocoderServer.error("OVER_REQUEST_LIMIT",
                "입력한 값 " + ADDRESS + " " + ENCODED + " " + FakeGeocoderServer.KEY)), "LIMIT_EXCEEDED", "지오코더 호출 실패: OVER_REQUEST_LIMIT"),
        NOT_JSON(Reply.body("<html>" + ADDRESS + " " + FakeGeocoderServer.KEY + "</html>"), "UNAVAILABLE",
                "지오코더 호출 실패: 해석하지 못한 응답"),
        UNKNOWN_CODE(Reply.body(FakeGeocoderServer.error(ADDRESS, "가짜 오류 문장")), "UNAVAILABLE", "지오코더 호출 실패: 알 수 없는 코드");

        private final Reply reply;
        private final String result;
        private final String logged;

        Outcome(Reply reply, String result, String logged) {
            this.reply = reply;
            this.result = result;
            this.logged = logged;
        }
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource
    @DisplayName("005/FR-013 005/SC-005 005/US3-9: 성공, 못 찾음, 오류로 끝난 위치 요청의 로그에 주소, 찾은 주소, 키 둘, 지오코더 요청 주소가 없고 실패의 종류만 남으며, 지도 표시 키와 찾은 주소와 서비스 주소는 FOUND 응답에만 있다")
    void leaksNothing(Outcome outcome, CapturedOutput output) throws Exception {
        expectOutcomeWithoutLeak(outcome, output);
    }

    @ParameterizedTest(name = "{0}")
    @EnumSource
    @DisplayName("005/FR-013 005/SC-005 005/US3-9: estate와 HTTP 클라이언트 로거를 DEBUG로 바꿔도 위치 요청의 로그와 응답에 주소, 찾은 주소, 키가 새지 않는다")
    void leaksNothingAtDebugLevel(Outcome outcome, CapturedOutput output) throws Throwable {
        atDebugLevel(output, () -> expectOutcomeWithoutLeak(outcome, output));
    }

    @Test
    @DisplayName("005/FR-013 005/SC-005: 입력한 주소의 위치 요청이 400, 성공, 오류로 끝난 뒤 로그에 주소, 찾은 주소, 키 둘이 없고, 400 응답에 주소와 키가 없으며, 지도 표시 키와 찾은 주소와 서비스 주소는 FOUND 응답에만 있다")
    void typedAddressLeaksNothing(CapturedOutput output) throws Exception {
        expectTypedAddressWithoutLeak(output);
    }

    @Test
    @DisplayName("005/FR-013 005/SC-005: estate와 HTTP 클라이언트 로거를 DEBUG로 바꿔도 입력한 주소의 위치 요청의 로그와 응답에 주소, 찾은 주소, 키가 새지 않는다")
    void typedAddressLeaksNothingAtDebugLevel(CapturedOutput output) throws Throwable {
        atDebugLevel(output, () -> expectTypedAddressWithoutLeak(output));
    }

    @Test
    @DisplayName("005/FR-013: 위치 응답 record의 toString에는 result만 보인다")
    void toStringShowsOnlyTheResult() {
        assertThat(new MapLocation(GeocodeResult.Status.FOUND, 37.5, 127.25, MATCHED, FakeGeocoderServer.MAP_KEY, FakeGeocoderServer.DOMAIN))
                .hasToString("MapLocation[result=FOUND]");
    }

    /** 두 로거를 DEBUG로 바꾸고 scenario를 돌린 뒤 되돌린다. */
    private static void atDebugLevel(CapturedOutput output, Executable scenario) throws Throwable {
        List<String> loggers = List.of("estate", "org.springframework.web.client");
        LoggingSystem logging = LoggingSystem.get(ListingLocationSecurityTest.class.getClassLoader());
        loggers.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
        try {
            scenario.execute();
            for (String logger : loggers) {
                LoggerFactory.getLogger(logger + ".LeakTest").debug("debug-marker-{}", logger);
                assertThat(output.getAll()).as("전제: DEBUG 로그가 남음").contains("debug-marker-" + logger);
            }
        } finally {
            loggers.forEach(logger -> logging.setLogLevel(logger, null));
        }
    }

    /** 새 사용자 하나로 주소가 든 틀린 본문 셋(400, 상한에 세지 않음), 성공, 오류를 차례로 요청해 유출을 확인한다. */
    private void expectTypedAddressWithoutLeak(CapturedOutput output) throws Exception {
        Person person = households.newPerson();
        households.createHousehold(person);
        Map<String, String> rejected = Map.of(
                "{\"address\": \"" + ADDRESS + "\", \"complexId\": 1}", UNKNOWN_FIELD,
                addressBody(ADDRESS + "가".repeat(100)), INVALID_ADDRESS,
                "{\"address\": \"" + ADDRESS + "\"", UNREADABLE_BODY);
        for (Map.Entry<String, String> entry : rejected.entrySet()) {
            int logStart = output.getAll().length();
            MvcResult result = locateAddress(write(post(LOCATE), person), entry.getKey());
            expectExactProblem(result, 400, entry.getValue());
            expectNoLeak(logSince(logStart, output), result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        }
        assertThat(FakeGeocoderServer.requests()).isEmpty();

        for (Outcome outcome : List.of(Outcome.SUCCESS, Outcome.ERROR_ECHOES_ADDRESS)) {
            int logStart = output.getAll().length();
            FakeGeocoderServer.reset();
            FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", outcome.reply);
            expectOutcomeWithoutLeak(outcome, locateAddress(write(post(LOCATE), person), addressBody(ADDRESS)), logStart, output);
        }
    }

    /** 새 사용자의 매물로 위치를 한 번 요청해 지오코더가 주소와 키를 받았는지, 응답과 로그가 이 동작의 것인지 보고 유출을 확인한다. */
    private void expectOutcomeWithoutLeak(Outcome outcome, CapturedOutput output) throws Exception {
        // 앞 사례가 남긴 출력(실패한 사례의 요청 덤프 포함)은 보지 않는다
        int logStart = output.getAll().length();
        Person person = households.newPerson();
        households.createHousehold(person);
        long id = ListingWrite.register(mvc, person.cookie(), complex, ADDRESS);
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", outcome.reply);

        expectOutcomeWithoutLeak(outcome, locate(person, String.valueOf(id)), logStart, output);
    }

    /** 이 동작의 응답과 로그이고, 지오코더가 주소와 키를 받았으며, 새는 것이 없다. */
    private static void expectOutcomeWithoutLeak(Outcome outcome, MvcResult result, int logStart, CapturedOutput output) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        String body = result.getResponse().getContentAsString(StandardCharsets.UTF_8);
        assertThat(JSON.readTree(body)).isEqualTo(JSON.readTree(outcome == Outcome.SUCCESS ? """
                {"result": "FOUND", "lat": 37.5, "lng": 127.25, "matchedAddress": "%s", "mapKey": "%s", "mapDomain": "%s"}"""
                .formatted(MATCHED, FakeGeocoderServer.MAP_KEY, FakeGeocoderServer.DOMAIN) : """
                {"result": "%s", "lat": null, "lng": null, "matchedAddress": null, "mapKey": null, "mapDomain": null}"""
                .formatted(outcome.result)));
        // JDK HttpClient는 응답 없이 끊긴 GET을 한 번 더 보낼 수 있어 받은 수를 1로 보지 않는다
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type)
                .containsOnly(outcome == Outcome.NOT_FOUND ? new String[] {"PARCEL", "ROAD"} : new String[] {"PARCEL"});
        assertThat(FakeGeocoderServer.requests()).allSatisfy(request -> assertThat(request.query())
                .containsEntry("address", ADDRESS).containsEntry("key", FakeGeocoderServer.KEY));

        String log = logSince(logStart, output);
        if (outcome.logged == null) {
            assertThat(log).doesNotContain("지오코더 호출 실패");
        } else {
            assertThat(log).containsPattern(outcome.logged);
        }
        expectNoLeak(log, body);
    }

    /** logStart 뒤의 출력. 표시 한 줄을 남겨 출력을 붙잡고 있는지 확인한다. */
    private static String logSince(int logStart, CapturedOutput output) {
        LoggerFactory.getLogger(ListingLocationSecurityTest.class).warn("listing-location-marker");
        String log = output.getAll().substring(logStart);
        assertThat(log).as("로그 출력을 붙잡고 있다").contains("listing-location-marker");
        return log;
    }

    /** 로그에 주소(인코딩한 모양 포함), 찾은 주소, 키 둘, 지오코더 요청 주소가 없고, 응답에 지오코더 키가 없으며 FOUND가 아니면 주소와 지도 값도 없다. */
    private static void expectNoLeak(String log, String body) {
        assertThat(log).as("로그 출력").doesNotContainIgnoringCase(ADDRESS, ENCODED, ENCODED.replace("+", "%20"), MATCHED,
                FakeGeocoderServer.KEY, FakeGeocoderServer.MAP_KEY, FakeGeocoderServer.baseUrl());
        assertThat(body).as("응답").doesNotContain(FakeGeocoderServer.KEY);
        if (!JSON.readTree(body).path("result").asString("").equals("FOUND")) {
            // 서비스 주소는 Problem의 type 앞부분과 같아 따옴표까지 붙은 값으로 본다
            assertThat(body).as("FOUND가 아닌 응답").doesNotContain(ADDRESS, MATCHED, FakeGeocoderServer.MAP_KEY,
                    "\"" + FakeGeocoderServer.DOMAIN + "\"");
        }
    }

    /** 가짜 지오코더가 찾는 주소의 매물을 등록한다. */
    private long registerFound(Person person) throws Exception {
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", Reply.body(FOUND));
        return ListingWrite.register(mvc, person.cookie(), complex, ADDRESS);
    }

    /** 짝: 볼 수 있는 사람의 같은 요청은 지오코더를 불러 200 FOUND다(앞의 요청 0회가 다른 이유로 나온 것이 아니다). */
    private void expectFoundThroughGeocoder(Person person, long id) throws Exception {
        MvcResult result = locate(person, String.valueOf(id));
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        JsonNode location = JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        assertThat(location.path("result").asString()).isEqualTo("FOUND");
        assertThat(FakeGeocoderServer.requests()).extracting(Request::address).containsExactly(ADDRESS);
    }

    /** 아직 세지 않은 사람이 두 경로를 섞어 세 번 FOUND를 받고, 네 번째는 지오코더를 부르지 않고 LIMIT_EXCEEDED다. */
    private void expectThreeFoundThenLimited(Person person, long id) throws Exception {
        assertThat(FakeGeocoderServer.requests()).as("앞의 요청은 지오코더를 부르지 않았다").isEmpty();
        assertThat(resultOf(locate(person, String.valueOf(id)))).isEqualTo("FOUND");
        assertThat(resultOf(locateAddress(write(post(LOCATE), person), addressBody(ADDRESS)))).isEqualTo("FOUND");
        assertThat(resultOf(locate(person, String.valueOf(id)))).isEqualTo("FOUND");
        assertThat(FakeGeocoderServer.requests()).hasSize(3);

        expectLimited(locate(person, String.valueOf(id)));
        assertThat(FakeGeocoderServer.requests()).hasSize(3);
    }

    private static void expectLimited(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        assertThat(JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8))).isEqualTo(JSON.readTree("""
                {"result": "LIMIT_EXCEEDED", "lat": null, "lng": null, "matchedAddress": null, "mapKey": null, "mapDomain": null}"""));
    }

    private static String resultOf(MvcResult result) throws Exception {
        assertThat(result.getResponse().getStatus()).isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8)).path("result").asString();
    }

    private MvcResult locate(Person person, String id) throws Exception {
        return mvc.perform(secure(get(path(id)), person)).andReturn();
    }

    private MvcResult locateAddress(MockHttpServletRequestBuilder request, String body) throws Exception {
        return mvc.perform(request.contentType(MediaType.APPLICATION_JSON).content(body)).andReturn();
    }

    private static String addressBody(String address) {
        return JSON.writeValueAsString(Map.of("address", address));
    }

    private static String path(String id) {
        return ListingWrite.LISTINGS + id + "/location";
    }
}
