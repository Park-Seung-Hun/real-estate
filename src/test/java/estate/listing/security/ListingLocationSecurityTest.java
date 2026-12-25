package estate.listing.security;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static estate.support.Https.https;
import static estate.support.ProblemExpectations.expectExactProblem;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.logging.LogLevel;
import org.springframework.boot.logging.LoggingSystem;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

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
import estate.support.SessionRows;

/**
 * T012 B1 B2: 저장된 매물의 위치 요청이 거절되는 순서와 본문(005 FR-011, FR-012). 거절된 요청은 지오코더를 부르지 않는다.
 * T013 B4: 위치 요청의 로그와 응답에 주소, 찾은 주소, 키가 새지 않음(005 FR-013, research R7, 결정 기록 0012).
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

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;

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
    void leaksNothingAtDebugLevel(Outcome outcome, CapturedOutput output) throws Exception {
        List<String> loggers = List.of("estate", "org.springframework.web.client");
        LoggingSystem logging = LoggingSystem.get(getClass().getClassLoader());
        loggers.forEach(logger -> logging.setLogLevel(logger, LogLevel.DEBUG));
        try {
            expectOutcomeWithoutLeak(outcome, output);
            for (String logger : loggers) {
                LoggerFactory.getLogger(logger + ".LeakTest").debug("debug-marker-{}", logger);
                assertThat(output.getAll()).as("전제: DEBUG 로그가 남음").contains("debug-marker-" + logger);
            }
        } finally {
            loggers.forEach(logger -> logging.setLogLevel(logger, null));
        }
    }

    @Test
    @DisplayName("005/FR-013: 위치 응답 record의 toString에는 result만 보인다")
    void toStringShowsOnlyTheResult() throws Exception {
        // 이 테스트를 쓸 때 운영 record가 없어 이름으로 찾는다
        Object location = Class.forName("estate.listing.application.ListingLocationService$MapLocation")
                .getConstructor(GeocodeResult.Status.class, Double.class, Double.class, String.class, String.class, String.class)
                .newInstance(GeocodeResult.Status.FOUND, 37.5, 127.25, MATCHED, FakeGeocoderServer.MAP_KEY, FakeGeocoderServer.DOMAIN);

        assertThat(location).hasToString("MapLocation[result=FOUND]");
    }

    /** 새 사용자의 매물로 위치를 한 번 요청해 지오코더가 주소와 키를 받았는지, 응답과 로그가 이 동작의 것인지 보고 유출을 확인한다. */
    private void expectOutcomeWithoutLeak(Outcome outcome, CapturedOutput output) throws Exception {
        // 앞 사례가 남긴 출력(실패한 사례의 요청 덤프 포함)은 보지 않는다
        int logStart = output.getAll().length();
        Person person = households.newPerson();
        households.createHousehold(person);
        long id = ListingWrite.register(mvc, person.cookie(), complex, ADDRESS);
        FakeGeocoderServer.willReturn(ADDRESS, "PARCEL", outcome.reply);

        MvcResult result = locate(person, String.valueOf(id));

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

        LoggerFactory.getLogger(ListingLocationSecurityTest.class).warn("listing-location-marker");
        String log = output.getAll().substring(logStart);
        assertThat(log).as("로그 출력을 붙잡고 있다").contains("listing-location-marker");
        if (outcome.logged == null) {
            assertThat(log).doesNotContain("지오코더 호출 실패");
        } else {
            assertThat(log).containsPattern(outcome.logged);
        }
        expectNoLeak(log, body);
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

    private MvcResult locate(Person person, String id) throws Exception {
        return mvc.perform(secure(get(path(id)), person)).andReturn();
    }

    private static String path(String id) {
        return ListingWrite.LISTINGS + id + "/location";
    }
}
