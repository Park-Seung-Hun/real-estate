package estate.listing;

import static estate.support.Households.secure;
import static estate.support.Households.write;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import estate.support.Complexes;
import estate.support.FakeGeocoderServer;
import estate.support.FakeGeocoderServer.Reply;
import estate.support.FakeGeocoderServer.Request;
import estate.support.Households;
import estate.support.Households.Person;
import estate.support.ListingWrite;
import estate.support.LoginIntegrationTest;
import estate.support.SessionRows;

/**
 * T020 US1 저장된 매물의 위치와 T029 US2 입력한 주소의 위치 시나리오(005 research R3, R4). 거절과 유출은 listing/security의 ListingLocationSecurityTest가 본다.
 * 테스트마다 새 사용자이고 한 사용자의 위치 요청은 상한(3) 아래다. 주소, 좌표, 키는 모두 가짜다.
 */
@LoginIntegrationTest
@AutoConfigureMockMvc
class ListingLocationTest {

    private static final ObjectMapper JSON = new ObjectMapper();
    private static final String PARCEL_ADDRESS = "예시동 123-4";
    private static final String ROAD_ADDRESS = "예시로 12";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    SessionRows sessions;

    private Person person;

    @Test
    @DisplayName("005/US1-1: 저장된 주소의 위도와 경도, 찾은 주소, 지도 표시 키, 등록한 서비스 주소를 준다")
    void givesTheLocationOfTheStoredAddress() throws Exception {
        long id = registerInNewHousehold(PARCEL_ADDRESS);
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok(127.25, 37.5, "가상시 가상구 예시동 123-4")));

        assertThat(location(id)).isEqualTo(JSON.readTree("""
                {"result": "FOUND", "lat": 37.5, "lng": 127.25, "matchedAddress": "가상시 가상구 예시동 123-4",
                 "mapKey": "fake-map-key", "mapDomain": "https://example.com"}"""));
    }

    @Test
    @DisplayName("005/US1-2: 도로명 주소의 매물은 지번 다음 도로명으로 찾는다")
    void findsTheRoadAddress() throws Exception {
        long id = registerInNewHousehold(ROAD_ADDRESS);
        FakeGeocoderServer.willReturn(ROAD_ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.notFound()));
        FakeGeocoderServer.willReturn(ROAD_ADDRESS, "ROAD", Reply.body(FakeGeocoderServer.ok(127.25, 37.5, "가상시 가상구 예시로 12")));

        assertThat(location(id)).isEqualTo(JSON.readTree("""
                {"result": "FOUND", "lat": 37.5, "lng": 127.25, "matchedAddress": "가상시 가상구 예시로 12",
                 "mapKey": "fake-map-key", "mapDomain": "https://example.com"}"""));
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
    }

    @Test
    @DisplayName("005/US1-3: 좌표로 변환할 수 없는 주소는 200 NOT_FOUND이고 나머지 다섯 필드는 null로 있다")
    void isNotFoundWithNullFields() throws Exception {
        long id = registerInNewHousehold(PARCEL_ADDRESS);
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.notFound()));
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "ROAD", Reply.body(FakeGeocoderServer.notFound()));

        assertThat(location(id)).isEqualTo(JSON.readTree("""
                {"result": "NOT_FOUND", "lat": null, "lng": null, "matchedAddress": null, "mapKey": null, "mapDomain": null}"""));
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");
    }

    @Test
    @DisplayName("005/US1-6 005/FR-007 005/SC-005: 같은 매물을 두 번 요청하면 지오코더도 두 번 호출하고 매물과 호가 행은 그대로다")
    void geocodesAgainAndStoresNothing() throws Exception {
        long id = registerInNewHousehold(PARCEL_ADDRESS);
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok(127.25, 37.5, "가상시 가상구 예시동 123-4")));
        List<String> rows = ListingWrite.rows(jdbc);
        assertThat(rows).as("매물 행과 호가 행").hasSize(2);

        assertThat(location(id).path("result").asString()).isEqualTo("FOUND");
        assertThat(location(id).path("result").asString()).isEqualTo("FOUND");

        assertThat(FakeGeocoderServer.requests()).extracting(Request::address).containsExactly(PARCEL_ADDRESS, PARCEL_ADDRESS);
        assertThat(ListingWrite.rows(jdbc)).isEqualTo(rows);
    }

    @Test
    @DisplayName("005/US2-1: 입력한 주소는 앞뒤 공백을 빼고 지오코더에 전달되고 그 위도와 경도, 찾은 주소, 지도 표시 키, 등록한 서비스 주소를 준다")
    void givesTheLocationOfTheTypedAddress() throws Exception {
        joinNewHousehold();
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.ok(127.25, 37.5, "가상시 가상구 예시동 123-4")));

        assertThat(locationOf("  " + PARCEL_ADDRESS + "  ")).isEqualTo(JSON.readTree("""
                {"result": "FOUND", "lat": 37.5, "lng": 127.25, "matchedAddress": "가상시 가상구 예시동 123-4",
                 "mapKey": "fake-map-key", "mapDomain": "https://example.com"}"""));
        assertThat(FakeGeocoderServer.requests()).extracting(Request::address).containsExactly(PARCEL_ADDRESS);
    }

    @Test
    @DisplayName("005/US2-4 005/FR-006 005/SC-002: 좌표로 변환할 수 없는 입력한 주소는 200 NOT_FOUND이고 같은 주소의 매물은 입력한 그대로 등록된다")
    void unknownAddressIsStillRegistered() throws Exception {
        joinNewHousehold();
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "PARCEL", Reply.body(FakeGeocoderServer.notFound()));
        FakeGeocoderServer.willReturn(PARCEL_ADDRESS, "ROAD", Reply.body(FakeGeocoderServer.notFound()));

        assertThat(locationOf(PARCEL_ADDRESS)).isEqualTo(JSON.readTree("""
                {"result": "NOT_FOUND", "lat": null, "lng": null, "matchedAddress": null, "mapKey": null, "mapDomain": null}"""));
        assertThat(FakeGeocoderServer.requests()).extracting(Request::type).containsExactly("PARCEL", "ROAD");

        long id = registerListing(PARCEL_ADDRESS);
        assertThat(ListingWrite.read(mvc, person.cookie(), id).path("address").asString()).isEqualTo(PARCEL_ADDRESS);
    }

    /** 새 사용자가 가구를 만들고 이 주소의 매물을 등록한다. */
    private long registerInNewHousehold(String address) throws Exception {
        joinNewHousehold();
        return registerListing(address);
    }

    private void joinNewHousehold() throws Exception {
        Households households = new Households(mvc, jdbc, sessions);
        person = households.newPerson();
        households.createHousehold(person);
    }

    private long registerListing(String address) throws Exception {
        return ListingWrite.register(mvc, person.cookie(), new Complexes(jdbc).complex("예시마을 1단지"), address);
    }

    /** 저장된 매물의 위치. */
    private JsonNode location(long id) throws Exception {
        return expectLocation(secure(get(ListingWrite.LISTINGS + id + "/location"), person));
    }

    /** 입력한 주소의 위치. */
    private JsonNode locationOf(String address) throws Exception {
        return expectLocation(write(post(ListingWrite.LISTINGS + "location"), person).contentType(MediaType.APPLICATION_JSON)
                .content(JSON.writeValueAsString(Map.of("address", address))));
    }

    private JsonNode expectLocation(MockHttpServletRequestBuilder request) throws Exception {
        MvcResult result = mvc.perform(request).andReturn();
        assertThat(result.getResponse().getStatus()).as("위치 요청").isEqualTo(200);
        return JSON.readTree(result.getResponse().getContentAsString(StandardCharsets.UTF_8));
    }
}
